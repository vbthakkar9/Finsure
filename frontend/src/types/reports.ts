export type ReportArea = 'SALES' | 'PURCHASE' | 'STOCK' | 'EXPIRY';
export type ColumnType = 'TEXT' | 'DATE' | 'DATETIME' | 'QTY' | 'MONEY' | 'PERCENT' | 'NUMBER';
export type ParameterType = 'DATE_RANGE' | 'STORE' | 'SELECT' | 'PRODUCT' | 'SUPPLIER' | 'CUSTOMER' | 'NUMBER';
export type ExportFormat = 'XLSX' | 'PDF' | 'CSV';

export interface ReportParameter {
  key: string; label: string; type: ParameterType; required: boolean;
  options: { value: string; label: string }[]; defaultValue: string | null;
}

export interface ReportInfo {
  code: string; title: string; description: string; area: ReportArea; parameters: ReportParameter[]; canExport: boolean;
}

export interface ReportColumn { key: string; label: string; type: ColumnType; total: boolean }

export interface ReportPage {
  columns: ReportColumn[]; rows: Record<string, unknown>[]; totals: Record<string, number>;
  totalRows: number; page: number; size: number;
}

export interface ExportJob {
  id: string; reportCode: string; title: string; format: ExportFormat;
  status: 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED' | 'EXPIRED';
  rowCount: number | null; sizeBytes: number | null; fileName: string | null; errorMessage: string | null;
  createdAt: string; completedAt: string | null; expiresAt: string | null;
}

export interface TrendPoint { date: string; net: number }
export interface Amount { label: string; amount: number; count: number }

export interface BusinessDashboard {
  today: string; consolidated: boolean; storeCount: number;
  sales: {
    todayNet: number; todayBills: number; todayReturns: number; monthNet: number; monthBills: number;
    monthAverageBill: number; monthReturns: number; monthMargin: number | null; monthMarginPercent: number | null;
    last30: number; previous30: number; trend: TrendPoint[]; paymentModes: Amount[]; topProducts: Amount[];
  } | null;
  stock: {
    value: number | null; nearExpiryBatches: number; nearExpiryMrpValue: number; expiredBatches: number;
    expiredMrpValue: number; lowStock: number; deadStock: number; alertDays: number; deadStockDays: number;
  } | null;
  receivables: Dues | null;
  payables: Dues | null;
  pending: { stockApprovals: number; purchaseApprovals: number; myDrafts: number; reorder: number };
  stores: { storeId: string; storeName: string; todayNet: number | null; monthNet: number | null; stockValue: number | null }[];
}

export interface Dues { outstanding: number; overdue: number; dueThisWeek: number; parties: number }
