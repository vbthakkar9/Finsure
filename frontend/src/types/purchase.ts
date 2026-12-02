export type PurchaseInvoiceStatus = 'DRAFT' | 'PENDING_APPROVAL' | 'POSTED' | 'REJECTED' | 'CANCELLED';
export type PurchaseOrderStatus = 'DRAFT' | 'ORDERED' | 'PARTIALLY_RECEIVED' | 'RECEIVED' | 'CLOSED' | 'CANCELLED';
export type PurchaseReturnStatus = 'DRAFT' | 'POSTED' | 'CANCELLED';
export type PaymentMode = 'CASH' | 'BANK_TRANSFER' | 'UPI' | 'CHEQUE' | 'CARD';

export interface PurchaseActions {
  edit: boolean; submit: boolean; approve: boolean; reject: boolean; cancel: boolean; close: boolean; needsApproval: boolean;
}

export interface OrderListItem {
  id: string; poNo: string; poDate: string; expectedDate: string | null; status: PurchaseOrderStatus; storeId: string;
  storeName: string; supplierId: string; supplierName: string; lineCount: number; estimatedTotal: number; createdAt: string;
}

export interface OrderLine {
  id: string; lineNo: number; productId: string; productCode: string; productName: string; strength: string | null;
  packUnitCode: string; quantity: number; freeQuantity: number; rate: number | null; receivedQuantity: number;
  pendingQuantity: number; remarks: string | null; mrp: number; gstRate: number;
}

export interface PurchaseOrder {
  id: string; poNo: string; poDate: string; expectedDate: string | null; status: PurchaseOrderStatus; storeId: string;
  storeName: string; supplierId: string; supplierName: string; remarks: string | null; estimatedTotal: number;
  createdByName: string | null; createdAt: string; orderedAt: string | null; closedAt: string | null;
  lines: OrderLine[]; actions: PurchaseActions; version: number;
}

export interface OrderInput {
  supplierId: string; expectedDate?: string; remarks?: string; version?: number;
  lines: { productId: string; quantity: number; freeQuantity?: number; rate?: number; remarks?: string }[];
}

export interface InvoiceListItem {
  id: string; docNo: string; supplierInvoiceNo: string; supplierInvoiceDate: string; receivedDate: string;
  dueDate: string | null; status: PurchaseInvoiceStatus; storeId: string; storeName: string; supplierId: string;
  supplierName: string; netAmount: number; paidAmount: number; returnedAmount: number; outstanding: number;
  lineCount: number; createdAt: string;
}

export interface InvoiceLine {
  id: string; lineNo: number; productId: string; productCode: string; productName: string; strength: string | null;
  packUnitCode: string; allowLooseSale: boolean; poLineId: string | null; batchNo: string; mfgDate: string | null;
  expiryDate: string; mrp: number; sellingPrice: number; quantity: number; freeQuantity: number; rate: number;
  discountPercent: number; grossAmount: number; discountAmount: number; taxableAmount: number; hsnCode: string;
  gstRate: number; cgstAmount: number; sgstAmount: number; igstAmount: number; cessAmount: number; lineTotal: number;
  costPrice: number; batchId: string | null; returnedQuantity: number; returnableQuantity: number;
  batchAvailable: number | null;
}

export interface PurchaseInvoice {
  id: string; docNo: string; supplierInvoiceNo: string; supplierInvoiceDate: string; receivedDate: string;
  dueDate: string | null; taxMode: 'INTRA' | 'INTER'; status: PurchaseInvoiceStatus; storeId: string; storeName: string;
  supplierId: string; supplierName: string; supplierGstin: string | null; purchaseOrderId: string | null;
  poNo: string | null; grossAmount: number; discountAmount: number; taxableAmount: number; cgstAmount: number;
  sgstAmount: number; igstAmount: number; cessAmount: number; roundOff: number; netAmount: number;
  supplierTotal: number | null; paidAmount: number; returnedAmount: number; outstanding: number; remarks: string | null;
  createdByName: string | null; createdAt: string; submittedByName: string | null; submittedAt: string | null;
  approvedByName: string | null; approvedAt: string | null; rejectedByName: string | null; rejectedAt: string | null;
  rejectionReason: string | null; postedByName: string | null; postedAt: string | null; cancelledByName: string | null;
  cancelledAt: string | null; returnAllowed: boolean; lines: InvoiceLine[]; actions: PurchaseActions; version: number;
}

export interface InvoiceLineInput {
  productId: string; poLineId?: string; batchNo: string; mfgDate?: string; expiryDate: string; mrp: number;
  sellingPrice?: number; quantity: number; freeQuantity?: number; rate: number; discountPercent?: number;
}

export interface InvoiceInput {
  supplierId: string; purchaseOrderId?: string; supplierInvoiceNo: string; supplierInvoiceDate: string;
  supplierTotal?: number; remarks?: string; lines: InvoiceLineInput[]; version?: number;
}

export interface ReturnListItem {
  id: string; docNo: string; returnDate: string; status: PurchaseReturnStatus; storeId: string; storeName: string;
  supplierId: string; supplierName: string; invoiceId: string; invoiceDocNo: string; supplierInvoiceNo: string;
  netAmount: number; createdAt: string;
}

export interface ReturnLine {
  id: string; lineNo: number; invoiceLineId: string; productId: string; productName: string; strength: string | null;
  batchId: string; batchNo: string; expiryDate: string; quantity: number; rate: number; taxableAmount: number;
  cgstAmount: number; sgstAmount: number; igstAmount: number; cessAmount: number; lineTotal: number;
}

export interface PurchaseReturn {
  id: string; docNo: string; returnDate: string; status: PurchaseReturnStatus; storeId: string; storeName: string;
  supplierId: string; supplierName: string; invoiceId: string; invoiceDocNo: string; supplierInvoiceNo: string;
  reason: string | null; taxableAmount: number; cgstAmount: number; sgstAmount: number; igstAmount: number;
  cessAmount: number; roundOff: number; netAmount: number; createdByName: string | null; createdAt: string;
  postedByName: string | null; postedAt: string | null; cancelledAt: string | null; lines: ReturnLine[];
  actions: PurchaseActions; version: number;
}

export interface SupplierPayment {
  id: string; paymentNo: string; paymentDate: string; mode: PaymentMode; reference: string | null; amount: number;
  allocatedAmount: number; unallocatedAmount: number; status: 'POSTED' | 'CANCELLED'; storeId: string; storeName: string;
  supplierId: string; supplierName: string; remarks: string | null; cancelReason: string | null;
  createdByName: string | null; createdAt: string; cancelledAt: string | null;
  allocations: { invoiceId: string; docNo: string; supplierInvoiceNo: string; amount: number }[];
  canCancel: boolean; version: number;
}

export interface PaymentInput {
  supplierId: string; paymentDate?: string; mode: PaymentMode; reference?: string; amount: number; remarks?: string;
  allocations: { invoiceId: string; amount: number }[];
}

export interface OutstandingInvoice {
  id: string; docNo: string; supplierInvoiceNo: string; supplierInvoiceDate: string; dueDate: string | null;
  storeName: string; netAmount: number; paidAmount: number; returnedAmount: number; outstanding: number; overdue: boolean;
}

export interface SupplierLedger {
  supplierId: string; supplierName: string; supplierCode: string; organizationWide: boolean; openingBalance: number;
  totalCredit: number; totalDebit: number; closingBalance: number; overdueAmount: number;
  entries: {
    id: string; entryDate: string; entryType: string; referenceType: string; referenceId: string;
    referenceNo: string | null; storeName: string; narration: string | null; debit: number; credit: number; balance: number;
  }[];
  outstandingInvoices: OutstandingInvoice[];
}
