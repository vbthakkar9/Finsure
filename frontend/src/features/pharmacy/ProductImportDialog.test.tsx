import { fireEvent, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { signedIn } from '@/test/signedIn';
import { ProductImportDialog } from './ProductImportDialog';
import { ProductsPage } from '@/pages/products/ProductsPage';
import { manufacturerApi, productApi, productCategoryApi } from '@/api/endpoints';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn(), permissions: vi.fn() },
    productCategoryApi: { ...actual.productCategoryApi, list: vi.fn() },
    manufacturerApi: { ...actual.manufacturerApi, list: vi.fn() },
    productApi: { ...actual.productApi, list: vi.fn(), importFile: vi.fn(), downloadImportTemplate: vi.fn() },
  };
});

const xlsx = () => new File(['x'], 'products.xlsx', {
  type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
});

function choose(file: File) {
  fireEvent.change(screen.getByTestId('import-file'), { target: { files: [file] } });
}

describe('ProductImportDialog', { timeout: 30_000 }, () => {
  beforeEach(() => {
    signedIn(['PRODUCT_VIEW', 'PRODUCT_MANAGE']);
    vi.mocked(productApi.importFile).mockReset();
  });

  it('lists the problems of the preview and keeps Import disabled', async () => {
    vi.mocked(productApi.importFile).mockResolvedValue({
      totalRows: 3, validRows: 2, createdCount: 0, imported: false,
      errors: [{ row: 3, column: 'Manufacturer', message: "Manufacturer 'Nobody' not found: add it in Product setup first" }],
    });
    renderWithProviders(<ProductImportDialog open onClose={() => {}} />);
    choose(xlsx());

    expect(await screen.findByText(/Manufacturer 'Nobody' not found/)).toBeInTheDocument();
    expect(screen.getByText(/1 problem in/)).toBeInTheDocument();
    expect(productApi.importFile).toHaveBeenCalledWith(expect.any(File), true);
    expect(screen.getByRole('button', { name: 'Import' })).toBeDisabled();
  });

  it('imports all rows after a clean preview', async () => {
    const onClose = vi.fn();
    vi.mocked(productApi.importFile)
      .mockResolvedValueOnce({ totalRows: 2, validRows: 2, createdCount: 0, imported: false, errors: [] })
      .mockResolvedValueOnce({ totalRows: 2, validRows: 2, createdCount: 2, imported: true, errors: [] });
    renderWithProviders(<ProductImportDialog open onClose={onClose} />);
    choose(xlsx());

    const importButton = await screen.findByRole('button', { name: 'Import 2 products' });
    expect(importButton).toBeEnabled();
    await userEvent.click(importButton);

    expect(await screen.findByText('2 products imported')).toBeInTheDocument();
    expect(productApi.importFile).toHaveBeenLastCalledWith(expect.any(File), false);
    expect(onClose).toHaveBeenCalled();
  });
});

describe('ProductsPage import button', { timeout: 30_000 }, () => {
  beforeEach(() => {
    vi.mocked(productApi.list).mockResolvedValue({ items: [], page: 0, size: 25, totalItems: 0, totalPages: 0 });
    vi.mocked(productCategoryApi.list).mockResolvedValue([]);
    vi.mocked(manufacturerApi.list).mockResolvedValue({ items: [], page: 0, size: 100, totalItems: 0, totalPages: 0 });
  });

  it('is shown to users who manage products', async () => {
    signedIn(['PRODUCT_VIEW', 'PRODUCT_MANAGE']);
    renderWithProviders(<ProductsPage />, { route: '/products' });
    await userEvent.click(await screen.findByRole('button', { name: 'Import' }));
    expect(await screen.findByText('Import products from Excel')).toBeInTheDocument();
  });

  it('is hidden without the manage permission', async () => {
    signedIn(['PRODUCT_VIEW']);
    renderWithProviders(<ProductsPage />, { route: '/products' });
    expect(await screen.findByText('No products yet')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Import' })).not.toBeInTheDocument();
  });
});
