import { describe, expect, it } from 'vitest';
import { countVariance, emptyLine, fieldKey, toInput, validateDocument, type DraftLine } from './documentRules';

const today = '2026-12-02';
const line = (patch: Partial<DraftLine>): DraftLine => ({ ...emptyLine(), productId: 'p1', productLabel: 'Dolo', ...patch });
const opening = (patch: Partial<DraftLine> = {}) => line({
  batchNo: 'B1', expiryDate: '2027-12-31', mfgDate: '2026-10-01', mrp: '50', costPrice: '30', sellingPrice: '45',
  quantity: '10', ...patch,
});

describe('validateDocument', () => {
  it('accepts a complete opening stock line', () => {
    expect(validateDocument('OPENING', [opening()], today)).toEqual({});
  });

  it('mirrors the server rules for opening stock', () => {
    const errors = validateDocument('OPENING', [opening({
      expiryDate: '2026-12-01', sellingPrice: '60', costPrice: '', batchNo: 'bad batch',
    })], today);
    expect(errors['lines.0.expiryDate']).toBe('This batch has already expired');
    expect(errors['lines.0.sellingPrice']).toBe("The selling price can't exceed the MRP");
    expect(errors['lines.0.costPrice']).toBe('Enter the cost per pack');
    expect(errors['lines.0.batchNo']).toBe('Enter the batch number');
  });

  it('requires whole packs when the product is not sold loose', () => {
    expect(validateDocument('OPENING', [opening({ allowLooseSale: false, quantity: '2.5' })], today)['lines.0.quantity'])
      .toBe('This product is stocked in whole packs');
  });

  it('needs a batch, a reason and enough stock for write-offs', () => {
    expect(validateDocument('WRITE_OFF', [line({ quantity: '2' })], today)).toMatchObject({
      'lines.0.batchId': 'Choose a batch', 'lines.0.reasonCode': 'Choose a reason',
    });
    const errors = validateDocument('WRITE_OFF', [
      line({ batchId: 'b1', available: 5, quantity: '3', reasonCode: 'DAMAGED' }),
      line({ batchId: 'b1', available: 5, quantity: '3', reasonCode: 'DAMAGED' }),
    ], today);
    expect(errors['lines.0.quantity']).toBeUndefined();
    expect(errors['lines.1.quantity']).toBe('Only 5 in stock');
  });

  it('allows negative adjustments but not negative write-offs', () => {
    expect(validateDocument('ADJUSTMENT', [line({ batchId: 'b1', available: 5, quantity: '-2', reasonCode: 'LOST' })], today)).toEqual({});
    expect(validateDocument('WRITE_OFF', [line({ batchId: 'b1', available: 5, quantity: '-2', reasonCode: 'LOST' })], today)['lines.0.quantity'])
      .toBe('The quantity must be positive');
  });

  it('needs a target store for transfers and at least one line', () => {
    const errors = validateDocument('TRANSFER', [], today);
    expect(errors.targetStoreId).toBe('Choose the store to transfer to');
    expect(errors.lines).toBe('Add at least one line');
  });
});

describe('toInput', () => {
  it('sends new batch fields for opening stock and batch ids otherwise', () => {
    expect(toInput('OPENING', [opening()], { reason: ' Go live ' })).toMatchObject({
      docType: 'OPENING', reason: 'Go live',
      lines: [{ productId: 'p1', batchNo: 'B1', expiryDate: '2027-12-31', mrp: 50, costPrice: 30, sellingPrice: 45, quantity: 10 }],
    });
    const transfer = toInput('TRANSFER', [line({ batchId: 'b1', quantity: '4' })], { targetStoreId: 's2', version: 3 });
    expect(transfer).toMatchObject({ targetStoreId: 's2', version: 3, lines: [{ productId: 'p1', batchId: 'b1', quantity: 4 }] });
    expect(transfer.lines?.[0]).not.toHaveProperty('batchNo', expect.anything());
  });
});

describe('helpers', () => {
  it('computes the count difference', () => {
    expect(countVariance('8', 10)).toBe(-2);
    expect(countVariance('10.5', 10)).toBe(0.5);
    expect(countVariance('', 10)).toBeNull();
  });

  it('normalizes server field paths', () => {
    expect(fieldKey('lines[2].quantity')).toBe('lines.2.quantity');
    expect(fieldKey('lines.0.batchId')).toBe('lines.0.batchId');
  });
});
