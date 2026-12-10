import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { signedIn } from '@/test/signedIn';
import { posApi, salesInvoiceApi } from '@/api/sales';
import { PosPage } from './PosPage';
import { COMPOSITION_DECLARATION, InvoicePrint } from './SalesInvoicePages';
import type { PosProduct, SalesInvoice } from '@/types/sales';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return { ...actual, authApi: { ...actual.authApi, me: vi.fn() }, meApi: { ...actual.meApi, context: vi.fn(), permissions: vi.fn() } };
});
vi.mock('@/api/sales', async (orig) => {
  const actual = await orig<typeof import('@/api/sales')>();
  return {
    ...actual,
    posApi: { ...actual.posApi, settings: vi.fn(), products: vi.fn(), allocate: vi.fn(), batches: vi.fn(), account: vi.fn() },
    salesInvoiceApi: { ...actual.salesInvoiceApi, create: vi.fn() },
  };
});

const dolo: PosProduct = {
  id: 'p1', code: 'PRD1', name: 'Dolo 650', strength: null, genericName: null, manufacturerName: null, packUnitCode: 'STRIP',
  unitsPerPack: 15, mrp: 50, price: 45, gstRate: 5, schedule: 'NONE', prescriptionRequired: false, stock: 10,
  nearestExpiry: '2027-06-30', barcode: '8901234567890', sellable: true,
};

const invoice = (net: number) => ({
  id: 'inv1', invoiceNo: 'INV/26-27/000001', netAmount: net, payments: [{ mode: 'CASH', amount: 50, reference: null }, { mode: 'UPI', amount: 40, reference: 'U1' }],
} as unknown as SalesInvoice);

describe('PosPage', () => {
  beforeEach(() => {
    signedIn(['SALES_CREATE', 'SALES_VIEW']);
    localStorage.setItem('finsure.selectedContext', JSON.stringify({ organizationId: 'org1', storeId: 's1' }));
    vi.mocked(posApi.settings).mockResolvedValue({
      pricingMode: 'TAX_INCLUSIVE', roundOffRule: 'NEAREST_1', maxDiscountPercent: 10, paymentMethods: ['CASH', 'UPI', 'CARD', 'CREDIT'],
      creditSalesEnabled: true, batchSelection: 'FEFO', printFormat: 'THERMAL_80MM', canOverrideDiscount: false,
      canChooseBatch: false, canSellOnCredit: true,
    });
    vi.mocked(posApi.products).mockResolvedValue([dolo]);
    vi.mocked(posApi.allocate).mockImplementation(async (_id, qty) => [
      { batchId: 'b1', batchNo: 'B1', expiryDate: '2027-06-30', mrp: 50, price: 45, available: 10, quantity: qty, fefoFirst: true }]);
    vi.mocked(salesInvoiceApi.create).mockReset();
  });

  it('adds a scanned product twice, splits the payment and posts the bill', async () => {
    vi.mocked(salesInvoiceApi.create).mockResolvedValue(invoice(90));
    renderWithProviders(<PosPage />);
    const search = await screen.findByLabelText('Search medicine');
    await userEvent.type(search, '8901234567890{Enter}');
    await waitFor(() => expect(screen.getByLabelText('Bill total')).toHaveTextContent('45.00'));
    await userEvent.type(search, '8901234567890{Enter}');
    await waitFor(() => expect(screen.getByLabelText('Bill total')).toHaveTextContent('90.00'));
    expect(posApi.allocate).toHaveBeenLastCalledWith('p1', 2);

    const cash = screen.getByLabelText('Payment amount 1');
    expect(cash).toHaveValue('90');
    await userEvent.clear(cash);
    await userEvent.type(cash, '50');
    await userEvent.click(screen.getByRole('button', { name: 'Split payment' }));
    expect(screen.getByLabelText('Payment amount 2')).toHaveValue('40');
    await userEvent.click(screen.getByRole('button', { name: /Save bill/ }));
    expect(await screen.findByText(/transaction reference/)).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Payment reference 2'), 'U1');
    await userEvent.keyboard('{F10}');

    await waitFor(() => expect(salesInvoiceApi.create).toHaveBeenCalledWith(expect.objectContaining({
      lines: [{ productId: 'p1', batchId: 'b1', quantity: 2, discountPercent: undefined }],
      payments: [{ mode: 'CASH', amount: 50, reference: undefined }, { mode: 'UPI', amount: 40, reference: 'U1' }],
    })));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText('Bill INV/26-27/000001 saved')).toBeInTheDocument();
    await userEvent.keyboard('n');
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByText(/Scan a barcode or search/)).toBeInTheDocument();
  });

  it('asks for the store first at organization level', async () => {
    localStorage.setItem('finsure.selectedContext', JSON.stringify({ organizationId: 'org1', storeId: null }));
    renderWithProviders(<PosPage />);
    expect(await screen.findByText(/Select a store in the context selector to bill customers/)).toBeInTheDocument();
  });
});

describe('InvoicePrint', () => {
  const full = {
    id: 'i', invoiceNo: 'INV/26-27/000009', invoiceDate: '2026-12-03', createdAt: '2026-12-03T10:00:00Z', storeId: 's1',
    seller: { storeName: 'Navrangpura', storeCode: 'ST1', address: 'CG Road, Ahmedabad', phone: null, drugLicenseNo: 'GJ-DL-1', legalName: 'Shree Pharma LLP', gstin: '24ABCDE1234F1Z5', stateCode: '24' },
    customerId: null, customerCode: null, customerName: null, customerMobile: null, customerGstin: null, placeOfSupply: '24',
    taxMode: 'INTRA', gstScheme: 'REGULAR', pricingMode: 'TAX_INCLUSIVE', prescriptionConfirmed: false, grossAmount: 90, discountAmount: 0,
    taxableAmount: 85.71, cgstAmount: 2.15, sgstAmount: 2.14, igstAmount: 0, cessAmount: 0, roundOff: 0, netAmount: 90,
    paidAmount: 90, creditAmount: 0, receivedAmount: 0, creditedAmount: 0, returnedAmount: 0, outstanding: 0, remarks: null,
    createdByName: 'Asha', printFormat: 'A4', returnAllowed: false,
    lines: [{ id: 'l1', lineNo: 1, productId: 'p1', productCode: 'P', productName: 'Dolo 650', strength: null, packUnitCode: 'STRIP',
      batchId: 'b', batchNo: 'B1', expiryDate: '2027-06-30', quantity: 2, mrp: 50, unitPrice: 45, discountPercent: 0, grossAmount: 90,
      discountAmount: 0, taxableAmount: 85.71, hsnCode: '30049099', gstRate: 5, cgstAmount: 2.15, sgstAmount: 2.14, igstAmount: 0,
      cessAmount: 0, lineTotal: 90, schedule: 'NONE', manualBatch: false, returnedQuantity: 0, returnableQuantity: 2 }],
    payments: [{ mode: 'CASH', amount: 90, reference: null }],
    taxSummary: [{ hsnCode: '30049099', gstRate: 5, taxable: 85.71, cgst: 2.15, sgst: 2.14, igst: 0, cess: 0 }], version: 0,
  } as SalesInvoice;

  it('prints A4 with HSN columns and thermal without', () => {
    const { rerender } = renderWithProviders(<InvoicePrint invoice={full} format="A4" />);
    expect(screen.getByText('Shree Pharma LLP')).toBeInTheDocument();
    expect(screen.getByText('GSTIN 24ABCDE1234F1Z5')).toBeInTheDocument();
    expect(screen.getByText('30049099 / 5%')).toBeInTheDocument();
    expect(screen.getByText('₹90.00')).toBeInTheDocument();
    rerender(<InvoicePrint invoice={full} format="THERMAL_58MM" />);
    expect(screen.getByTestId('invoice-print')).toHaveAttribute('data-format', 'THERMAL_58MM');
    expect(screen.queryByText('30049099 / 5%')).not.toBeInTheDocument();
    expect(screen.getByText('5%')).toBeInTheDocument();
  });

  it('titles the bill by the GST scheme and drops the tax table without GST', () => {
    const noTax = {
      ...full, taxableAmount: 90, cgstAmount: 0, sgstAmount: 0,
      lines: full.lines.map((l) => ({ ...l, gstRate: 0, taxableAmount: 90, cgstAmount: 0, sgstAmount: 0 })),
      taxSummary: [{ hsnCode: '30049099', gstRate: 0, taxable: 90, cgst: 0, sgst: 0, igst: 0, cess: 0 }],
    };
    const { rerender } = renderWithProviders(<InvoicePrint invoice={full} format="A4" />);
    expect(screen.getByText('TAX INVOICE')).toBeInTheDocument();
    expect(screen.getByText('Prices include GST. Billed by Asha. Thank you, get well soon.')).toBeInTheDocument();

    rerender(<InvoicePrint invoice={{ ...noTax, gstScheme: 'COMPOSITION' }} format="A4" />);
    expect(screen.getByText('BILL OF SUPPLY')).toBeInTheDocument();
    expect(screen.getByText(COMPOSITION_DECLARATION)).toBeInTheDocument();
    expect(screen.getByText('GSTIN 24ABCDE1234F1Z5')).toBeInTheDocument();
    expect(screen.queryByText('30049099 / 0%')).not.toBeInTheDocument();
    expect(screen.queryByText('CGST')).not.toBeInTheDocument();
    expect(screen.queryByText(/Prices include GST/)).not.toBeInTheDocument();

    rerender(<InvoicePrint invoice={{ ...noTax, gstScheme: 'UNREGISTERED', seller: { ...full.seller, gstin: null } }} format="A4" />);
    expect(screen.getByText('CASH MEMO')).toBeInTheDocument();
    expect(screen.queryByText(/GSTIN/)).not.toBeInTheDocument();
    expect(screen.queryByText(COMPOSITION_DECLARATION)).not.toBeInTheDocument();
    expect(screen.getByText('₹90.00')).toBeInTheDocument();
  });
});
