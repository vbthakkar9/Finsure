import { expect, test, type Page } from '@playwright/test';
import { createOwner, randomGstin } from './helpers';

/**
 * Phase 6 journey: the owner enters a supplier invoice (stock comes in), returns part of it,
 * pays the rest and reads the supplier ledger.
 */
function nav(page: Page, name: string) {
  return page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name });
}

async function selectContext(page: Page, name: RegExp) {
  await page.getByRole('button', { name: /select organization/i }).click();
  await page.getByRole('menuitem', { name }).click();
}

test('owner enters a purchase invoice, returns goods, pays the supplier and reads the ledger', async ({ page }) => {
  const suffix = Date.now().toString(36);
  await createOwner(page, { email: `e2e-purchase-${suffix}@test.finsure.local`, business: `E2E Purchase Pharma ${suffix}`, ownerName: 'E2E Purchase Owner', storeName: 'Purchase Main Store', city: 'Rajkot' });

  // Master data through the API (covered by the Phase 4 journey).
  const me = (await (await page.request.get('/api/v1/auth/me')).json()).data;
  const headers = { 'X-Organization-Id': me.organizations[0].id as string };
  const units = (await (await page.request.get('/api/v1/units', { headers })).json()).data as { id: string; code: string }[];
  const taxes = (await (await page.request.get('/api/v1/tax-categories', { headers })).json()).data as { id: string; code: string }[];
  const product = await page.request.post('/api/v1/products', {
    headers,
    data: {
      name: 'Buyol 250', productType: 'MEDICINE', packUnitId: units.find((u) => u.code === 'STRIP')!.id,
      baseUnitId: units.find((u) => u.code === 'TAB')!.id, unitsPerPack: 10, allowLooseSale: false, hsnCode: '30049099',
      taxCategoryId: taxes.find((t) => t.code === 'GST5')!.id, mrp: 50, sellingPrice: 45, schedule: 'NONE', prescriptionRequired: false,
    },
  });
  expect(product.status(), await product.text()).toBe(201);
  const supplierName = `E2E Distributors ${suffix}`;
  const supplier = await page.request.post('/api/v1/suppliers', { headers, data: { name: supplierName, gstin: randomGstin('24'), creditDays: 30 } });
  expect(supplier.status(), await supplier.text()).toBe(201);

  await page.reload();
  await selectContext(page, /Purchase Main Store/);
  await nav(page, 'Purchases').click();
  await page.getByRole('button', { name: 'Enter invoice' }).click();

  // 10 strips + 2 free at 30, 10% discount: taxable 270, GST 13.50, net 284.
  await page.getByRole('combobox', { name: 'Supplier' }).fill('E2E Distributors');
  await page.getByRole('option', { name: new RegExp(supplierName) }).click();
  await page.getByLabel('Bill number').fill(`B-${suffix}`);
  await page.getByRole('combobox', { name: 'Product' }).fill('Buyol');
  await page.getByRole('option', { name: /Buyol 250/ }).click();
  await page.getByLabel('Batch', { exact: true }).fill('E2EP1');
  await page.getByLabel('Expiry', { exact: true }).fill('2028-12-31');
  await page.getByLabel('Qty', { exact: true }).fill('10');
  await page.getByLabel('Free', { exact: true }).fill('2');
  await page.getByLabel('Rate', { exact: true }).fill('30');
  await page.getByLabel('Disc %', { exact: true }).fill('10');
  await page.getByLabel('Bill total').fill('284');
  await page.getByRole('button', { name: 'Save draft' }).click();
  await expect(page.getByText(/Invoice PUR\/.+ saved as draft/)).toBeVisible();
  await page.getByRole('button', { name: 'Submit and post' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Submit' }).click();
  await expect(page.getByText(/posted, stock received/)).toBeVisible();
  await expect(page.getByText('₹284.00').first()).toBeVisible();

  // Return 2 strips: 2 x 22.50 = 45 + GST 2.26 -> 47 (rounded).
  await page.getByRole('button', { name: 'Return goods' }).click();
  await page.getByLabel('Return Buyol 250 E2EP1').fill('2');
  await page.getByRole('button', { name: 'Save draft return' }).click();
  await expect(page.getByText(/Return PRT\/.+ saved as draft/)).toBeVisible();
  await page.getByRole('button', { name: 'Post return' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Post return' }).click();
  await expect(page.getByText(/PRT\/.+: posted/)).toBeVisible();

  // Pay the rest from the invoice.
  await page.getByRole('link', { name: /PUR\// }).first().click();
  await expect(page.getByText('Outstanding')).toBeVisible();
  await page.getByRole('button', { name: 'Record payment' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Amount').fill('237');
  await dialog.getByLabel('Reference').fill(`UTR${suffix}`);
  await dialog.getByRole('button', { name: 'Allocate oldest first' }).click();
  await dialog.getByRole('button', { name: 'Record payment' }).click();
  await expect(page.getByText(/Payment PAY\/.+ recorded/)).toBeVisible();

  // Stock and the supplier ledger.
  await nav(page, 'Inventory').click();
  await expect(page).toHaveURL(/\/inventory$/);
  await expect(page.getByRole('row').filter({ hasText: 'Buyol 250' })).toContainText('10 STRIP');
  await nav(page, 'Suppliers').click();
  await page.getByRole('row').filter({ hasText: supplierName }).getByRole('link', { name: 'Ledger' }).click();
  await expect(page.getByRole('row').filter({ hasText: 'Purchase invoice' })).toContainText('₹284.00');
  await expect(page.getByRole('row').filter({ hasText: 'Purchase return' })).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: 'Payment' }).last()).toContainText('₹0.00');
  await expect(page.getByText('Nothing outstanding.')).toBeVisible();
});
