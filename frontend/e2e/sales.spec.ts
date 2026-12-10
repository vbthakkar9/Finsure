import { expect, test, type Page } from '@playwright/test';
import { createOwner, randomGstin } from './helpers';

/**
 * Phase 7 journey: stock arrives by a purchase invoice (API); the counter scans a barcode twice,
 * splits the payment between cash and UPI, gives change and prints; a pack is taken back for a
 * cash refund; a credit sale is settled by a receipt.
 */
function nav(page: Page, name: string) {
  return page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name, exact: true });
}

async function selectContext(page: Page, name: RegExp) {
  await page.getByRole('button', { name: /select organization/i }).click();
  await page.getByRole('menuitem', { name }).click();
}

test('counter bills by barcode with split payment, takes a return and settles a credit sale', async ({ page }) => {
  const suffix = Date.now().toString(36);
  await createOwner(page, { email: `e2e-sales-${suffix}@test.finsure.local`, business: `E2E Sales Pharma ${suffix}`, ownerName: 'E2E Sales Owner', storeName: 'Sales Main Store', city: 'Surat', gstin: randomGstin('24') });

  const me = (await (await page.request.get('/api/v1/auth/me')).json()).data;
  const orgId = me.organizations[0].id as string;
  const org = { 'X-Organization-Id': orgId };
  const store = (await (await page.request.get('/api/v1/stores', { headers: org })).json()).data[0] as { id: string };
  const atStore = { ...org, 'X-Store-Id': store.id };
  const units = (await (await page.request.get('/api/v1/units', { headers: org })).json()).data as { id: string; code: string }[];
  const taxes = (await (await page.request.get('/api/v1/tax-categories', { headers: org })).json()).data as { id: string; code: string }[];
  const created = await page.request.post('/api/v1/products', {
    headers: org,
    data: {
      name: 'Salol 500', productType: 'MEDICINE', packUnitId: units.find((u) => u.code === 'STRIP')!.id,
      baseUnitId: units.find((u) => u.code === 'TAB')!.id, unitsPerPack: 10, allowLooseSale: false, hsnCode: '30049099',
      taxCategoryId: taxes.find((t) => t.code === 'GST5')!.id, mrp: 50, sellingPrice: 45, schedule: 'NONE', prescriptionRequired: false,
    },
  });
  expect(created.status(), await created.text()).toBe(201);
  const productId = (await created.json()).data.id as string;
  const barcodes = (await (await page.request.post(`/api/v1/products/${productId}/barcodes/generate`, { headers: org, data: {} })).json()).data as { barcode: string }[];
  const barcode = barcodes[0].barcode;
  const supplier = (await (await page.request.post('/api/v1/suppliers', { headers: org, data: { name: `Sales Supplier ${suffix}`, gstin: randomGstin('24') } })).json()).data;
  const draft = await page.request.post('/api/v1/purchase-invoices', {
    headers: atStore,
    data: { supplierId: supplier.id, supplierInvoiceNo: `S-${suffix}`, supplierInvoiceDate: new Date().toISOString().slice(0, 10),
      lines: [{ productId, batchNo: 'SALE1', expiryDate: '2028-12-31', mrp: 50, quantity: 20, rate: 30 }] },
  });
  expect(draft.status(), await draft.text()).toBe(201);
  const inv = (await draft.json()).data;
  const posted = await page.request.post(`/api/v1/purchase-invoices/${inv.id}/submit`, { headers: atStore, data: { version: inv.version } });
  expect(posted.status(), await posted.text()).toBe(200);
  const customerName = `Credit Customer ${suffix}`;
  const customer = await page.request.post('/api/v1/customers', { headers: org, data: { name: customerName, creditLimit: 1000 } });
  expect(customer.status(), await customer.text()).toBe(201);

  await page.reload();
  await selectContext(page, /Sales Main Store/);
  await nav(page, 'Billing').click();

  // Scan the same strip twice: 2 x 45 = 90.
  const search = page.getByLabel('Search medicine');
  await search.fill(barcode);
  await search.press('Enter');
  await expect(page.getByLabel('Bill total')).toHaveText('₹45.00');
  await search.fill(barcode);
  await search.press('Enter');
  await expect(page.getByLabel('Bill total')).toHaveText('₹90.00');

  // 50 in cash (100 received), 40 by UPI.
  await page.getByLabel('Payment amount 1').fill('50');
  await page.getByRole('button', { name: 'Split payment' }).click();
  await expect(page.getByLabel('Payment amount 2')).toHaveValue('40');
  await page.getByLabel('Payment reference 2').fill(`UPI${suffix}`);
  await page.getByLabel('Cash received').fill('100');
  await expect(page.getByLabel('Change', { exact: true })).toHaveText('Change ₹50.00');
  await page.keyboard.press('F10');
  const done = page.getByRole('dialog');
  await expect(done.getByText(/Bill INV\/.+ saved/)).toBeVisible();
  await expect(done.getByText('Give change ₹50.00')).toBeVisible();
  await done.getByRole('button', { name: 'Open' }).click();
  await expect(page.getByRole('heading', { name: /Bill INV\// })).toBeVisible();
  const billUrl = page.url();

  // The printable bill.
  await page.goto(`${billUrl}/print`);
  await expect(page.getByTestId('invoice-print')).toContainText('TAX INVOICE');
  await expect(page.getByTestId('invoice-print')).toContainText('Salol 500');
  await page.goto(billUrl);

  // Take one strip back for a cash refund.
  await page.getByRole('button', { name: 'Return items' }).click();
  await page.getByLabel('Take back Salol 500 SALE1').fill('1');
  await page.getByRole('button', { name: 'Take back' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Post credit note' }).click();
  await expect(page.getByText(/Credit note CN\/.+: Cash ₹45.00/)).toBeVisible();

  // A credit sale to a customer, then the payment received.
  await nav(page, 'Billing').click();
  await page.getByLabel('Search medicine').fill(barcode);
  await page.getByLabel('Search medicine').press('Enter');
  await expect(page.getByLabel('Bill total')).toHaveText('₹45.00');
  await page.getByRole('combobox', { name: /Customer/ }).fill('Credit Customer');
  await page.getByRole('option', { name: new RegExp(customerName) }).click();
  await page.getByRole('combobox', { name: 'Mode' }).first().click();
  await page.getByRole('option', { name: 'Credit' }).click();
  await page.getByRole('button', { name: /Save bill/ }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Open' }).click();
  await expect(page.getByText(/due ₹45.00/)).toBeVisible();
  await page.getByRole('button', { name: 'Receive payment' }).click();
  const receipt = page.getByRole('dialog');
  await receipt.getByLabel('Amount').fill('45');
  await receipt.getByRole('button', { name: 'Allocate oldest first' }).click();
  await receipt.getByRole('button', { name: 'Record receipt' }).click();
  await expect(page.getByText(/Receipt RCT\/.+ recorded/)).toBeVisible();
  await page.getByRole('link', { name: customerName }).click();
  await expect(page.getByText('Nothing outstanding.')).toBeVisible();

  // Stock: 20 bought, 3 sold, 1 returned.
  await nav(page, 'Inventory').click();
  await expect(page).toHaveURL(/\/inventory$/);
  await expect(page.getByRole('row').filter({ hasText: 'Salol 500' })).toContainText('18 STRIP');
});
