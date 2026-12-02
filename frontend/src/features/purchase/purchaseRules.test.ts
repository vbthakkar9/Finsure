import { describe, expect, it } from 'vitest';
import {
  autoAllocate, emptyInvoiceLine, invoiceTotals, lineAmounts, toInvoiceInput, validateInvoice,
  type InvoiceDraftLine, type InvoiceHeader,
} from './purchaseRules';
import type { OutstandingInvoice } from '@/types/purchase';

const today = '2026-12-02';
const line = (p: Partial<InvoiceDraftLine> = {}): InvoiceDraftLine => ({
  ...emptyInvoiceLine(), productId: 'p1', productLabel: 'Dolo', gstRate: 5, batchNo: 'B1', expiryDate: '2028-01-31',
  mrp: '50', quantity: '10', freeQuantity: '2', rate: '30', discountPercent: '10', ...p,
});
const header = (p: Partial<InvoiceHeader> = {}): InvoiceHeader => ({
  supplierId: 's1', supplierInvoiceNo: 'GD/1', supplierInvoiceDate: today, supplierTotal: '', remarks: '', purchaseOrderId: '', ...p,
});

describe('purchase amounts', () => {
  it('matches the server calculation for a line and the invoice', () => {
    expect(lineAmounts(line())).toEqual({ gross: 300, discount: 30, taxable: 270, gst: 13.5, total: 283.5, cost: 22.5 });
    const totals = invoiceTotals([line(), line({ productId: 'p2', quantity: '5', freeQuantity: '', rate: '40', discountPercent: '' })]);
    expect(totals).toMatchObject({ taxable: 470, gst: 23.5, roundOff: 0.5, net: 494 });
  });
});

describe('validateInvoice', () => {
  it('accepts a complete invoice', () => {
    expect(validateInvoice(header(), [line()], today)).toEqual({});
  });

  it('mirrors the server rules', () => {
    const e = validateInvoice(header({ supplierInvoiceNo: ' ', supplierInvoiceDate: '2026-12-03' }),
      [line({ expiryDate: '2026-12-01', rate: '60', batchNo: '' })], today);
    expect(e.supplierInvoiceNo).toBeDefined();
    expect(e.supplierInvoiceDate).toBe("The bill date can't be in the future");
    expect(e['lines.0.expiryDate']).toBe('This batch has already expired');
    expect(e['lines.0.rate']).toBe("The rate can't exceed the MRP");
    expect(e['lines.0.batchNo']).toBe('Enter the batch number');
  });

  it('checks the bill total against the lines', () => {
    expect(validateInvoice(header({ supplierTotal: '400' }), [line()], today).supplierTotal).toBe('The lines add up to 284');
    expect(validateInvoice(header({ supplierTotal: '284.80' }), [line()], today)).toEqual({});
  });
});

describe('toInvoiceInput', () => {
  it('sends numbers and leaves empty optional fields out', () => {
    const input = toInvoiceInput(header({ supplierTotal: '284' }), [line({ batchNo: 'b1', freeQuantity: '', discountPercent: '' })], 4);
    expect(input).toMatchObject({ supplierId: 's1', supplierTotal: 284, version: 4 });
    expect(input.lines[0]).toMatchObject({ batchNo: 'B1', quantity: 10, rate: 30, mrp: 50 });
    expect(input.lines[0].freeQuantity).toBeUndefined();
    expect(input.purchaseOrderId).toBeUndefined();
  });
});

describe('autoAllocate', () => {
  const inv = (id: string, due: string, outstanding: number) => ({ id, dueDate: due, outstanding } as OutstandingInvoice);
  it('settles the oldest due first and leaves the rest as an advance', () => {
    expect(autoAllocate([inv('b', '2026-12-20', 630), inv('a', '2026-11-30', 315)], 500)).toEqual({ a: 315, b: 185 });
    expect(autoAllocate([inv('a', '2026-11-30', 100)], 250)).toEqual({ a: 100 });
  });
});
