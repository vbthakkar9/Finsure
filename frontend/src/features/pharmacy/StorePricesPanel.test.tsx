import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { signedIn } from '@/test/signedIn';
import { StorePricesPanel } from './StorePricesPanel';
import { productApi } from '@/api/endpoints';
import { ApiError } from '@/api/client';
import type { Product, StoreProductSetting } from '@/types/api';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn(), permissions: vi.fn() },
    productApi: { ...actual.productApi, storeSettings: vi.fn(), saveStoreSetting: vi.fn(), resetStoreSetting: vi.fn() },
  };
});

const product = {
  id: 'p1', name: 'Ecosprin 75', sellingPrice: 45, mrp: 50,
} as Product;

const row = (storeId: string, storeName: string, canManage: boolean, extra: Partial<StoreProductSetting> = {}): StoreProductSetting => ({
  storeId, storeCode: storeId.toUpperCase(), storeName, overridden: false, sellingPrice: null, effectivePrice: 45,
  minStock: null, reorderLevel: null, reorderQuantity: null, active: true, shelfLocation: null, version: null, canManage, ...extra,
});

describe('StorePricesPanel', () => {
  beforeEach(() => {
    signedIn(['PRODUCT_VIEW']);
    vi.mocked(productApi.storeSettings).mockResolvedValue([
      row('s1', 'Navrangpura', true, { overridden: true, sellingPrice: 42.5, effectivePrice: 42.5, version: 3 }),
      row('s2', 'Satellite', false),
    ]);
    vi.mocked(productApi.saveStoreSetting).mockReset();
  });

  it('offers editing only for stores the user may manage', async () => {
    renderWithProviders(<StorePricesPanel product={product} />);
    expect(await screen.findByText('Navrangpura')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Edit Navrangpura' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Edit Satellite' })).not.toBeInTheDocument();
    expect(screen.getByText('Store price')).toBeInTheDocument();
  });

  it('saves a store price with the current version and shows a refusal from the server', async () => {
    vi.mocked(productApi.saveStoreSetting).mockRejectedValue(new ApiError(400, 'PRICE_RULE',
      'The store selling price cannot exceed the MRP (50.00)',
      [{ field: 'sellingPrice', message: 'The store selling price cannot exceed the MRP (50.00)' }]));
    renderWithProviders(<StorePricesPanel product={product} />);
    await userEvent.click(await screen.findByRole('button', { name: 'Edit Navrangpura' }));
    const dialog = await screen.findByRole('dialog');
    const price = within(dialog).getByLabelText(/Store selling price/);
    await userEvent.clear(price);
    await userEvent.type(price, '49');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(productApi.saveStoreSetting).toHaveBeenCalledWith('p1', 's1',
      expect.objectContaining({ sellingPrice: 49, active: true, version: 3 })));
    await waitFor(() => expect(price).toHaveAccessibleDescription(/cannot exceed the MRP/));
  });
});
