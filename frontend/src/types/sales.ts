export type Tender = 'CASH' | 'UPI' | 'CARD' | 'BANK_TRANSFER' | 'CREDIT';
export type RefundMode = 'CASH' | 'UPI' | 'CARD' | 'BANK_TRANSFER' | 'CREDIT_NOTE';
export type ReceiptMode = 'CASH' | 'BANK_TRANSFER' | 'UPI' | 'CHEQUE' | 'CARD';

export interface PosProduct {
  id: string; code: string; name: string; strength: string | null; genericName: string | null;
  manufacturerName: string | null; packUnitCode: string; unitsPerPack: number; mrp: number; price: number;
  gstRate: number; schedule: string; prescriptionRequired: boolean; stock: number; nearestExpiry: string | null;
  barcode: string | null; sellable: boolean;
}

export interface SaleBatch {
  batchId: string; batchNo: string; expiryDate: string; mrp: number; price: number; available: number;
  quantity: number | null; fefoFirst: boolean;
}

export interface CustomerAccount {
  customerId: string; name: string; mobile: string | null; creditLimit: number; balance: number; available: number;
}

export interface SaleInput {
  clientRequestId: string; customerId?: string; customerName?: string; customerMobile?: string;
  prescriptionConfirmed: boolean; remarks?: string;
  lines: { productId: string; batchId: string; quantity: number; discountPercent?: number }[];
  payments: { mode: Tender; amount: number; reference?: string }[];
}

export interface Seller {
  storeName: string; storeCode: string; address: string; phone: string | null; drugLicenseNo: string | null;
  legalName: string | null; gstin: string | null; stateCode: string | null;
}

export interface SalesInvoiceLine {
  id: string; lineNo: number; productId: string; productCode: string; productName: string; strength: string | null;
  packUnitCode: string; batchId: string; batchNo: string; expiryDate: string; quantity: number; mrp: number;
  unitPrice: number; discountPercent: number; grossAmount: number; discountAmount: number; taxableAmount: number;
  hsnCode: string; gstRate: number; cgstAmount: number; sgstAmount: number; igstAmount: number; cessAmount: number;
  lineTotal: number; schedule: string; manualBatch: boolean; returnedQuantity: number; returnableQuantity: number;
}

export interface SalesInvoice {
  id: string; invoiceNo: string; invoiceDate: string; createdAt: string; storeId: string; seller: Seller;
  customerId: string | null; customerCode: string | null; customerName: string | null; customerMobile: string | null;
  customerGstin: string | null; placeOfSupply: string | null; taxMode: 'INTRA' | 'INTER'; pricingMode: string;
  /** The store's GST scheme when the bill was issued: REGULAR, COMPOSITION or UNREGISTERED. */
  gstScheme: 'REGULAR' | 'COMPOSITION' | 'UNREGISTERED';
  prescriptionConfirmed: boolean; grossAmount: number; discountAmount: number; taxableAmount: number;
  cgstAmount: number; sgstAmount: number; igstAmount: number; cessAmount: number; roundOff: number; netAmount: number;
  paidAmount: number; creditAmount: number; receivedAmount: number; creditedAmount: number; returnedAmount: number;
  outstanding: number; remarks: string | null; createdByName: string | null; printFormat: string;
  returnAllowed: boolean; lines: SalesInvoiceLine[];
  payments: { mode: Tender; amount: number; reference: string | null }[];
  taxSummary: { hsnCode: string; gstRate: number; taxable: number; cgst: number; sgst: number; igst: number; cess: number }[];
  version: number;
}

export interface SalesInvoiceListItem {
  id: string; invoiceNo: string; invoiceDate: string; createdAt: string; storeId: string; storeName: string;
  customerId: string | null; customerName: string | null; customerMobile: string | null; netAmount: number;
  creditAmount: number; outstanding: number; returnedAmount: number; paymentModes: string | null; lineCount: number;
  createdByName: string | null;
}

export interface SalesReturn {
  id: string; creditNoteNo: string; returnDate: string; createdAt: string; storeId: string; storeName: string;
  invoiceId: string; invoiceNo: string; customerId: string | null; customerName: string | null; refundMode: RefundMode;
  refundReference: string | null; reason: string | null; taxableAmount: number; cgstAmount: number; sgstAmount: number;
  igstAmount: number; cessAmount: number; roundOff: number; netAmount: number; createdByName: string | null;
  lines: { id: string; lineNo: number; invoiceLineId: string; productId: string; productName: string; strength: string | null;
    batchId: string; batchNo: string; quantity: number; taxableAmount: number; lineTotal: number }[];
}

export interface CustomerReceipt {
  id: string; receiptNo: string; receiptDate: string; mode: ReceiptMode; reference: string | null; amount: number;
  allocatedAmount: number; unallocatedAmount: number; status: 'POSTED' | 'CANCELLED'; storeId: string; storeName: string;
  customerId: string; customerName: string; remarks: string | null; cancelReason: string | null;
  createdByName: string | null; createdAt: string; cancelledAt: string | null;
  allocations: { invoiceId: string; invoiceNo: string; amount: number }[]; canCancel: boolean; version: number;
}

export interface CustomerOutstandingInvoice {
  id: string; invoiceNo: string; invoiceDate: string; dueDate: string; storeName: string; creditAmount: number;
  receivedAmount: number; creditedAmount: number; outstanding: number; overdue: boolean;
}

export interface CustomerLedger {
  customerId: string; customerName: string; customerCode: string; mobile: string; organizationWide: boolean;
  creditLimit: number; openingBalance: number; totalDebit: number; totalCredit: number; closingBalance: number;
  overdueAmount: number;
  entries: { id: string; entryDate: string; entryType: string; referenceType: string; referenceId: string;
    referenceNo: string | null; storeName: string; narration: string | null; debit: number; credit: number; balance: number }[];
  outstandingInvoices: CustomerOutstandingInvoice[];
}

export interface CounterSettings {
  pricingMode: string; roundOffRule: string; maxDiscountPercent: number; paymentMethods: Tender[];
  creditSalesEnabled: boolean; batchSelection: string; printFormat: string; canOverrideDiscount: boolean;
  canChooseBatch: boolean; canSellOnCredit: boolean;
}
