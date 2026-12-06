import { expect, test } from '@playwright/test';
import { ADMIN_EMAIL, ADMIN_PASSWORD, activePlanId, adminApi, emailedLink } from './helpers';

/**
 * Super admin journey: the platform administrator signs in and lands in the console → creates a
 * tenant → the owner chooses a password from the emailed link and signs in → the administrator
 * cancels the subscription → the owner sees the read-only banner and "Add store" disappears →
 * the administrator renews → changes are possible again.
 */
test('platform administrator creates a tenant, ends and renews its subscription', async ({ page, browser }) => {
  const suffix = Date.now().toString(36);
  const ownerEmail = `e2e-sa-owner-${suffix}@test.finsure.local`;
  const business = `E2E Console Pharma ${suffix}`;
  // Make sure an active plan exists before the dialog opens.
  const api = await adminApi();
  await activePlanId(api);

  await page.goto('/login');
  await page.getByLabel('Email').fill(ADMIN_EMAIL);
  await page.getByLabel('Password').fill(ADMIN_PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Platform dashboard' })).toBeVisible();

  // Create the tenant in the console.
  await page.getByRole('link', { name: 'Tenants' }).click();
  await page.getByRole('button', { name: 'New tenant' }).click();
  const dialog = page.getByRole('dialog', { name: 'New tenant' });
  await dialog.getByLabel(/Owner's name/).fill('E2E Console Owner');
  await dialog.getByLabel(/Owner's email/).fill(ownerEmail);
  await dialog.getByLabel(/Business name/).fill(business);
  await dialog.getByLabel('First store name').fill('Console Main Store');
  await dialog.getByRole('combobox', { name: /^Plan/ }).click();
  await page.getByRole('option').first().click();
  await dialog.getByRole('button', { name: 'Create tenant' }).click();
  await expect(page.getByText(`${ownerEmail} received a link to choose a password`)).toBeVisible();
  await expect(page.getByRole('heading', { name: business })).toBeVisible();
  await expect(page.getByText('Password not set yet')).toBeVisible();

  // The owner sets a password in a separate browser and works normally.
  const ownerContext = await browser.newContext();
  const owner = await ownerContext.newPage();
  await owner.goto(await emailedLink(ownerEmail, 'set-password'));
  await expect(owner.getByText(business)).toBeVisible();
  await owner.getByLabel('Choose a password').fill('Secret123');
  await owner.getByLabel('Confirm password').fill('Secret123');
  await owner.getByRole('button', { name: 'Save password and sign in' }).click();
  await expect(owner.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  await owner.getByRole('link', { name: 'Stores' }).click();
  await expect(owner.getByRole('button', { name: 'Add store' })).toBeVisible();

  // The administrator cancels the subscription: the tenant becomes read-only.
  await page.reload();
  await page.getByRole('button', { name: 'Cancel subscription' }).click();
  await page.getByRole('dialog', { name: 'Cancel subscription' }).getByLabel('Reason (optional)').fill('E2E test');
  await page.getByRole('dialog', { name: 'Cancel subscription' }).getByRole('button', { name: 'Cancel subscription' }).click();
  await expect(page.getByText('Subscription cancelled. The tenant is read-only now.')).toBeVisible();

  await owner.reload();
  await expect(owner.getByText(/Data is read-only until it is renewed/)).toBeVisible();
  await expect(owner.getByRole('cell', { name: 'Console Main Store' })).toBeVisible();
  await expect(owner.getByRole('button', { name: 'Add store' })).toHaveCount(0);

  // Renewal with a recorded payment restores changes.
  await page.getByRole('button', { name: 'Renew or change plan' }).click();
  const renew = page.getByRole('dialog', { name: 'Renew or change plan' });
  await renew.getByLabel('Amount (INR)').fill('11800');
  await renew.getByLabel(/Reference/).fill(`UTR${suffix}`);
  await renew.getByRole('button', { name: 'Save period' }).click();
  await expect(page.getByText('Subscription renewed')).toBeVisible();
  await expect(page.getByRole('cell', { name: `UTR${suffix}` })).toBeVisible();

  await owner.reload();
  await expect(owner.getByRole('button', { name: 'Add store' })).toBeVisible();
  await expect(owner.getByText(/Data is read-only/)).toHaveCount(0);
  await ownerContext.close();
});
