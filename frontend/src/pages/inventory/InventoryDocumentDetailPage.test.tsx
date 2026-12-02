import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { signedIn } from '@/test/signedIn';
import { inventoryDocApi } from '@/api/inventory';
import { InventoryDocumentDetailPage } from './InventoryDocumentDetailPage';
import type { InventoryDoc, InventoryDocLine } from '@/types/inventory';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn(), permissions: vi.fn() },
  };
});
vi.mock('@/api/inventory', async (orig) => {
  const actual = await orig<typeof import('@/api/inventory')>();
  return {
    ...actual,
    inventoryDocApi: { ...actual.inventoryDocApi, get: vi.fn(), approve: vi.fn(), saveCounts: vi.fn(), submit: vi.fn() },
    stockApi: { ...actual.stockApi, ledger: vi.fn() },
  };
});

const line = (patch: Partial<InventoryDocLine>): InventoryDocLine => ({
  id: 'l1', lineNo: 1, productId: 'p1', productCode: 'PRD1', productName: 'Dolo 650', strength: null, packUnitCode: 'STRIP',
  allowLooseSale: false, batchId: 'b1', batchNo: 'B1', mfgDate: null, expiryDate: '2027-06-30', mrp: 50, costPrice: 30,
  sellingPrice: 45, supplierId: null, supplierName: null, quantity: -3, systemQuantity: null, countedQuantity: null,
  currentQuantity: 10, reasonCode: 'LOST', remarks: null, ...patch,
});

const doc = (patch: Partial<InventoryDoc>): InventoryDoc => ({
  id: 'd1', docType: 'ADJUSTMENT', docNo: 'ADJ/26-27/00001', docDate: '2026-12-02', status: 'PENDING_APPROVAL',
  storeId: 's1', storeName: 'Navrangpura', targetStoreId: null, targetStoreName: null, reason: 'Shelf check', remarks: null,
  countCategoryId: null, countCategoryName: null, createdBy: 'u2', createdByName: 'Manager', createdAt: '2026-12-02T10:00:00Z',
  submittedByName: 'Manager', submittedAt: '2026-12-02T10:01:00Z', approvedByName: null, approvedAt: null,
  rejectedByName: null, rejectedAt: null, rejectionReason: null, postedByName: null, postedAt: null,
  cancelledByName: null, cancelledAt: null, lines: [line({})],
  actions: { edit: false, submit: false, approve: true, reject: true, cancel: true, needsApproval: true },
  version: 2, ...patch,
});

function renderPage() {
  return renderWithProviders(
    <Routes><Route path="/inventory/documents/:docId" element={<InventoryDocumentDetailPage />} /></Routes>,
    { route: '/inventory/documents/d1' },
  );
}

describe('InventoryDocumentDetailPage', () => {
  beforeEach(() => {
    signedIn(['INVENTORY_VIEW', 'INVENTORY_APPROVE']);
    vi.mocked(inventoryDocApi.approve).mockReset();
  });

  it('shows only the actions the server allows and approves with the current version', async () => {
    vi.mocked(inventoryDocApi.get).mockResolvedValue(doc({}));
    vi.mocked(inventoryDocApi.approve).mockResolvedValue(doc({ status: 'POSTED', postedAt: '2026-12-02T11:00:00Z',
      actions: { edit: false, submit: false, approve: false, reject: false, cancel: false, needsApproval: true } }));
    renderPage();
    expect(await screen.findByText('Stock adjustment ADJ/26-27/00001')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Submit/ })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Approve' }));
    const dialog = await screen.findByRole('dialog');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Approve' }));
    await waitFor(() => expect(inventoryDocApi.approve).toHaveBeenCalledWith('d1', 2));
  });

  it('explains when the user must leave approval to someone else', async () => {
    vi.mocked(inventoryDocApi.get).mockResolvedValue(doc({
      actions: { edit: false, submit: false, approve: false, reject: true, cancel: true, needsApproval: true },
    }));
    renderPage();
    expect(await screen.findByText(/another user must approve it/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  });

  it('shows count differences and blocks submitting unsaved counts', async () => {
    vi.mocked(inventoryDocApi.get).mockResolvedValue(doc({
      docType: 'COUNT', docNo: 'CNT/26-27/00001', status: 'DRAFT',
      lines: [line({ quantity: null, systemQuantity: 10, currentQuantity: 10, reasonCode: null })],
      actions: { edit: true, submit: true, approve: false, reject: false, cancel: true, needsApproval: false },
    }));
    vi.mocked(inventoryDocApi.saveCounts).mockImplementation(async () => doc({}));
    renderPage();
    const input = await screen.findByLabelText('Counted Dolo 650 B1');
    expect(screen.getByRole('button', { name: 'Submit and post' })).toBeEnabled();
    await userEvent.type(input, '8');
    expect(screen.getByText('-2')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Submit and post' })).toBeDisabled();

    await userEvent.clear(input);
    await userEvent.type(input, '8.5');
    await userEvent.click(screen.getByRole('button', { name: 'Save counts' }));
    expect(await screen.findByText('Whole packs')).toBeInTheDocument();
    expect(inventoryDocApi.saveCounts).not.toHaveBeenCalled();
  });
});
