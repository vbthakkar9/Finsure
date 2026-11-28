import { expect, test } from '@playwright/test';

/**
 * Owner journey: register → dashboard → add two stores across two companies → switch the
 * store selector → sign out → protected pages require login again.
 */
test('owner registers, onboards multiple stores and switches context', async ({ page }) => {
  const suffix = Date.now().toString(36);
  const email = `e2e-owner-${suffix}@test.finsure.local`;

  await page.goto('/register');
  await page.locator('input[name="fullName"]').fill('E2E Owner');
  await page.getByLabel('Email').fill(email);
  await page.locator('input[name="password"]').fill('Secret123');
  await page.locator('input[name="confirmPassword"]').fill('Secret123');
  await page.locator('input[name="businessName"]').fill(`E2E Pharma ${suffix}`);
  await page.locator('input[name="storeName"]').fill('E2E Main Store');
  await page.locator('input[name="storeCity"]').fill('Ahmedabad');
  await page.getByRole('button', { name: 'Create account' }).click();

  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
  await expect(page.getByTestId('context-scope-label')).toHaveText('All stores');

  // Multi-store onboarding: one store in the existing company, one in a new company.
  await page.getByRole('link', { name: 'Onboarding' }).click();
  await page.locator('input[name="stores.0.store.name"]').fill('E2E Second Store');
  await page.getByRole('button', { name: 'Add another store' }).click();
  await page.getByRole('combobox', { name: /^Company/ }).nth(1).click();
  await page.getByRole('option', { name: '+ New company' }).click();
  await page.locator('input[name="stores.1.newCompanyName"]').fill(`E2E Holdings ${suffix}`);
  await page.locator('input[name="stores.1.store.name"]').fill('E2E Third Store');
  await page.getByRole('button', { name: 'Create 2 stores' }).click();
  await expect(page.getByText('2 store(s) added, 1 company created')).toBeVisible();

  // Store selector: switch to a single store, dashboard follows.
  await page.getByRole('link', { name: 'Dashboard' }).click();
  await page.getByRole('button', { name: /select organization/i }).click();
  await page.getByRole('menuitem', { name: /E2E Third Store/ }).click();
  await expect(page.getByTestId('context-scope-label')).toHaveText('E2E Third Store');
  await expect(page.getByText('E2E Holdings', { exact: false }).first()).toBeVisible();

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
