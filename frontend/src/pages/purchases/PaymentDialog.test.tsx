import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { signedIn } from '@/test/signedIn';
import { supplierPaymentApi } from '@/api/purchase';
import { PaymentDialog } from './PurchaseListPages';
import type { SupplierLedger, SupplierPayment } from '@/types/purchase';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return { ...actual, authApi: { ...actual.authApi, me: vi.fn() }, meApi: { ...actual.meApi, context: vi.fn(), permissions: vi.fn() } };
});
vi.mock('@/api/purchase', async (orig) => {
  const actual = await orig<typeof import('@/api/purchase')>();
  return { ...actual, supplierPaymentApi: { ...actual.supplierPaymentApi, ledger: vi.fn(), create: vi.fn() } };
});

const ledger = {
  supplierId: 'sup1', supplierName: 'Gujarat Distributors', supplierCode: 'SUP00001', organizationWide: true,
  openingBalance: 0, totalCredit: 945, totalDebit: 0, closingBalance: 945, overdueAmount: 0, entries: [],
  outstandingInvoices: [
    { id: 'i2', docNo: 'PUR/26-27/00002', supplierInvoiceNo: 'B2', supplierInvoiceDate: '2026-12-01', dueDate: '2026-12-31', storeName: 'Main', netAmount: 630, paidAmount: 0, returnedAmount: 0, outstanding: 630, overdue: false },
    { id: 'i1', docNo: 'PUR/26-27/00001', supplierInvoiceNo: 'B1', supplierInvoiceDate: '2026-11-01', dueDate: '2026-12-01', storeName: 'Main', netAmount: 315, paidAmount: 0, returnedAmount: 0, outstanding: 315, overdue: true },
  ],
} as SupplierLedger;

describe('PaymentDialog', () => {
  beforeEach(() => {
    signedIn(['SUPPLIER_PAYMENT_MANAGE']);
    vi.mocked(supplierPaymentApi.ledger).mockResolvedValue(ledger);
    vi.mocked(supplierPaymentApi.create).mockReset();
  });

  it('allocates oldest due first and sends the allocations', async () => {
    vi.mocked(supplierPaymentApi.create).mockResolvedValue({ paymentNo: 'PAY/26-27/00001', amount: 500 } as SupplierPayment);
    renderWithProviders(<PaymentDialog supplier={{ id: 'sup1', name: 'Gujarat Distributors' }} onClose={() => undefined} />);
    expect(await screen.findByText('PUR/26-27/00001')).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText(/Amount/), '500');
    await userEvent.type(screen.getByLabelText(/Reference/), 'UTR99');
    await userEvent.click(screen.getByRole('button', { name: 'Allocate oldest first' }));
    expect(screen.getByLabelText('Pay PUR/26-27/00001')).toHaveValue('315');
    expect(screen.getByLabelText('Pay PUR/26-27/00002')).toHaveValue('185');
    await userEvent.click(screen.getByRole('button', { name: 'Record payment' }));
    await waitFor(() => expect(supplierPaymentApi.create).toHaveBeenCalledWith(expect.objectContaining({
      supplierId: 'sup1', amount: 500, mode: 'BANK_TRANSFER', reference: 'UTR99',
      allocations: expect.arrayContaining([{ invoiceId: 'i1', amount: 315 }, { invoiceId: 'i2', amount: 185 }]),
    })));
  });

  it('refuses allocations above the payment or the outstanding amount', async () => {
    renderWithProviders(<PaymentDialog supplier={{ id: 'sup1', name: 'Gujarat Distributors' }} onClose={() => undefined} />);
    await screen.findByText('PUR/26-27/00001');
    await userEvent.type(screen.getByLabelText(/Amount/), '100');
    await userEvent.type(screen.getByLabelText(/Reference/), 'UTR1');
    await userEvent.type(screen.getByLabelText('Pay PUR/26-27/00001'), '400');
    await userEvent.click(screen.getByRole('button', { name: 'Record payment' }));
    expect(await screen.findByText('Allocations add up to 400.00')).toBeInTheDocument();
    expect(screen.getByText('Max 315')).toBeInTheDocument();
    expect(supplierPaymentApi.create).not.toHaveBeenCalled();
  });
});
