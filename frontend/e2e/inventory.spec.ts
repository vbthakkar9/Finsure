import { expect, test, type Page } from '@playwright/test';
import { createOwner } from './helpers';

/**
 * Phase 5 journey: the owner enters opening stock for a new product, writes off damaged packs
 * through the approval flow, and sees the stock, batches and ledger change.
 */
function nav(page: Page, name: string) {
  return page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name });
}

async function selectContext(page: Page, name: RegExp) {
  await page.getByRole('button', { name: /select organization/i }).click();
  await page.getByRole('menuitem', { name }).click();
}

test('owner enters opening stock, writes off damaged packs with approval and reads the ledger', async ({ page }) => {
  const suffix = Date.now().toString(36);
  await createOwner(page, { email: `e2e-stock-${suffix}@test.finsure.local`, business: `E2E Stock Pharma ${suffix}`, ownerName: 'E2E Stock Owner', storeName: 'Stock Main Store', city: 'Vadodara' });

  // Master data through the API (covered by the Phase 4 journey), using the browser session.
  const me = (await (await page.request.get('/api/v1/auth/me')).json()).data;
  const orgId = me.organizations[0].id as string;
  const headers = { 'X-Organization-Id': orgId };
  const units = (await (await page.request.get('/api/v1/units', { headers })).json()).data as { id: string; code: string }[];
  const taxes = (await (await page.request.get('/api/v1/tax-categories', { headers })).json()).data as { id: string; code: string }[];
  const created = await page.request.post('/api/v1/products', {
    headers,
    data: {
      name: 'Stockol 500', productType: 'MEDICINE', strength: '500 mg', packUnitId: units.find((u) => u.code === 'STRIP')!.id,
      baseUnitId: units.find((u) => u.code === 'TAB')!.id, unitsPerPack: 10, allowLooseSale: false, hsnCode: '30049099',
      taxCategoryId: taxes.find((t) => t.code === 'GST5')!.id, mrp: 50, sellingPrice: 45, schedule: 'NONE', prescriptionRequired: false,
    },
  });
  expect(created.status(), await created.text()).toBe(201);
  // One person runs this store: allow approving one's own stock changes.
  const store = (await (await page.request.get('/api/v1/stores', { headers })).json()).data[0] as { id: string };
  const setting = await page.request.put(`/api/v1/configurations/STORE/${store.id}/inventory.allow_self_approval`,
    { headers, data: { value: true } });
  expect(setting.status(), await setting.text()).toBe(200);

  await page.reload();
  await selectContext(page, /Stock Main Store/);
  await nav(page, 'Inventory').click();
  await expect(page.getByRole('heading', { name: 'Inventory' })).toBeVisible();

  // Opening stock: one batch of 10 strips.
  await page.getByRole('button', { name: 'Opening stock' }).click();
  await page.getByRole('combobox', { name: 'Product' }).fill('Stockol');
  await page.getByRole('option', { name: /Stockol 500/ }).click();
  await page.getByLabel('Batch no.').fill('E2EB1');
  await page.getByLabel('Expiry date').fill('2028-06-30');
  await page.getByLabel('Cost per pack').fill('30');
  await page.getByLabel('Quantity').fill('10');
  await page.getByRole('button', { name: 'Save draft' }).click();
  await expect(page.getByText(/Opening stock OPN\/.+ saved as draft/)).toBeVisible();
  await page.getByRole('button', { name: 'Submit and post' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Submit' }).click();
  await expect(page.getByText(/: posted/)).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: 'Opening stock' }).first()).toContainText('+10');

  // Write off 2 damaged strips; the store requires approval.
  await page.getByRole('tab', { name: 'Documents' }).click();
  await page.getByRole('button', { name: 'New document' }).click();
  await page.getByRole('menuitem', { name: /Write-off/ }).click();
  await page.getByRole('combobox', { name: 'Product' }).fill('Stockol');
  await page.getByRole('option', { name: /Stockol 500/ }).click();
  await page.getByRole('combobox', { name: 'Batch' }).click();
  await page.getByRole('option', { name: /E2EB1/ }).click();
  await page.getByLabel('Quantity').fill('2');
  await page.getByRole('combobox', { name: 'Reason' }).last().click();
  await page.getByRole('option', { name: 'Damaged' }).click();
  await page.getByRole('button', { name: 'Save draft' }).click();
  await expect(page.getByText(/Write-off WOF\/.+ saved as draft/)).toBeVisible();
  await page.getByRole('button', { name: 'Submit for approval' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Submit' }).click();
  await expect(page.getByText('Pending approval').first()).toBeVisible();
  await page.getByRole('button', { name: 'Approve' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Approve' }).click();
  await expect(page.getByText(/: posted/)).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: 'Damage write-off' })).toContainText('-2');

  // Stock list and ledger.
  await page.getByRole('tab', { name: 'Stock', exact: true }).click();
  await expect(page).toHaveURL(/\/inventory$/);
  // The document page (its lines and movements) must be gone before reading the stock rows.
  await expect(page.getByRole('table', { name: 'Lines' })).toHaveCount(0);
  const row = page.getByRole('row').filter({ hasText: 'Stockol 500' });
  await expect(row).toContainText('8 STRIP');
  await row.click();
  await expect(page.getByRole('table', { name: 'Batches' })).toContainText('E2EB1');
  await page.getByRole('tab', { name: 'Stock ledger' }).click();
  await expect(page.getByRole('row').filter({ hasText: 'Damage write-off' })).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: 'Opening stock' })).toBeVisible();
});
