import { api } from './client';
import type { PageResult } from '@/types/api';
import type {
  ExpiryReport, InventoryDoc, InventoryDocInput, InventoryDocListItem, ReorderItem, StockBatch, StockItem,
  StockMovement, ValuationReport,
} from '@/types/inventory';

export interface StockQuery { q?: string; categoryId?: string; filter?: string; storeId?: string; page?: number; size?: number }
export interface LedgerQuery {
  productId?: string; batchId?: string; storeId?: string; type?: string; from?: string; to?: string;
  referenceId?: string; page?: number; size?: number;
}
export interface InventoryDocQuery { type?: string; status?: string; q?: string; storeId?: string; page?: number; size?: number }
export interface ReportQuery { q?: string; storeId?: string; page?: number; size?: number }

export const stockApi = {
  list: (query: StockQuery) => api.get<PageResult<StockItem>>('/stock', { params: query }),
  batches: (productId: string, params: { storeId?: string; includeEmpty?: boolean } = {}) =>
    api.get<StockBatch[]>(`/stock/products/${productId}/batches`, { params }),
  ledger: (query: LedgerQuery) => api.get<PageResult<StockMovement>>('/stock/ledger', { params: query }),
  expiry: (query: { bucket?: string; supplierId?: string; storeId?: string; page?: number; size?: number }) =>
    api.get<ExpiryReport>('/stock/expiry', { params: query }),
  reorder: (query: ReportQuery) => api.get<PageResult<ReorderItem>>('/stock/reorder', { params: query }),
  valuation: (query: ReportQuery) => api.get<ValuationReport>('/stock/valuation', { params: query }),
};

export const inventoryDocApi = {
  list: (query: InventoryDocQuery) => api.get<PageResult<InventoryDocListItem>>('/inventory-documents', { params: query }),
  get: (id: string) => api.get<InventoryDoc>(`/inventory-documents/${id}`),
  create: (input: InventoryDocInput) => api.post<InventoryDoc>('/inventory-documents', input),
  update: (id: string, input: InventoryDocInput) => api.put<InventoryDoc>(`/inventory-documents/${id}`, input),
  saveCounts: (id: string, version: number, lines: { lineId: string; countedQuantity: number | null }[]) =>
    api.put<InventoryDoc>(`/inventory-documents/${id}/counts`, { version, lines }),
  submit: (id: string, version: number) => api.post<InventoryDoc>(`/inventory-documents/${id}/submit`, { version }),
  approve: (id: string, version: number) => api.post<InventoryDoc>(`/inventory-documents/${id}/approve`, { version }),
  reject: (id: string, version: number, reason: string) =>
    api.post<InventoryDoc>(`/inventory-documents/${id}/reject`, { version, reason }),
  cancel: (id: string, version: number) => api.post<InventoryDoc>(`/inventory-documents/${id}/cancel`, { version }),
};
