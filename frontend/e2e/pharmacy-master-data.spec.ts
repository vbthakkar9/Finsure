import { expect, test, type Page } from '@playwright/test';
import { createOwner, randomGstin } from './helpers';

/**
 * Phase 4 journey: the owner sets up a manufacturer, creates a catalogue product with an
 * in-store barcode, finds it by barcode, gives the second store its own price and sees each
 * store's price through the context selector, then adds a customer and a supplier.
 */
function nav(page: Page, name: string) {
  return page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name });
}

async function selectContext(page: Page, name: RegExp) {
  await page.getByRole('button', { name: /select organization/i }).click();
  await page.getByRole('menuitem', { name }).click();
}

async function choose(page: Page, label: string, option: RegExp) {
  await page.getByRole('combobox', { name: label }).click();
  await page.getByRole('option', { name: option }).click();
}

test('owner builds the shared catalogue with store prices, customers and suppliers', async ({ page }) => {
  const suffix = Date.now().toString(36);
  await createOwner(page, { email: `e2e-master-${suffix}@test.finsure.local`, business: `E2E Master Pharma ${suffix}`, ownerName: 'E2E Master Owner', storeName: 'Master Main Store', city: 'Surat' });

  await nav(page, 'Onboarding').click();
  await page.locator('input[name="stores.0.store.name"]').fill('Master Second Store');
  await page.getByRole('button', { name: 'Create 1 store' }).click();
  await expect(page.getByText('1 store added')).toBeVisible();

  // Product setup: a manufacturer.
  const manufacturer = `E2E Labs ${suffix}`;
  await nav(page, 'Products').click();
  await page.getByRole('button', { name: 'Product setup' }).click();
  await page.getByRole('tab', { name: 'Manufacturers' }).click();
  await page.getByRole('button', { name: 'Add manufacturer' }).click();
  const mDialog = page.getByRole('dialog', { name: 'Add manufacturer' });
  await mDialog.getByLabel(/^Name/).fill(manufacturer);
  await mDialog.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Manufacturer saved')).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: manufacturer })).toBeVisible();

  // A catalogue product.
  await nav(page, 'Products').click();
  await page.getByRole('button', { name: 'Add product' }).click();
  await page.getByLabel('Product (brand) name').fill('Pacimol 650');
  await page.getByLabel('Generic name').fill('Paracetamol');
  await page.getByLabel('Strength').fill('650 mg');
  await page.getByRole('combobox', { name: 'Manufacturer' }).fill('E2E Labs');
  await page.getByRole('option', { name: manufacturer }).click();
  await choose(page, 'Pack unit', /Strip/);
  await choose(page, 'Base unit', /Tablet/);
  await page.getByLabel('Units per pack').fill('15');
  await choose(page, 'GST category', /GST 5%/);
  await page.getByLabel('HSN code').fill('30049099');
  await page.getByLabel('MRP').fill('33.60');
  await page.getByLabel('Selling price').fill('30');
  await page.getByRole('button', { name: 'Create product' }).click();
  await expect(page.getByText(/Product Pacimol 650 \(PRD\d+\) created/)).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Pacimol 650 650 mg' })).toBeVisible();

  // An in-store barcode, then search by it.
  await page.getByRole('tab', { name: /Barcodes/ }).click();
  await page.getByRole('button', { name: 'Generate in-store barcode' }).click();
  const toast = page.getByText(/Barcode 2\d{12} generated/);
  await expect(toast).toBeVisible();
  const barcode = (await toast.textContent())!.match(/2\d{12}/)![0];
  await expect(page.getByText('Primary')).toBeVisible();
  const productUrl = page.url();

  await nav(page, 'Products').click();
  await page.getByRole('textbox', { name: /Search name/ }).fill(barcode);
  await expect(page.getByRole('row')).toHaveCount(2);
  await expect(page.getByRole('row').nth(1)).toContainText('Pacimol 650');

  // The second store sells it cheaper.
  await page.goto(productUrl);
  await page.getByRole('tab', { name: 'Store prices' }).click();
  await page.getByRole('button', { name: 'Edit Master Second Store' }).click();
  const sDialog = page.getByRole('dialog', { name: /Pacimol 650 at Master Second Store/ });
  await sDialog.getByLabel('Store selling price').fill('28');
  await sDialog.getByLabel('Shelf location').fill('B-2');
  await sDialog.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText('Saved for Master Second Store')).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: 'Master Second Store' })).toContainText('₹28.00');

  await selectContext(page, /Master Second Store/);
  await nav(page, 'Products').click();
  await expect(page.getByRole('row').filter({ hasText: 'Pacimol 650' })).toContainText('₹28.00');
  await selectContext(page, /Master Main Store/);
  await expect(page.getByRole('row').filter({ hasText: 'Pacimol 650' })).toContainText('₹30.00');
  await selectContext(page, /All stores/);

  // A customer and a supplier.
  const mobile = `9${Date.now().toString().slice(-9)}`;
  await nav(page, 'Customers').click();
  await page.getByRole('button', { name: 'Add customer' }).click();
  const cDialog = page.getByRole('dialog', { name: 'Add customer' });
  await cDialog.getByLabel(/^Name/).fill('Ramesh Patel');
  await cDialog.getByLabel('Mobile').fill(mobile);
  await cDialog.getByRole('button', { name: 'Save customer' }).click();
  await expect(page.getByText(/Customer Ramesh Patel \(CUS\d+\) saved/)).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: 'Ramesh Patel' })).toContainText(mobile);

  const gstin = randomGstin('24');
  await nav(page, 'Suppliers').click();
  await page.getByRole('button', { name: 'Add supplier' }).click();
  const supDialog = page.getByRole('dialog', { name: 'Add supplier' });
  await supDialog.getByLabel(/^Name/).fill('Gujarat Distributors');
  await supDialog.getByLabel('GSTIN').fill(gstin);
  await supDialog.getByRole('button', { name: 'Save supplier' }).click();
  await expect(page.getByText(/Supplier Gujarat Distributors \(SUP\d+\) saved/)).toBeVisible();
  const row = page.getByRole('row').filter({ hasText: 'Gujarat Distributors' });
  await expect(row).toContainText(gstin);
  await expect(row).toContainText('Gujarat');
});
