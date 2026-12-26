import { describe, expect, it } from 'vitest';
import { customerSchema, productSchema, supplierSchema, taxCategorySchema, type ProductForm } from './pharmacy';
import { isValidBarcode } from '@/utils/barcode';

const product: ProductForm = {
  code: '', name: 'Dolo 650', genericName: 'Paracetamol', composition: '', manufacturerId: '', categoryId: '',
  productType: 'MEDICINE', dosageForm: 'TABLET', strength: '650 mg', packUnitId: 'u1', baseUnitId: 'u2', unitsPerPack: '15',
  allowLooseSale: true, hsnCode: '30049099', taxCategoryId: 't1', mrp: '33.60', purchasePrice: '', sellingPrice: '30',
  ptr: '26.88', pts: '24', schedule: 'NONE', prescriptionRequired: false, barcode: '', status: 'ACTIVE',
};

const issues = (r: { success: boolean; error?: { issues: { path: (string | number)[] }[] } }) =>
  r.success ? [] : r.error!.issues.map((i) => i.path.join('.'));

describe('product schema', () => {
  it('accepts a valid product', () => {
    expect(productSchema.safeParse(product).success).toBe(true);
  });

  it('keeps prices within the MRP and PTS within the PTR', () => {
    expect(issues(productSchema.safeParse({ ...product, sellingPrice: '34' }))).toEqual(['sellingPrice']);
    expect(issues(productSchema.safeParse({ ...product, ptr: '40' }))).toEqual(['ptr']);
    expect(issues(productSchema.safeParse({ ...product, pts: '27' }))).toEqual(['pts']);
  });

  it('checks HSN length, units per pack and barcode check digits', () => {
    expect(issues(productSchema.safeParse({ ...product, hsnCode: '30049' }))).toEqual(['hsnCode']);
    expect(issues(productSchema.safeParse({ ...product, unitsPerPack: '0' }))).toEqual(['unitsPerPack']);
    expect(issues(productSchema.safeParse({ ...product, barcode: '8901030865279' }))).toEqual(['barcode']);
    expect(productSchema.safeParse({ ...product, barcode: '8901030865275' }).success).toBe(true);
  });
});

describe('barcodes', () => {
  it('validates GS1 check digits for EAN-13, UPC-A and EAN-8 only', () => {
    expect(isValidBarcode('4006381333931')).toBe(true);
    expect(isValidBarcode('036000291452')).toBe(true);
    expect(isValidBarcode('96385074')).toBe(true);
    expect(isValidBarcode('96385075')).toBe(false);
    expect(isValidBarcode('PCM-500')).toBe(true);
    expect(isValidBarcode('AB')).toBe(false);
  });
});

describe('tax category schema', () => {
  const base = { code: 'GST12', name: 'GST 12%', taxType: 'TAXABLE', gstRate: '12', cessRate: '', status: 'ACTIVE' as const };
  it('needs a rate for taxable and none for other types', () => {
    expect(taxCategorySchema.safeParse(base).success).toBe(true);
    expect(issues(taxCategorySchema.safeParse({ ...base, gstRate: '0' }))).toEqual(['gstRate']);
    expect(issues(taxCategorySchema.safeParse({ ...base, taxType: 'EXEMPT' }))).toEqual(['gstRate']);
    expect(taxCategorySchema.safeParse({ ...base, taxType: 'EXEMPT', gstRate: '0' }).success).toBe(true);
  });
});

describe('party schemas', () => {
  const party = {
    code: '', name: 'City Clinic', mobile: '', email: '', gstin: '', drugLicenseNo: '', addressLine1: '', addressLine2: '',
    city: '', stateCode: '', pincode: '', creditDays: '', openingBalance: '', status: 'ACTIVE' as const,
  };
  it('validates mobile numbers and the GSTIN state', () => {
    expect(issues(customerSchema.safeParse({ ...party, customerType: 'RETAIL', creditLimit: '', mobile: '12345' }))).toEqual(['mobile']);
    expect(issues(customerSchema.safeParse({ ...party, customerType: 'RETAIL', creditLimit: '', gstin: '24AAPFU0939F1Z1', stateCode: '27' })))
      .toEqual(['stateCode']);
  });
  it('requires the supplier PAN to be the one in the GSTIN', () => {
    const supplier = { ...party, contactPerson: '', phone: '', gstin: '24AAPFU0939F1Z1' };
    expect(supplierSchema.safeParse({ ...supplier, pan: 'AAPFU0939F' }).success).toBe(true);
    expect(issues(supplierSchema.safeParse({ ...supplier, pan: 'ABCDE1234F' }))).toEqual(['pan']);
    expect(issues(supplierSchema.safeParse({ ...supplier, gstin: '', pan: '' }))).toEqual(['gstin']);
  });
});
