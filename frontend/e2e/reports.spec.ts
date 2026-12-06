import { expect, test, type Page } from '@playwright/test';
import { createOwner, randomGstin } from './helpers';

/**
 * Phase 9 journey: after a purchase and two bills (API), the dashboard shows today's sales; the
 * owner runs the Sales summary, sees the totals and downloads it as Excel.
 */
function nav(page: Page, name: string) {
  return page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name, exact: true });
}

async function selectContext(page: Page, name: RegExp) {
  await page.getByRole('button', { name: /select organization/i }).click();
  await page.getByRole('menuitem', { name }).click();
}

test('dashboard shows today\'s sales and the sales summary exports to Excel', async ({ page }) => {
  const suffix = Date.now().toString(36);
  await createOwner(page, { email: `e2e-reports-${suffix}@test.finsure.local`, business: `E2E Reports Pharma ${suffix}`, ownerName: 'E2E Reports Owner', storeName: 'Reports Main Store', city: 'Anand' });

  const me = (await (await page.request.get('/api/v1/auth/me')).json()).data;
  const org = { 'X-Organization-Id': me.organizations[0].id as string };
  const store = (await (await page.request.get('/api/v1/stores', { headers: org })).json()).data[0] as { id: string };
  const atStore = { ...org, 'X-Store-Id': store.id };
  const units = (await (await page.request.get('/api/v1/units', { headers: org })).json()).data as { id: string; code: string }[];
  const taxes = (await (await page.request.get('/api/v1/tax-categories', { headers: org })).json()).data as { id: string; code: string }[];
  const product = (await (await page.request.post('/api/v1/products', {
    headers: org,
    data: { name: 'Reportol 100', productType: 'MEDICINE', packUnitId: units.find((u) => u.code === 'STRIP')!.id,
      baseUnitId: units.find((u) => u.code === 'TAB')!.id, unitsPerPack: 10, allowLooseSale: false, hsnCode: '30049099',
      taxCategoryId: taxes.find((t) => t.code === 'GST5')!.id, mrp: 50, sellingPrice: 45, schedule: 'NONE', prescriptionRequired: false },
  })).json()).data;
  const supplier = (await (await page.request.post('/api/v1/suppliers', { headers: org, data: { name: `Reports Supplier ${suffix}`, gstin: randomGstin('24') } })).json()).data;
  const draft = (await (await page.request.post('/api/v1/purchase-invoices', {
    headers: atStore,
    data: { supplierId: supplier.id, supplierInvoiceNo: `R-${suffix}`, supplierInvoiceDate: new Date().toISOString().slice(0, 10),
      lines: [{ productId: product.id, batchNo: 'REP1', expiryDate: '2028-12-31', mrp: 50, quantity: 20, rate: 30 }] },
  })).json()).data;
  expect((await page.request.post(`/api/v1/purchase-invoices/${draft.id}/submit`, { headers: atStore, data: { version: draft.version } })).status()).toBe(200);
  const batch = ((await (await page.request.get(`/api/v1/sales/products/${product.id}/batches`, { headers: atStore })).json()).data)[0];
  for (const qty of [2, 1]) {
    const res = await page.request.post('/api/v1/sales-invoices', {
      headers: atStore,
      data: { clientRequestId: crypto.randomUUID(), prescriptionConfirmed: false,
        lines: [{ productId: product.id, batchId: batch.batchId, quantity: qty }], payments: [{ mode: 'CASH', amount: 45 * qty }] },
    });
    expect(res.status(), await res.text()).toBe(201);
  }

  await page.reload();
  await selectContext(page, /Reports Main Store/);
  await nav(page, 'Dashboard').click();
  await expect(page.getByText('Sales today')).toBeVisible();
  await expect(page.getByText('2 bills').first()).toBeVisible();
  await expect(page.getByText('₹135.00').first()).toBeVisible();

  await nav(page, 'Reports').click();
  await page.getByRole('button', { name: /Sales summary/ }).click();
  await expect(page.getByRole('heading', { name: 'Sales summary', level: 1 })).toBeVisible();
  const table = page.getByRole('table', { name: 'Sales summary' });
  await expect(table).toContainText('₹135.00');
  await expect(table).toContainText('Total');

  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Excel' }).click();
  const file = await download;
  expect(file.suggestedFilename()).toMatch(/^sales-summary_.*\.xlsx$/);

  await page.goto('/reports/exports');
  await expect(page.getByRole('heading', { name: 'My exports' })).toBeVisible();
});
