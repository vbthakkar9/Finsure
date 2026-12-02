import { api } from './client';
import type { PageResult } from '@/types/api';
import type {
  InvoiceInput, InvoiceListItem, OrderInput, OrderListItem, PaymentInput, PurchaseInvoice, PurchaseOrder,
  PurchaseReturn, ReturnListItem, SupplierLedger, SupplierPayment,
} from '@/types/purchase';

interface ListQuery { q?: string; status?: string; supplierId?: string; storeId?: string; page?: number; size?: number }

export const purchaseOrderApi = {
  list: (query: ListQuery & { open?: boolean }) => api.get<PageResult<OrderListItem>>('/purchase-orders', { params: query }),
  get: (id: string) => api.get<PurchaseOrder>(`/purchase-orders/${id}`),
  create: (input: OrderInput) => api.post<PurchaseOrder>('/purchase-orders', input),
  update: (id: string, input: OrderInput) => api.put<PurchaseOrder>(`/purchase-orders/${id}`, input),
  action: (id: string, action: 'place' | 'close' | 'cancel', version: number) =>
    api.post<PurchaseOrder>(`/purchase-orders/${id}/${action}`, { version }),
};

export const purchaseInvoiceApi = {
  list: (query: ListQuery & { outstanding?: boolean }) =>
    api.get<PageResult<InvoiceListItem>>('/purchase-invoices', { params: query }),
  get: (id: string) => api.get<PurchaseInvoice>(`/purchase-invoices/${id}`),
  create: (input: InvoiceInput) => api.post<PurchaseInvoice>('/purchase-invoices', input),
  update: (id: string, input: InvoiceInput) => api.put<PurchaseInvoice>(`/purchase-invoices/${id}`, input),
  action: (id: string, action: 'submit' | 'approve' | 'cancel', version: number) =>
    api.post<PurchaseInvoice>(`/purchase-invoices/${id}/${action}`, { version }),
  reject: (id: string, version: number, reason: string) =>
    api.post<PurchaseInvoice>(`/purchase-invoices/${id}/reject`, { version, reason }),
};

export const purchaseReturnApi = {
  list: (query: ListQuery & { invoiceId?: string }) => api.get<PageResult<ReturnListItem>>('/purchase-returns', { params: query }),
  get: (id: string) => api.get<PurchaseReturn>(`/purchase-returns/${id}`),
  create: (input: { invoiceId: string; reason?: string; lines: { invoiceLineId: string; quantity: number }[] }) =>
    api.post<PurchaseReturn>('/purchase-returns', input),
  action: (id: string, action: 'post' | 'cancel', version: number) =>
    api.post<PurchaseReturn>(`/purchase-returns/${id}/${action}`, { version }),
};

export const supplierPaymentApi = {
  list: (query: ListQuery) => api.get<PageResult<SupplierPayment>>('/supplier-payments', { params: query }),
  get: (id: string) => api.get<SupplierPayment>(`/supplier-payments/${id}`),
  create: (input: PaymentInput) => api.post<SupplierPayment>('/supplier-payments', input),
  cancel: (id: string, version: number, reason: string) =>
    api.post<SupplierPayment>(`/supplier-payments/${id}/cancel`, { version, reason }),
  ledger: (supplierId: string, params: { from?: string; to?: string } = {}) =>
    api.get<SupplierLedger>(`/suppliers/${supplierId}/ledger`, { params }),
};
