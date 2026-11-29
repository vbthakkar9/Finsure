import { expect, test } from '@playwright/test';
import { createOwner } from './helpers';

/**
 * Owner journey: tenant created by a platform administrator → owner sets a password → dashboard →
 * add two stores in one step → switch the store selector → sign out → protected pages require login again.
 */
test('owner sets up the account, onboards multiple stores and switches context', async ({ page }) => {
  const suffix = Date.now().toString(36);
  const email = `e2e-owner-${suffix}@test.finsure.local`;

  await createOwner(page, { email, business: `E2E Pharma ${suffix}`, ownerName: 'E2E Owner', storeName: 'E2E Main Store', city: 'Ahmedabad' });
  await expect(page.getByTestId('context-scope-label')).toHaveText('All stores');

  // Multi-store onboarding: two stores created together.
  await page.getByRole('link', { name: 'Onboarding' }).click();
  await page.locator('input[name="stores.0.store.name"]').fill('E2E Second Store');
  await page.getByRole('button', { name: 'Add another store' }).click();
  await page.locator('input[name="stores.1.store.name"]').fill('E2E Third Store');
  await page.locator('input[name="stores.1.store.city"]').fill('Surat');
  await page.getByRole('button', { name: 'Create 2 stores' }).click();
  await expect(page.getByText('2 stores added')).toBeVisible();

  // Store selector: switch to a single store, dashboard follows.
  await page.getByRole('link', { name: 'Dashboard' }).click();
  await page.getByRole('button', { name: /select organization/i }).click();
  await page.getByRole('menuitem', { name: /E2E Third Store/ }).click();
  await expect(page.getByTestId('context-scope-label')).toHaveText('E2E Third Store');
  await expect(page.getByRole('cell', { name: /E2E Third Store/ })).toBeVisible();
  await expect(page.getByRole('cell', { name: /E2E Main Store/ })).toHaveCount(0);

  await page.getByRole('button', { name: /select organization/i }).click();
  await page.getByRole('menuitem', { name: /All stores/ }).click();
  await page.getByRole('link', { name: 'Stores' }).click();
  await expect(page.getByRole('cell', { name: 'E2E Main Store' })).toBeVisible();
  await expect(page.getByRole('cell', { name: 'E2E Second Store' })).toBeVisible();
  await expect(page.getByRole('cell', { name: 'E2E Third Store' })).toBeVisible();

  // Sign out: protected routes redirect to login.
  await page.getByRole('button', { name: 'Account menu' }).click();
  await page.getByRole('menuitem', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  await page.goto('/stores');
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();

  // Sign back in with the new account.
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password').fill('Secret123');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Stores' })).toBeVisible();
});
