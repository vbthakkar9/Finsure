import { describe, expect, it } from 'vitest';
import {
  applyAllocation, cartTotals, lineAmounts, newTender, productQuantity, roundOff, tenderBalance, toSaleInput, validateSale,
  type CartLine,
} from './posCart';
import type { PosProduct, SaleBatch } from '@/types/sales';

const product = { id: 'p1', name: 'Dolo', strength: '650 mg', packUnitCode: 'STRIP', gstRate: 5, prescriptionRequired: false } as PosProduct;
const batch = (id: string, qty: number, price = 45): SaleBatch => ({
  batchId: id, batchNo: id.toUpperCase(), expiryDate: '2027-06-30', mrp: 50, price, available: 10, quantity: qty, fefoFirst: id === 'a',
});

describe('cart amounts', () => {
  it('extracts GST from inclusive prices like the server', () => {
    expect(lineAmounts({ quantity: 2, price: 45, discountPercent: 10, gstRate: 5 })).toEqual({
      gross: 90, discount: 9, taxable: 77.14, gst: 3.86, total: 81,
    });
    expect(lineAmounts({ quantity: 1, price: 100, discountPercent: 10, gstRate: 12 }, false)).toMatchObject({ taxable: 90, gst: 10.8, total: 100.8 });
  });

  it('rounds the bill by the store rule', () => {
    expect(roundOff(80.49, 'NEAREST_1')).toBe(80);
    expect(roundOff(80.3, 'NEAREST_0_50')).toBe(80.5);
    expect(roundOff(80.99, 'DOWN_1')).toBe(80);
    const lines = applyAllocation([], product, [batch('a', 1, 10.3)]);
    expect(cartTotals(lines, 'NEAREST_1')).toMatchObject({ net: 10, roundOff: -0.3, items: 1 });
  });
});

describe('allocation', () => {
  it('replaces a product by its FEFO split and keeps its place and discount', () => {
    let lines: CartLine[] = applyAllocation([], product, [batch('a', 1)]);
    lines = lines.map((l) => ({ ...l, discountPercent: 5 }));
    const other = { ...product, id: 'p2', name: 'Crocin' } as PosProduct;
    lines = applyAllocation(lines, other, [batch('c', 1)]);
    lines = applyAllocation(lines, product, [batch('a', 10), batch('b', 2)]);
    expect(lines.map((l) => l.batchId)).toEqual(['a', 'b', 'c']);
    expect(lines[1].discountPercent).toBe(5);
    expect(productQuantity(lines, 'p1')).toBe(12);
  });
});

describe('tenders and validation', () => {
  const lines = applyAllocation([], product, [batch('a', 2)]);
  const opts = { prescriptionConfirmed: false, maxDiscount: 10, canOverrideDiscount: false };

  it('needs the payments to equal the bill', () => {
    const tenders = [newTender('CASH', '50'), newTender('UPI', '30')];
    expect(tenderBalance(tenders, 90)).toEqual({ paid: 80, remaining: 10 });
    expect(validateSale(lines, tenders, 90, opts)).toContain('₹10.00 still to be paid');
  });

  it('asks for a reference, a customer for credit, a prescription and a manager for big discounts', () => {
    const rx = applyAllocation([], { ...product, prescriptionRequired: true }, [batch('a', 1)]).map((l) => ({ ...l, discountPercent: 20 }));
    const problems = validateSale(rx, [newTender('UPI', '20'), newTender('CREDIT', '16')], 36, opts);
    expect(problems).toEqual(expect.arrayContaining([
      'Confirm that you have seen the prescription', 'Discounts above 10% need a manager',
      'Choose the customer for a credit sale', 'Enter the transaction reference for UPI, card or bank payments',
    ]));
  });

  it('builds the request', () => {
    const t = newTender('UPI', '90');
    t.reference = 'UTR1';
    const input = toSaleInput(lines, [t], { clientRequestId: 'r1', prescriptionConfirmed: false, customerName: ' Ravi ' });
    expect(input).toMatchObject({ clientRequestId: 'r1', customerName: 'Ravi', lines: [{ productId: 'p1', batchId: 'a', quantity: 2 }],
      payments: [{ mode: 'UPI', amount: 90, reference: 'UTR1' }] });
  });
});
