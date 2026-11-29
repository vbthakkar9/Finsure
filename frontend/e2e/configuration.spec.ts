import { expect, test, type Page } from '@playwright/test';

/**
 * Phase 3 journey: the owner sets the invoice prefix for the organization, overrides it for one
 * store while "All stores" is selected, sees the inheritance chain and history, removes the
 * override again, and turns warehouses off for the organization.
 */
async function register(page: Page, email: string, business: string) {
  await page.goto('/register');
  await page.locator('input[name="fullName"]').fill('E2E Config Owner');
  await page.getByLabel('Email').fill(email);
  await page.locator('input[name="password"]').fill('Secret123');
  await page.locator('input[name="confirmPassword"]').fill('Secret123');
  await page.locator('input[name="businessName"]').fill(business);
  await page.locator('input[name="storeName"]').fill('Config Main Store');
  await page.locator('input[name="storeCity"]').fill('Pune');
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
}

async function setPrefix(page: Page, value: string) {
  const row = page.getByRole('row').filter({ hasText: 'Invoice prefix' });
  await row.getByRole('button').click();
  const drawer = page.getByRole('dialog', { name: 'Invoice prefix' });
  await drawer.getByRole('button', { name: /Set at this level|^Change$/ }).click();
  const editor = page.getByRole('dialog').filter({ has: page.getByRole('button', { name: 'Save' }) });
  await editor.getByLabel('Value').fill(value);
  await editor.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Invoice prefix updated')).toBeVisible();
  return drawer;
}

test('owner configures organization and store levels and switches a feature off', async ({ page }) => {
  const suffix = Date.now().toString(36);
  await register(page, `e2e-config-${suffix}@test.finsure.local`, `E2E Config Pharma ${suffix}`);

  await page.getByRole('link', { name: 'Onboarding' }).click();
  await page.locator('input[name="stores.0.store.name"]').fill('Config Second Store');
  await page.getByRole('button', { name: 'Create 1 store' }).click();
  await expect(page.getByText('1 store(s) added')).toBeVisible();

  // Organization level (the default while "All stores" is selected).
  await page.getByRole('link', { name: 'Settings' }).click();
  await expect(page.getByRole('combobox', { name: 'Configure' })).toContainText('Organization:');
  await page.getByRole('tab', { name: 'Billing' }).click();
  let drawer = await setPrefix(page, 'ORGP');
  await drawer.getByRole('button', { name: 'Close' }).click();

  // The second store, chosen here without changing the top-bar selection.
  await page.getByRole('combobox', { name: 'Configure' }).click();
  await page.getByRole('option', { name: /Store: Config Second Store/ }).click();
  await page.getByRole('tab', { name: 'Billing' }).click();
  const row = page.getByRole('row').filter({ hasText: 'Invoice prefix' });
  await expect(row).toContainText('ORGP');
  await expect(row).toContainText('From organization');
  drawer = await setPrefix(page, 'S2P');

  // Inheritance: the store wins over the organization; history lists both changes.
  const chain = drawer.getByRole('list', { name: 'Inheritance chain' });
  await expect(chain.getByRole('listitem').filter({ hasText: 'Store: Config Second Store' })).toContainText('In effect');
  await expect(chain.getByRole('listitem').filter({ hasText: 'Organization:' })).toContainText('ORGP');
  const history = drawer.getByRole('list', { name: 'Change history' });
  await expect(history).toContainText('Set to S2P at store Config Second Store');
  await expect(history).toContainText('Set to ORGP at organization');

  // Removing the store override restores the organization value.
  await drawer.getByRole('button', { name: 'Use inherited value' }).click();
  await page.getByRole('button', { name: 'Remove override' }).click();
  await expect(page.getByText('Invoice prefix now uses the inherited value')).toBeVisible();
  await expect(chain.getByRole('listitem').filter({ hasText: 'Organization:' })).toContainText('In effect');
  await drawer.getByRole('button', { name: 'Close' }).click();
  await expect(row).toContainText('ORGP');
  await expect(row).toContainText('From organization');

  // Turn warehouses off for the organization: warehouse actions disappear from stores.
  await page.getByRole('link', { name: 'Organization' }).click();
  await page.getByRole('switch', { name: 'Warehouses feature' }).click();
  await page.getByRole('button', { name: 'Turn off' }).click();
  await expect(page.getByText('Warehouses turned off')).toBeVisible();
  await expect(page.getByRole('switch', { name: 'Warehouses feature' })).not.toBeChecked();

  await page.getByRole('link', { name: 'Stores' }).click();
  await page.getByRole('cell', { name: 'Config Main Store' }).click();
  await page.getByRole('tab', { name: 'Warehouses' }).click();
  await expect(page.getByText('Warehouses are turned off for this organization.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Add warehouse' })).toHaveCount(0);
});
