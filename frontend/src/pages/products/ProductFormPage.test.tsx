import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { Route, Routes } from 'react-router-dom';
import { renderWithProviders } from '@/test/renderWithProviders';
import { signedIn } from '@/test/signedIn';
import { ProductFormPage } from './ProductFormPage';
import { manufacturerApi, productApi, productCategoryApi, taxCategoryApi, unitApi } from '@/api/endpoints';
import { ApiError } from '@/api/client';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn(), permissions: vi.fn() },
    unitApi: { ...actual.unitApi, list: vi.fn() },
    taxCategoryApi: { ...actual.taxCategoryApi, list: vi.fn() },
    productCategoryApi: { ...actual.productCategoryApi, list: vi.fn() },
    manufacturerApi: { ...actual.manufacturerApi, list: vi.fn() },
    productApi: { ...actual.productApi, create: vi.fn(), similar: vi.fn() },
  };
});

function renderForm() {
  return renderWithProviders(
    <Routes>
      <Route path="/products/new" element={<ProductFormPage />} />
      <Route path="/products/:productId" element={<p>Product page</p>} />
    </Routes>,
    { route: '/products/new' },
  );
}

async function chooseOption(label: RegExp, option: RegExp) {
  await userEvent.click(screen.getByRole('combobox', { name: label }));
  await userEvent.click(await screen.findByRole('option', { name: option }));
}

async function fillRequired() {
  await userEvent.type(await screen.findByLabelText(/Product \(brand\) name/), 'Dolo 650');
  await chooseOption(/Pack unit/, /Strip/);
  await chooseOption(/Base unit/, /Tablet/);
  await userEvent.clear(screen.getByLabelText(/Units per pack/));
  await userEvent.type(screen.getByLabelText(/Units per pack/), '15');
  await chooseOption(/GST category/, /GST 5%/);
  await userEvent.type(screen.getByLabelText(/HSN code/), '30049099');
  await userEvent.type(screen.getByLabelText(/^MRP/), '33.60');
  await userEvent.type(screen.getByLabelText(/^Selling price/), '30');
}

describe('ProductFormPage', { timeout: 30_000 }, () => {
  beforeEach(() => {
    signedIn(['PRODUCT_VIEW', 'PRODUCT_MANAGE']);
    vi.mocked(unitApi.list).mockResolvedValue([
      { id: 'u-strip', code: 'STRIP', name: 'Strip', status: 'ACTIVE', version: 0 },
      { id: 'u-tab', code: 'TAB', name: 'Tablet', status: 'ACTIVE', version: 0 },
    ]);
    vi.mocked(taxCategoryApi.list).mockResolvedValue([{
      id: 't5', code: 'GST5', name: 'GST 5%', taxType: 'TAXABLE', gstRate: 5, cgstRate: 2.5, sgstRate: 2.5, igstRate: 5,
      cessRate: 0, status: 'ACTIVE', version: 0,
    }]);
    vi.mocked(productCategoryApi.list).mockResolvedValue([]);
    vi.mocked(manufacturerApi.list).mockResolvedValue({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 });
    vi.mocked(productApi.similar).mockResolvedValue([]);
    vi.mocked(productApi.create).mockReset();
  });

  it('refuses a selling price above the MRP before calling the server', async () => {
    renderForm();
    await fillRequired();
    await userEvent.clear(screen.getByLabelText(/^Selling price/));
    await userEvent.type(screen.getByLabelText(/^Selling price/), '40');
    await userEvent.click(screen.getByRole('button', { name: 'Create product' }));
    expect(await screen.findByText('The selling price cannot exceed the MRP')).toBeInTheDocument();
    expect(productApi.create).not.toHaveBeenCalled();
  });

  it('shows a duplicate barcode refused by the server next to the barcode field', async () => {
    vi.mocked(productApi.create).mockRejectedValue(new ApiError(409, 'DUPLICATE_BARCODE',
      'Barcode 8901030865275 is already assigned to Calpol (PRD00002)',
      [{ field: 'barcode', message: 'Barcode 8901030865275 is already assigned to Calpol (PRD00002)' }]));
    renderForm();
    await fillRequired();
    await userEvent.type(screen.getByLabelText(/^Barcode/), '8901030865275');
    await userEvent.click(screen.getByRole('button', { name: 'Create product' }));
    await waitFor(() => expect(productApi.create).toHaveBeenCalled());
    expect(vi.mocked(productApi.create).mock.calls[0][0]).toMatchObject({
      name: 'Dolo 650', packUnitId: 'u-strip', baseUnitId: 'u-tab', unitsPerPack: 15, mrp: 33.6, sellingPrice: 30,
      taxCategoryId: 't5', hsnCode: '30049099', barcode: '8901030865275',
    });
    const barcode = screen.getByLabelText(/^Barcode/);
    await waitFor(() => expect(barcode).toHaveAccessibleDescription(/already assigned to Calpol/));
  });

  it('warns about similar products and shows a duplicate product error', async () => {
    vi.mocked(productApi.similar).mockResolvedValue([
      { id: 'p9', code: 'PRD00009', name: 'Dolo 650', strength: '650 mg', manufacturerName: 'Micro Labs', status: 'ACTIVE' },
    ]);
    vi.mocked(productApi.create).mockRejectedValue(new ApiError(409, 'DUPLICATE_PRODUCT',
      'The same product already exists (PRD00009)', [{ field: 'name', message: 'The same product already exists (PRD00009)' }]));
    renderForm();
    await fillRequired();
    expect(await screen.findByText(/Similar products already exist/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Dolo 650 650 mg/ })).toHaveAttribute('href', '/products/p9');
    await userEvent.click(screen.getByRole('button', { name: 'Create product' }));
    expect(await screen.findAllByText('The same product already exists (PRD00009)')).not.toHaveLength(0);
  });
});
