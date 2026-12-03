import type { PosProduct, SaleBatch, SaleInput, Tender } from '@/types/sales';

/**
 * The POS cart: lines are product + batch (the server's FEFO split), tenders, and the totals,
 * computed exactly as the server's SalesMath does (tax-inclusive by default).
 */
export interface CartLine {
  key: string;
  productId: string;
  name: string;
  packUnitCode: string;
  batchId: string;
  batchNo: string;
  expiryDate: string;
  mrp: number;
  price: number;
  gstRate: number;
  quantity: number;
  discountPercent: number;
  prescriptionRequired: boolean;
  available: number;
}

export interface TenderRow { key: string; mode: Tender; amount: string; reference: string }

const round2 = (v: number) => Math.round((v + Number.EPSILON) * 100) / 100;

export function lineAmounts(l: Pick<CartLine, 'quantity' | 'price' | 'discountPercent' | 'gstRate'>, inclusive = true) {
  const gross = round2(l.quantity * l.price);
  const discount = round2((gross * l.discountPercent) / 100);
  const net = round2(gross - discount);
  if (inclusive) {
    const taxable = round2((net * 100) / (100 + l.gstRate));
    return { gross, discount, taxable, gst: round2(net - taxable), total: net };
  }
  const gst = round2((net * l.gstRate) / 100);
  return { gross, discount, taxable: net, gst, total: round2(net + gst) };
}

export function roundOff(amount: number, rule: string): number {
  switch (rule) {
    case 'NEAREST_1': return Math.round(amount);
    case 'NEAREST_0_50': return Math.round(amount * 2) / 2;
    case 'DOWN_1': return Math.floor(amount + 1e-9);
    default: return round2(amount);
  }
}

export function cartTotals(lines: CartLine[], rule = 'NEAREST_1', inclusive = true) {
  const sum = lines.map((l) => lineAmounts(l, inclusive)).reduce((a, l) => ({
    gross: a.gross + l.gross, discount: a.discount + l.discount, taxable: a.taxable + l.taxable, gst: a.gst + l.gst,
    total: a.total + l.total,
  }), { gross: 0, discount: 0, taxable: 0, gst: 0, total: 0 });
  const exact = round2(sum.total);
  const net = round2(roundOff(exact, rule));
  return {
    gross: round2(sum.gross), discount: round2(sum.discount), taxable: round2(sum.taxable), gst: round2(sum.gst),
    roundOff: round2(net - exact), net, items: lines.reduce((a, l) => a + l.quantity, 0),
  };
}

let seq = 0;
const key = (p: string) => { seq += 1; return `${p}-${seq}`; };

/**
 * Replaces the product's lines with the allocation for its new total quantity, keeping each
 * batch's discount. Used when a product is added again or its quantity changes.
 */
export function applyAllocation(lines: CartLine[], product: PosProduct, allocation: SaleBatch[]): CartLine[] {
  const old = lines.filter((l) => l.productId === product.id);
  const discount = old[0]?.discountPercent ?? 0;
  const firstIndex = lines.findIndex((l) => l.productId === product.id);
  const fresh: CartLine[] = allocation.filter((b) => (b.quantity ?? 0) > 0).map((b) => ({
    key: old.find((o) => o.batchId === b.batchId)?.key ?? key('line'),
    productId: product.id,
    name: `${product.name}${product.strength ? ` ${product.strength}` : ''}`,
    packUnitCode: product.packUnitCode,
    batchId: b.batchId, batchNo: b.batchNo, expiryDate: b.expiryDate, mrp: b.mrp, price: b.price,
    gstRate: product.gstRate, quantity: b.quantity ?? 0, discountPercent: discount,
    prescriptionRequired: product.prescriptionRequired, available: b.available,
  }));
  const rest = lines.filter((l) => l.productId !== product.id);
  if (firstIndex < 0) return [...rest, ...fresh];
  const before = lines.slice(0, firstIndex).filter((l) => l.productId !== product.id);
  const after = lines.slice(firstIndex).filter((l) => l.productId !== product.id);
  return [...before, ...fresh, ...after];
}

export function productQuantity(lines: CartLine[], productId: string): number {
  return lines.filter((l) => l.productId === productId).reduce((a, l) => a + l.quantity, 0);
}

export function newTender(mode: Tender, amount = ''): TenderRow {
  return { key: key('tender'), mode, amount, reference: '' };
}

export function tenderBalance(tenders: TenderRow[], net: number) {
  const paid = round2(tenders.reduce((a, t) => a + (Number(t.amount) || 0), 0));
  return { paid, remaining: round2(net - paid) };
}

/** Problems that block saving the bill; empty when it can be posted. */
export function validateSale(lines: CartLine[], tenders: TenderRow[], net: number, opts: {
  prescriptionConfirmed: boolean; customerId?: string; maxDiscount: number; canOverrideDiscount: boolean;
}): string[] {
  const errors: string[] = [];
  if (lines.length === 0) errors.push('Add at least one item');
  if (lines.some((l) => l.prescriptionRequired) && !opts.prescriptionConfirmed) {
    errors.push('Confirm that you have seen the prescription');
  }
  if (!opts.canOverrideDiscount && lines.some((l) => l.discountPercent > opts.maxDiscount)) {
    errors.push(`Discounts above ${opts.maxDiscount}% need a manager`);
  }
  if (tenders.some((t) => !(Number(t.amount) > 0))) errors.push('Enter an amount for every payment');
  if (tenders.some((t) => t.mode === 'CREDIT') && !opts.customerId) errors.push('Choose the customer for a credit sale');
  if (tenders.some((t) => ['UPI', 'CARD', 'BANK_TRANSFER'].includes(t.mode) && !t.reference.trim())) {
    errors.push('Enter the transaction reference for UPI, card or bank payments');
  }
  const { remaining } = tenderBalance(tenders, net);
  if (lines.length > 0 && remaining !== 0) {
    errors.push(remaining > 0 ? `₹${remaining.toFixed(2)} still to be paid` : `Payments exceed the bill by ₹${(-remaining).toFixed(2)}`);
  }
  return errors;
}

export function toSaleInput(lines: CartLine[], tenders: TenderRow[], o: {
  clientRequestId: string; customerId?: string; customerName?: string; customerMobile?: string; prescriptionConfirmed: boolean;
}): SaleInput {
  return {
    clientRequestId: o.clientRequestId,
    customerId: o.customerId || undefined,
    customerName: o.customerName?.trim() || undefined,
    customerMobile: o.customerMobile?.trim() || undefined,
    prescriptionConfirmed: o.prescriptionConfirmed,
    lines: lines.map((l) => ({ productId: l.productId, batchId: l.batchId, quantity: l.quantity, discountPercent: l.discountPercent || undefined })),
    payments: tenders.map((t) => ({ mode: t.mode, amount: Number(t.amount), reference: t.reference.trim() || undefined })),
  };
}

export const TENDER_LABEL: Record<Tender, string> = {
  CASH: 'Cash', UPI: 'UPI', CARD: 'Card', BANK_TRANSFER: 'Bank transfer', CREDIT: 'Credit',
};
