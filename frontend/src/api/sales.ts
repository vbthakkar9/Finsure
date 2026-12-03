import { api } from './client';
import type { PageResult } from '@/types/api';
import type {
  CounterSettings, CustomerAccount, CustomerLedger, CustomerReceipt, PosProduct, ReceiptMode, RefundMode, SaleBatch, SaleInput,
  SalesInvoice, SalesInvoiceListItem, SalesReturn,
} from '@/types/sales';

export const posApi = {
  settings: () => api.get<CounterSettings>('/sales/settings'),
  products: (q: string, size = 15) => api.get<PosProduct[]>('/sales/products', { params: { q: q || undefined, size } }),
  allocate: (productId: string, quantity: number) =>
    api.get<SaleBatch[]>('/sales/allocate', { params: { productId, quantity } }),
  batches: (productId: string) => api.get<SaleBatch[]>(`/sales/products/${productId}/batches`),
  account: (customerId: string) => api.get<CustomerAccount>(`/sales/customers/${customerId}/account`),
};

export interface SalesListQuery {
  q?: string; from?: string; to?: string; customerId?: string; mode?: string; credit?: boolean; storeId?: string;
  page?: number; size?: number;
}

export const salesInvoiceApi = {
  create: (input: SaleInput) => api.post<SalesInvoice>('/sales-invoices', input),
  list: (query: SalesListQuery) => api.get<PageResult<SalesInvoiceListItem>>('/sales-invoices', { params: query }),
  get: (id: string) => api.get<SalesInvoice>(`/sales-invoices/${id}`),
};

export const salesReturnApi = {
  create: (input: { invoiceId: string; refundMode: RefundMode; refundReference?: string; reason?: string;
    lines: { invoiceLineId: string; quantity: number }[] }) => api.post<SalesReturn>('/sales-returns', input),
  list: (query: { q?: string; invoiceId?: string; page?: number; size?: number }) =>
    api.get<PageResult<SalesReturn>>('/sales-returns', { params: query }),
  get: (id: string) => api.get<SalesReturn>(`/sales-returns/${id}`),
};

export const customerReceiptApi = {
  create: (input: { customerId: string; receiptDate?: string; mode: ReceiptMode; reference?: string; amount: number;
    remarks?: string; allocations: { invoiceId: string; amount: number }[] }) =>
    api.post<CustomerReceipt>('/customer-receipts', input),
  list: (query: { q?: string; status?: string; customerId?: string; page?: number; size?: number }) =>
    api.get<PageResult<CustomerReceipt>>('/customer-receipts', { params: query }),
  cancel: (id: string, version: number, reason: string) =>
    api.post<CustomerReceipt>(`/customer-receipts/${id}/cancel`, { version, reason }),
  ledger: (customerId: string, params: { from?: string; to?: string } = {}) =>
    api.get<CustomerLedger>(`/customers/${customerId}/ledger`, { params }),
};
