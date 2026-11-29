import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, test, type Page } from '@playwright/test';

/**
 * Phase 2 journey: the owner invites a billing operator to one store → the operator accepts and
 * sets a password → the operator sees only that store → the owner suspends the operator → the
 * operator's next request ends at the sign-in page.
 *
 * Without a mail transport the backend writes invitation emails to its log, so the link is read
 * from there (FINSURE_LOG_FILE, default ../backend/logs/finsure.log when the JAR runs in backend/).
 */
const LOG_FILE = process.env.FINSURE_LOG_FILE ?? resolve(process.cwd(), '../backend/logs/finsure.log');

function invitationLink(email: string): string {
  const log = readFileSync(LOG_FILE, 'utf8');
  const at = log.lastIndexOf(`to=${email}`);
  if (at < 0) throw new Error(`No invitation email for ${email} in ${LOG_FILE}`);
  const match = /accept-invitation\?token=([A-Za-z0-9_-]+)/.exec(log.slice(at));
  if (!match) throw new Error('No invitation link in the email');
  return `/accept-invitation?token=${match[1]}`;
}

async function register(page: Page, email: string, business: string) {
  await page.goto('/register');
  await page.locator('input[name="fullName"]').fill('E2E Team Owner');
  await page.getByLabel('Email').fill(email);
  await page.locator('input[name="password"]').fill('Secret123');
  await page.locator('input[name="confirmPassword"]').fill('Secret123');
  await page.locator('input[name="businessName"]').fill(business);
  await page.locator('input[name="storeName"]').fill('Team Main Store');
  await page.locator('input[name="storeCity"]').fill('Pune');
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
}

test('owner invites a store operator, who sees only that store until suspended', async ({ page, browser }) => {
  const suffix = Date.now().toString(36);
  const ownerEmail = `e2e-team-owner-${suffix}@test.finsure.local`;
  const staffEmail = `e2e-team-staff-${suffix}@test.finsure.local`;
  await register(page, ownerEmail, `E2E Team Pharma ${suffix}`);

  // A second store the operator must not see.
  await page.getByRole('link', { name: 'Onboarding' }).click();
  await page.locator('input[name="stores.0.store.name"]').fill('Team Second Store');
  await page.getByRole('button', { name: 'Create 1 store' }).click();
  await expect(page.getByText('1 store(s) added')).toBeVisible();

  // Invite.
  await page.getByRole('link', { name: 'Users' }).click();
  await page.getByRole('button', { name: 'Invite user' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Email').fill(staffEmail);
  await dialog.getByRole('combobox', { name: /^Store/ }).click();
  await page.getByRole('option', { name: /Team Main Store/ }).click();
  await dialog.getByRole('combobox', { name: /^Role/ }).click();
  await page.getByRole('option', { name: 'Billing operator' }).click();
  await dialog.getByRole('button', { name: 'Send invitation' }).click();
  await expect(page.getByText(`Invitation sent to ${staffEmail}`)).toBeVisible();
  await expect(page.getByRole('cell', { name: staffEmail })).toBeVisible();

  // Accept in a separate browser (no shared cookies).
  const staffContext = await browser.newContext();
  const staff = await staffContext.newPage();
  await staff.goto(invitationLink(staffEmail));
  await expect(staff.getByRole('heading', { name: `Join E2E Team Pharma ${suffix}` })).toBeVisible();
  await staff.getByLabel('Full name').fill('E2E Operator');
  await staff.getByLabel('Choose a password').fill('Secret123');
  await staff.getByLabel('Confirm password').fill('Secret123');
  await staff.getByRole('button', { name: 'Accept invitation' }).click();

  // Operator: only the assigned store, no user administration.
  await staff.getByRole('link', { name: 'Stores' }).click();
  await expect(staff.getByRole('cell', { name: 'Team Main Store' })).toBeVisible();
  await expect(staff.getByRole('cell', { name: 'Team Second Store' })).toHaveCount(0);
  await expect(staff.getByRole('link', { name: 'Users' })).toHaveCount(0);

  // Owner suspends the operator.
  await page.getByRole('tab', { name: 'Members' }).click();
  await page.getByRole('cell', { name: /E2E Operator/ }).click();
  await page.getByRole('button', { name: 'Suspend' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Suspend' }).click();
  await expect(page.getByText('Member suspended. Their access ends immediately.')).toBeVisible();

  // The operator's next request: no organization left, the session was ended → sign-in page.
  await staff.reload();
  await expect(staff.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  await staffContext.close();
});
