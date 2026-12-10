import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, request, type APIRequestContext, type Page } from '@playwright/test';

/**
 * Shared e2e helpers. Tenants are created by a platform administrator (there is no public
 * registration). The backend for e2e is started with FINSURE_BOOTSTRAP_PLATFORM_ADMIN_EMAIL and
 * _PASSWORD; pass the same values as E2E_ADMIN_EMAIL / E2E_ADMIN_PASSWORD.
 *
 * With FINSURE_MAIL_TRANSPORT=log (the dev default) the backend writes emails to its log, so links are read from there
 * (FINSURE_LOG_FILE, default ../backend/logs/finsure.log when the JAR runs in backend/).
 */
export const ADMIN_EMAIL = process.env.E2E_ADMIN_EMAIL ?? 'e2e-admin@finsure.local';
export const ADMIN_PASSWORD = process.env.E2E_ADMIN_PASSWORD ?? 'E2eAdmin123';
const LOG_FILE = process.env.FINSURE_LOG_FILE ?? resolve(process.cwd(), '../backend/logs/finsure.log');
const BASE_URL = process.env.E2E_BASE_URL ?? 'http://localhost:5173';

/** The link of the given kind in the most recent email to the address, or null if not logged yet. */
function linkInLog(email: string, path: 'accept-invitation' | 'set-password'): string | null {
  const log = readFileSync(LOG_FILE, 'utf8');
  const at = log.lastIndexOf(`to=${email}`);
  if (at < 0) return null;
  const match = new RegExp(`${path}\\?token=([A-Za-z0-9_-]+)`).exec(log.slice(at));
  return match ? `/${path}?token=${match[1]}` : null;
}

/**
 * The most recent link of the given kind emailed to the address (read from the backend log).
 * Emails are queued and delivered after the transaction commits, so the log is polled briefly.
 */
export async function emailedLink(email: string, path: 'accept-invitation' | 'set-password'): Promise<string> {
  let link: string | null = null;
  await expect.poll(() => (link = linkInLog(email, path)), {
    message: `${path} email to ${email} in ${LOG_FILE}`, timeout: 15_000, intervals: [200, 500, 1000],
  }).not.toBeNull();
  return link!;
}

let adminSession: Promise<APIRequestContext> | null = null;

/**
 * An API session as the platform administrator, shared within a worker so that parallel specs do
 * not exceed the administrator's concurrent-session limit.
 */
export function adminApi(): Promise<APIRequestContext> {
  adminSession ??= (async () => {
    const api = await request.newContext({ baseURL: BASE_URL });
    const login = await api.post('/api/v1/auth/login', { data: { email: ADMIN_EMAIL, password: ADMIN_PASSWORD } });
    expect(login.status(), `platform administrator login: ${await login.text()}`).toBe(200);
    return api;
  })();
  return adminSession;
}

/** Id of an active plan, creating an "E2E Standard" plan when there is none. */
export async function activePlanId(api: APIRequestContext): Promise<string> {
  const plans = (await (await api.get('/api/v1/platform/plans')).json()).data as { id: string; active: boolean; code: string }[];
  const existing = plans.find((p) => p.active && p.code === 'E2E_STANDARD') ?? plans.find((p) => p.active);
  if (existing) return existing.id;
  const created = await api.post('/api/v1/platform/plans', {
    data: { code: 'E2E_STANDARD', name: 'E2E Standard', maxStores: 5, maxUsers: 15,
      storageLimitMb: 1024, price: 0, billingPeriod: 'YEARLY', modules: ['PHARMACY', 'ACCOUNTING'], active: true },
  });
  expect(created.ok()).toBeTruthy();
  return (await created.json()).data.id;
}

/**
 * Creates a tenant through the platform API, opens the owner's set-password link and signs the
 * owner in on the given page. Returns the tenant id. With a GSTIN the first store is a REGULAR
 * (GST-charging) store; without one it is unregistered.
 */
export async function createOwner(page: Page, opts: { email: string; business: string; ownerName: string; storeName: string; city: string; gstin?: string }): Promise<string> {
  const api = await adminApi();
  const today = new Date().toISOString().slice(0, 10);
  const end = new Date(Date.now() + 365 * 86_400_000).toISOString().slice(0, 10);
  const res = await api.post('/api/v1/platform/tenants', {
    data: { businessName: opts.business, ownerEmail: opts.email, ownerFullName: opts.ownerName, storeName: opts.storeName,
      storeCity: opts.city, gstin: opts.gstin, planId: await activePlanId(api), startDate: today, endDate: end },
  });
  expect(res.status(), await res.text()).toBe(201);
  const tenantId = (await res.json()).data.id as string;

  await page.goto(await emailedLink(opts.email, 'set-password'));
  await page.getByLabel('Choose a password').fill('Secret123');
  await page.getByLabel('Confirm password').fill('Secret123');
  await page.getByRole('button', { name: 'Save password and sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  return tenantId;
}

/** A valid GSTIN (correct check digit) for the state with a random PAN, or with the given PAN. */
export function randomGstin(stateCode: string, pan?: string): string {
  const charset = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ';
  const letters = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ';
  const pick = (s: string) => s[Math.floor(Math.random() * s.length)];
  const p = pan ?? Array.from({ length: 5 }, () => pick(letters)).join('') + String(Math.floor(Math.random() * 10000)).padStart(4, '0') + pick(letters);
  const first14 = `${stateCode}${p}1Z`;
  let sum = 0;
  for (let i = 0; i < 14; i++) {
    const product = charset.indexOf(first14[i]) * (i % 2 === 0 ? 1 : 2);
    sum += Math.floor(product / 36) + (product % 36);
  }
  return first14 + charset[(36 - (sum % 36)) % 36];
}
