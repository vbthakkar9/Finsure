import type { PageResult } from './api';

export type InventoryDocType = 'OPENING' | 'ADJUSTMENT' | 'WRITE_OFF' | 'COUNT' | 'TRANSFER';
export type InventoryDocStatus = 'DRAFT' | 'PENDING_APPROVAL' | 'POSTED' | 'REJECTED' | 'CANCELLED';
export type StockReason = 'DAMAGED' | 'EXPIRED' | 'LOST' | 'FOUND' | 'CORRECTION' | 'OTHER';
export type ExpiryBucketCode = 'EXPIRED' | 'D30' | 'D60' | 'D90' | 'ALERT';

export interface StockItem {
  storeId: string; storeName: string; productId: string; productCode: string; productName: string;
  strength: string | null; packUnitCode: string; quantity: number; saleableQuantity: number; expiredQuantity: number;
  batchCount: number; nearestExpiry: string | null; minStock: number | null; reorderLevel: number | null;
  lowStock: boolean; avgCost: number | null; value: number | null;
}

export interface StockBatch {
  id: string; storeId: string; storeName: string; productId: string; productCode: string; productName: string;
  batchNo: string; mfgDate: string | null;
  expiryDate: string; mrp: number; costPrice: number | null; sellingPrice: number; supplierId: string | null;
  supplierName: string | null; quantityReceived: number; quantityAvailable: number;
  expiryStatus: 'EXPIRED' | 'NEAR' | 'OK'; daysToExpiry: number; sourceType: string; createdAt: string;
}

export interface StockMovement {
  id: string; seq: number; occurredAt: string; storeId: string; storeName: string; productId: string;
  productCode: string; productName: string; batchId: string; batchNo: string; movementType: string;
  quantity: number; unitCost: number | null; value: number | null; batchBalanceAfter: number;
  productBalanceAfter: number; referenceType: string; referenceId: string; referenceNo: string | null;
  reason: string | null; createdByName: string | null;
}

export interface ExpiryReport {
  alertDays: number;
  today: string;
  buckets: { bucket: ExpiryBucketCode; batches: number; quantity: number; value: number | null }[];
  items: PageResult<StockBatch>;
}

export interface ReorderItem {
  storeId: string; storeName: string; productId: string; productCode: string; productName: string;
  strength: string | null; packUnitCode: string; saleableQuantity: number; minStock: number | null;
  reorderLevel: number | null; reorderQuantity: number | null; suggestedQuantity: number; belowMinimum: boolean;
}

export interface ValuationItem {
  storeId: string; storeName: string; productId: string; productCode: string; productName: string;
  strength: string | null; quantity: number; avgCost: number; fifoValue: number; weightedAverageValue: number;
  expiredQuantity: number; expiredValue: number;
}

export interface ValuationReport {
  method: 'FIFO' | 'WEIGHTED_AVERAGE';
  totals: { quantity: number; fifoValue: number; weightedAverageValue: number; expiredValue: number };
  items: PageResult<ValuationItem>;
}

export interface InventoryDocListItem {
  id: string; docType: InventoryDocType; docNo: string; docDate: string; status: InventoryDocStatus;
  storeId: string; storeName: string; targetStoreId: string | null; targetStoreName: string | null;
  lineCount: number; reason: string | null; createdByName: string | null; createdAt: string; postedAt: string | null;
}

export interface InventoryDocLine {
  id: string; lineNo: number; productId: string; productCode: string; productName: string; strength: string | null;
  packUnitCode: string; allowLooseSale: boolean; batchId: string | null; batchNo: string | null;
  mfgDate: string | null; expiryDate: string | null; mrp: number | null; costPrice: number | null;
  sellingPrice: number | null; supplierId: string | null; supplierName: string | null; quantity: number | null;
  systemQuantity: number | null; countedQuantity: number | null; currentQuantity: number | null;
  reasonCode: StockReason | null; remarks: string | null;
}

export interface InventoryDocActions {
  edit: boolean; submit: boolean; approve: boolean; reject: boolean; cancel: boolean; needsApproval: boolean;
}

export interface InventoryDoc {
  id: string; docType: InventoryDocType; docNo: string; docDate: string; status: InventoryDocStatus;
  storeId: string; storeName: string; targetStoreId: string | null; targetStoreName: string | null;
  reason: string | null; remarks: string | null; countCategoryId: string | null; countCategoryName: string | null;
  createdBy: string; createdByName: string | null; createdAt: string;
  submittedByName: string | null; submittedAt: string | null; approvedByName: string | null; approvedAt: string | null;
  rejectedByName: string | null; rejectedAt: string | null; rejectionReason: string | null;
  postedByName: string | null; postedAt: string | null; cancelledByName: string | null; cancelledAt: string | null;
  lines: InventoryDocLine[];
  actions: InventoryDocActions;
  version: number;
}

export interface InventoryDocLineInput {
  productId: string; batchId?: string; batchNo?: string; mfgDate?: string; expiryDate?: string; mrp?: number;
  costPrice?: number; sellingPrice?: number; supplierId?: string; quantity?: number; reasonCode?: StockReason;
  remarks?: string;
}

export interface InventoryDocInput {
  docType: InventoryDocType; targetStoreId?: string; reason?: string; remarks?: string; countCategoryId?: string;
  lines?: InventoryDocLineInput[]; version?: number;
}
