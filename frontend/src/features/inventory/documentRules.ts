import type {
  InventoryDocInput, InventoryDocLineInput, InventoryDocStatus, InventoryDocType, StockReason,
} from '@/types/inventory';

/** One editable line of the document form. Numbers are kept as typed text until saved. */
export interface DraftLine {
  key: string;
  productId: string;
  productLabel: string;
  allowLooseSale: boolean;
  batchId: string;
  batchLabel: string;
  available: number | null;
  batchNo: string;
  mfgDate: string;
  expiryDate: string;
  mrp: string;
  costPrice: string;
  sellingPrice: string;
  quantity: string;
  reasonCode: StockReason | '';
  remarks: string;
}

export const DOC_TYPES: { value: InventoryDocType; label: string; description: string }[] = [
  { value: 'OPENING', label: 'Opening stock', description: 'Bring existing stock into the system with new batches' },
  { value: 'ADJUSTMENT', label: 'Stock adjustment', description: 'Correct a batch quantity up or down' },
  { value: 'WRITE_OFF', label: 'Write-off', description: 'Remove damaged or expired stock' },
  { value: 'COUNT', label: 'Stock count', description: 'Count the shelves and post the differences' },
  { value: 'TRANSFER', label: 'Store transfer', description: 'Send stock to another store of the organization' },
];

export const DOC_TYPE_LABEL: Record<InventoryDocType, string> =
  Object.fromEntries(DOC_TYPES.map((t) => [t.value, t.label])) as Record<InventoryDocType, string>;

export const DOC_TYPE_PERMISSION: Record<InventoryDocType, string> = {
  OPENING: 'INVENTORY_OPENING',
  ADJUSTMENT: 'INVENTORY_ADJUST',
  WRITE_OFF: 'INVENTORY_ADJUST',
  COUNT: 'INVENTORY_ADJUST',
  TRANSFER: 'INVENTORY_TRANSFER',
};

export const STATUS_LABEL: Record<InventoryDocStatus, string> = {
  DRAFT: 'Draft',
  PENDING_APPROVAL: 'Pending approval',
  POSTED: 'Posted',
  REJECTED: 'Rejected',
  CANCELLED: 'Cancelled',
};

export const STATUS_COLOR: Record<InventoryDocStatus, 'default' | 'warning' | 'success' | 'error'> = {
  DRAFT: 'default',
  PENDING_APPROVAL: 'warning',
  POSTED: 'success',
  REJECTED: 'error',
  CANCELLED: 'default',
};

export const REASONS: { value: StockReason; label: string; types: InventoryDocType[] }[] = [
  { value: 'DAMAGED', label: 'Damaged', types: ['ADJUSTMENT', 'WRITE_OFF'] },
  { value: 'EXPIRED', label: 'Expired', types: ['ADJUSTMENT', 'WRITE_OFF'] },
  { value: 'LOST', label: 'Lost / missing', types: ['ADJUSTMENT', 'WRITE_OFF'] },
  { value: 'FOUND', label: 'Found', types: ['ADJUSTMENT'] },
  { value: 'CORRECTION', label: 'Correction', types: ['ADJUSTMENT'] },
  { value: 'OTHER', label: 'Other', types: ['ADJUSTMENT', 'WRITE_OFF'] },
];

export const MOVEMENT_LABEL: Record<string, string> = {
  OPENING: 'Opening stock',
  ADJUSTMENT_IN: 'Adjustment in',
  ADJUSTMENT_OUT: 'Adjustment out',
  DAMAGE_WRITE_OFF: 'Damage write-off',
  EXPIRY_WRITE_OFF: 'Expiry write-off',
  COUNT_GAIN: 'Count gain',
  COUNT_LOSS: 'Count loss',
  TRANSFER_OUT: 'Transfer out',
  TRANSFER_IN: 'Transfer in',
  PURCHASE: 'Purchase',
  PURCHASE_RETURN: 'Purchase return',
  SALE: 'Sale',
  SALE_RETURN: 'Sale return',
};

let keySeq = 0;
export function emptyLine(): DraftLine {
  keySeq += 1;
  return {
    key: `line-${keySeq}`, productId: '', productLabel: '', allowLooseSale: true, batchId: '', batchLabel: '',
    available: null, batchNo: '', mfgDate: '', expiryDate: '', mrp: '', costPrice: '', sellingPrice: '',
    quantity: '', reasonCode: '', remarks: '',
  };
}

const NUMBER = /^-?\d+(\.\d{1,3})?$/;
const MONEY = /^\d+(\.\d{1,2})?$/;
const BATCH = /^[A-Za-z0-9/._-]{1,30}$/;

/** Field errors keyed like the server's ("lines.0.quantity", "targetStoreId"). Mirrors the server rules. */
export function validateDocument(type: InventoryDocType, lines: DraftLine[], today: string,
  targetStoreId?: string): Record<string, string> {
  const errors: Record<string, string> = {};
  if (type === 'TRANSFER' && !targetStoreId) errors.targetStoreId = 'Choose the store to transfer to';
  if (type === 'COUNT') return errors;
  if (lines.length === 0) errors.lines = 'Add at least one line';
  const outByBatch = new Map<string, number>();
  lines.forEach((l, i) => {
    const f = (name: string) => `lines.${i}.${name}`;
    if (!l.productId) { errors[f('productId')] = 'Choose a product'; return; }
    const qtyText = l.quantity.trim();
    if (!NUMBER.test(qtyText) || Number(qtyText) === 0) {
      errors[f('quantity')] = 'Enter a quantity';
    } else {
      const qty = Number(qtyText);
      if (type !== 'ADJUSTMENT' && qty < 0) errors[f('quantity')] = 'The quantity must be positive';
      else if (!l.allowLooseSale && !Number.isInteger(qty)) errors[f('quantity')] = 'This product is stocked in whole packs';
      else if (type !== 'OPENING' && l.batchId && l.available != null) {
        const out = type === 'ADJUSTMENT' ? Math.max(-qty, 0) : qty;
        const total = (outByBatch.get(l.batchId) ?? 0) + out;
        outByBatch.set(l.batchId, total);
        if (total > l.available) errors[f('quantity')] = `Only ${l.available} in stock`;
      }
    }
    if ((type === 'ADJUSTMENT' || type === 'WRITE_OFF') && !l.reasonCode) errors[f('reasonCode')] = 'Choose a reason';
    if (type === 'OPENING') {
      if (!BATCH.test(l.batchNo.trim())) errors[f('batchNo')] = 'Enter the batch number';
      if (!l.expiryDate) errors[f('expiryDate')] = 'Enter the expiry date';
      else if (l.expiryDate < today) errors[f('expiryDate')] = 'This batch has already expired';
      if (l.mfgDate && (l.mfgDate > today || (l.expiryDate && l.mfgDate > l.expiryDate))) {
        errors[f('mfgDate')] = 'Must be before today and the expiry date';
      }
      const mrp = MONEY.test(l.mrp.trim()) ? Number(l.mrp) : null;
      const cost = MONEY.test(l.costPrice.trim()) ? Number(l.costPrice) : null;
      const selling = MONEY.test(l.sellingPrice.trim()) ? Number(l.sellingPrice) : null;
      if (mrp == null || mrp <= 0) errors[f('mrp')] = 'Enter the MRP';
      if (cost == null) errors[f('costPrice')] = 'Enter the cost per pack';
      else if (mrp != null && cost > mrp) errors[f('costPrice')] = "The cost can't exceed the MRP";
      if (selling == null) errors[f('sellingPrice')] = 'Enter the selling price';
      else if (mrp != null && selling > mrp) errors[f('sellingPrice')] = "The selling price can't exceed the MRP";
    } else if (!l.batchId) {
      errors[f('batchId')] = 'Choose a batch';
    }
  });
  return errors;
}

/** The request body of a document from the form state. */
export function toInput(type: InventoryDocType, lines: DraftLine[], header: {
  reason?: string; remarks?: string; targetStoreId?: string; countCategoryId?: string; version?: number;
}): InventoryDocInput {
  const text = (v: string) => (v.trim() ? v.trim() : undefined);
  const num = (v: string) => (v.trim() ? Number(v) : undefined);
  const out: InventoryDocLineInput[] = type === 'COUNT' ? [] : lines.map((l) => (type === 'OPENING'
    ? {
      productId: l.productId, batchNo: text(l.batchNo), mfgDate: text(l.mfgDate), expiryDate: text(l.expiryDate),
      mrp: num(l.mrp), costPrice: num(l.costPrice), sellingPrice: num(l.sellingPrice), quantity: num(l.quantity),
      remarks: text(l.remarks),
    }
    : {
      productId: l.productId, batchId: l.batchId || undefined, quantity: num(l.quantity),
      reasonCode: l.reasonCode || undefined, remarks: text(l.remarks),
    }));
  return {
    docType: type,
    reason: header.reason?.trim() || undefined,
    remarks: header.remarks?.trim() || undefined,
    targetStoreId: type === 'TRANSFER' ? header.targetStoreId || undefined : undefined,
    countCategoryId: type === 'COUNT' ? header.countCategoryId || undefined : undefined,
    lines: out,
    version: header.version,
  };
}

/** Difference a count will post (counted minus the current quantity), or null when not counted. */
export function countVariance(counted: string, current: number | null): number | null {
  if (!counted.trim() || !NUMBER.test(counted.trim())) return null;
  return Math.round((Number(counted) - (current ?? 0)) * 1000) / 1000;
}

/** Normalizes Bean Validation paths ("lines[0].quantity") to the form's keys ("lines.0.quantity"). */
export function fieldKey(serverField: string): string {
  return serverField.replace(/\[(\d+)\]/g, '.$1');
}

export function formatQty(value: number | null | undefined): string {
  if (value == null) return '-';
  return Number(value).toLocaleString('en-IN', { maximumFractionDigits: 3 });
}
