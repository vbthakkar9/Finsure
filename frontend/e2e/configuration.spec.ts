import { expect, test, type Page } from '@playwright/test';
import { createOwner, randomGstin } from './helpers';

/**
 * Phase 3 journey: the owner sets the invoice prefix for the organization, overrides it for one
 * store while "All stores" is selected, sees the inheritance chain and history, removes the
 * override again, then adds a GSTIN to the organization that a new store in that state picks up.
 */
async function setPrefix(page: Page, value: string) {
  const row = page.getByRole('row').filter({ hasText: 'Invoice prefix' });
  await row.getByRole('button').click();
  const drawer = page.getByRole('dialog', { name: 'Invoice prefix' });
  await drawer.getByRole('button', { name: /Set at this level|^Change$/ }).click();
  const editor = page.getByRole('dialog').filter({ has: page.getByRole('button', { name: 'Save' }) });
  await editor.getByLabel('Value').fill(value);
  await editor.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Invoice prefix updated').last()).toBeVisible();
  return drawer;
}

test('owner configures organization and store levels and adds a GST registration', async ({ page }) => {
  const suffix = Date.now().toString(36);
  await createOwner(page, { email: `e2e-config-${suffix}@test.finsure.local`, business: `E2E Config Pharma ${suffix}`, ownerName: 'E2E Config Owner', storeName: 'Config Main Store', city: 'Pune' });

  await page.getByRole('link', { name: 'Onboarding' }).click();
  await page.locator('input[name="stores.0.store.name"]').fill('Config Second Store');
  await page.getByRole('button', { name: 'Create 1 store' }).click();
  await expect(page.getByText('1 store added')).toBeVisible();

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

  // GST registration on the organization (Maharashtra); a new store in Maharashtra uses it.
  const gstin = randomGstin('27');
  await page.getByRole('link', { name: 'Organization' }).click();
  await page.getByRole('button', { name: 'Add GSTIN' }).click();
  const dialog = page.getByRole('dialog', { name: 'Add GST registration' });
  await dialog.getByLabel(/GSTIN/).fill(gstin);
  await dialog.getByRole('button', { name: 'Add' }).click();
  await expect(page.getByText('GST registration added')).toBeVisible();
  await expect(page.getByRole('cell', { name: new RegExp(gstin) })).toBeVisible();

  await page.getByRole('link', { name: 'Stores' }).click();
  await page.getByRole('button', { name: 'Add store' }).click();
  const storeDialog = page.getByRole('dialog', { name: 'Add store' });
  await storeDialog.getByLabel('Store name').fill('Config Pune Store');
  await storeDialog.getByRole('combobox', { name: 'State' }).click();
  await page.getByRole('option', { name: /Maharashtra/ }).click();
  await storeDialog.getByRole('button', { name: 'Create store' }).click();
  await expect(page.getByText(/Store Config Pune Store \(ST\d+\) created/)).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: 'Config Pune Store' })).toContainText(gstin);
});
