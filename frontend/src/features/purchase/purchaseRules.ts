import type { InvoiceInput, OutstandingInvoice, PaymentMode, PurchaseInvoice } from '@/types/purchase';

/** One editable line of the invoice form. Numbers stay as typed text until saved. */
export interface InvoiceDraftLine {
  key: string;
  productId: string;
  productLabel: string;
  gstRate: number;
  poLineId: string;
  batchNo: string;
  mfgDate: string;
  expiryDate: string;
  mrp: string;
  sellingPrice: string;
  quantity: string;
  freeQuantity: string;
  rate: string;
  discountPercent: string;
}

export interface InvoiceHeader {
  supplierId: string;
  supplierInvoiceNo: string;
  supplierInvoiceDate: string;
  supplierTotal: string;
  remarks: string;
  purchaseOrderId: string;
}

let seq = 0;
export function emptyInvoiceLine(): InvoiceDraftLine {
  seq += 1;
  return {
    key: `pl-${seq}`, productId: '', productLabel: '', gstRate: 0, poLineId: '', batchNo: '', mfgDate: '', expiryDate: '',
    mrp: '', sellingPrice: '', quantity: '', freeQuantity: '', rate: '', discountPercent: '',
  };
}

const QTY = /^\d+(\.\d{1,3})?$/;
const MONEY = /^\d+(\.\d{1,2})?$/;
const BATCH = /^[A-Za-z0-9/._-]{1,30}$/;
const round2 = (v: number) => Math.round((v + Number.EPSILON) * 100) / 100;
const num = (v: string) => (v.trim() === '' ? 0 : Number(v));

/** Line amounts as the server computes them (GST shown as one figure; the server splits it). */
export function lineAmounts(l: InvoiceDraftLine) {
  const qty = num(l.quantity);
  const free = num(l.freeQuantity);
  const gross = round2(qty * num(l.rate));
  const discount = round2((gross * num(l.discountPercent)) / 100);
  const taxable = round2(gross - discount);
  const gst = round2((taxable * l.gstRate) / 100);
  const packs = qty + free;
  return { gross, discount, taxable, gst, total: round2(taxable + gst), cost: packs > 0 ? round2(taxable / packs) : 0 };
}

export function invoiceTotals(lines: InvoiceDraftLine[]) {
  const sum = lines.map(lineAmounts).reduce((a, l) => ({
    gross: a.gross + l.gross, discount: a.discount + l.discount, taxable: a.taxable + l.taxable, gst: a.gst + l.gst,
  }), { gross: 0, discount: 0, taxable: 0, gst: 0 });
  const exact = round2(sum.taxable + sum.gst);
  const net = Math.round(exact);
  return { gross: round2(sum.gross), discount: round2(sum.discount), taxable: round2(sum.taxable), gst: round2(sum.gst),
    roundOff: round2(net - exact), net };
}

/** Field errors keyed like the server's. Mirrors the server rules. */
export function validateInvoice(h: InvoiceHeader, lines: InvoiceDraftLine[], today: string): Record<string, string> {
  const e: Record<string, string> = {};
  if (!h.supplierId) e.supplierId = 'Choose the supplier';
  if (!h.supplierInvoiceNo.trim()) e.supplierInvoiceNo = "Enter the supplier's bill number";
  if (!h.supplierInvoiceDate) e.supplierInvoiceDate = 'Enter the bill date';
  else if (h.supplierInvoiceDate > today) e.supplierInvoiceDate = "The bill date can't be in the future";
  if (h.supplierTotal.trim() && !MONEY.test(h.supplierTotal.trim())) e.supplierTotal = 'Enter an amount';
  if (lines.length === 0) e.lines = 'Add at least one line';
  lines.forEach((l, i) => {
    const f = (n: string) => `lines.${i}.${n}`;
    if (!l.productId) { e[f('productId')] = 'Choose a product'; return; }
    if (!BATCH.test(l.batchNo.trim())) e[f('batchNo')] = 'Enter the batch number';
    if (!l.expiryDate) e[f('expiryDate')] = 'Enter the expiry date';
    else if (l.expiryDate < today) e[f('expiryDate')] = 'This batch has already expired';
    if (l.mfgDate && (l.mfgDate > today || (l.expiryDate && l.mfgDate > l.expiryDate))) e[f('mfgDate')] = 'Must be before today and the expiry';
    const mrp = MONEY.test(l.mrp.trim()) ? Number(l.mrp) : null;
    if (mrp == null || mrp <= 0) e[f('mrp')] = 'Enter the MRP';
    if (!QTY.test(l.quantity.trim()) || Number(l.quantity) <= 0) e[f('quantity')] = 'Enter a quantity';
    if (l.freeQuantity.trim() && !QTY.test(l.freeQuantity.trim())) e[f('freeQuantity')] = 'Enter a quantity';
    if (!MONEY.test(l.rate.trim())) e[f('rate')] = 'Enter the rate';
    else if (mrp != null && Number(l.rate) > mrp) e[f('rate')] = "The rate can't exceed the MRP";
    if (l.sellingPrice.trim()) {
      if (!MONEY.test(l.sellingPrice.trim())) e[f('sellingPrice')] = 'Enter an amount';
      else if (mrp != null && Number(l.sellingPrice) > mrp) e[f('sellingPrice')] = "The selling price can't exceed the MRP";
    }
    if (l.discountPercent.trim() && (!MONEY.test(l.discountPercent.trim()) || Number(l.discountPercent) > 100)) {
      e[f('discountPercent')] = '0 to 100';
    }
  });
  if (!e.supplierTotal && h.supplierTotal.trim() && lines.length > 0 && Object.keys(e).length === 0) {
    const net = invoiceTotals(lines).net;
    if (Math.abs(net - Number(h.supplierTotal)) > 1) e.supplierTotal = `The lines add up to ${net}`;
  }
  return e;
}

export function toInvoiceInput(h: InvoiceHeader, lines: InvoiceDraftLine[], version?: number): InvoiceInput {
  const opt = (v: string) => (v.trim() ? v.trim() : undefined);
  const optNum = (v: string) => (v.trim() ? Number(v) : undefined);
  return {
    supplierId: h.supplierId,
    purchaseOrderId: h.purchaseOrderId || undefined,
    supplierInvoiceNo: h.supplierInvoiceNo.trim(),
    supplierInvoiceDate: h.supplierInvoiceDate,
    supplierTotal: optNum(h.supplierTotal),
    remarks: opt(h.remarks),
    version,
    lines: lines.map((l) => ({
      productId: l.productId, poLineId: l.poLineId || undefined, batchNo: l.batchNo.trim().toUpperCase(),
      mfgDate: opt(l.mfgDate), expiryDate: l.expiryDate, mrp: Number(l.mrp), sellingPrice: optNum(l.sellingPrice),
      quantity: Number(l.quantity), freeQuantity: optNum(l.freeQuantity), rate: Number(l.rate),
      discountPercent: optNum(l.discountPercent),
    })),
  };
}

export function linesFromInvoice(inv: PurchaseInvoice): InvoiceDraftLine[] {
  const s = (v: number | string | null) => (v == null ? '' : String(v));
  return inv.lines.map((l) => ({
    ...emptyInvoiceLine(), productId: l.productId, productLabel: `${l.productName}${l.strength ? ` ${l.strength}` : ''}`,
    gstRate: l.gstRate, poLineId: s(l.poLineId), batchNo: l.batchNo, mfgDate: s(l.mfgDate), expiryDate: l.expiryDate,
    mrp: s(l.mrp), sellingPrice: s(l.sellingPrice), quantity: s(l.quantity),
    freeQuantity: l.freeQuantity ? s(l.freeQuantity) : '', rate: s(l.rate),
    discountPercent: l.discountPercent ? s(l.discountPercent) : '',
  }));
}

/** Oldest-due-first allocation of a payment amount over outstanding invoices. */
export function autoAllocate(invoices: OutstandingInvoice[], amount: number): Record<string, number> {
  let left = round2(amount);
  const out: Record<string, number> = {};
  for (const inv of [...invoices].sort((a, b) => (a.dueDate ?? '').localeCompare(b.dueDate ?? ''))) {
    if (left <= 0) break;
    const take = round2(Math.min(left, inv.outstanding));
    if (take > 0) { out[inv.id] = take; left = round2(left - take); }
  }
  return out;
}

export const PAYMENT_MODES: { value: PaymentMode; label: string }[] = [
  { value: 'CASH', label: 'Cash' },
  { value: 'BANK_TRANSFER', label: 'Bank transfer' },
  { value: 'UPI', label: 'UPI' },
  { value: 'CHEQUE', label: 'Cheque' },
  { value: 'CARD', label: 'Card' },
];

export const PURCHASE_STATUS_LABEL: Record<string, string> = {
  DRAFT: 'Draft', PENDING_APPROVAL: 'Pending approval', POSTED: 'Posted', REJECTED: 'Rejected', CANCELLED: 'Cancelled',
  ORDERED: 'Ordered', PARTIALLY_RECEIVED: 'Partly received', RECEIVED: 'Received', CLOSED: 'Closed',
};

export const PURCHASE_STATUS_COLOR: Record<string, 'default' | 'warning' | 'success' | 'error' | 'info'> = {
  DRAFT: 'default', PENDING_APPROVAL: 'warning', POSTED: 'success', REJECTED: 'error', CANCELLED: 'default',
  ORDERED: 'info', PARTIALLY_RECEIVED: 'warning', RECEIVED: 'success', CLOSED: 'default',
};

export const LEDGER_ENTRY_LABEL: Record<string, string> = {
  INVOICE: 'Purchase invoice', RETURN: 'Purchase return', PAYMENT: 'Payment', PAYMENT_CANCELLED: 'Payment cancelled',
};
