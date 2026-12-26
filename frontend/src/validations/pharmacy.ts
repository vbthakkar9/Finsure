import { z } from 'zod';
import { isValidBarcode } from '@/utils/barcode';
import { isValidGstin } from '@/utils/gstin';
import { gstinField } from './schemas';

/** Pharmacy master data forms. The server applies the same rules again. */

const optionalText = (max: number) => z.string().trim().max(max).optional().or(z.literal(''));
const money = z.string().trim().regex(/^$|^\d{1,16}(\.\d{1,2})?$/, 'Enter an amount (up to 2 decimals)');
const requiredMoney = z.string().trim().regex(/^\d{1,16}(\.\d{1,2})?$/, 'Enter an amount (up to 2 decimals)');
const quantity = z.string().trim().regex(/^$|^\d{1,15}(\.\d{1,3})?$/, 'Enter a quantity');
const status = z.enum(['ACTIVE', 'INACTIVE']);

export const PRODUCT_TYPES = [
  { value: 'MEDICINE', label: 'Medicine' },
  { value: 'OTC', label: 'OTC' },
  { value: 'SURGICAL', label: 'Surgical' },
  { value: 'COSMETIC', label: 'Cosmetic' },
  { value: 'NUTRITION', label: 'Nutrition' },
  { value: 'AYURVEDIC', label: 'Ayurvedic' },
  { value: 'HOMEOPATHIC', label: 'Homeopathic' },
  { value: 'DEVICE', label: 'Device' },
  { value: 'GENERAL', label: 'General' },
];

export const DOSAGE_FORMS = ['TABLET', 'CAPSULE', 'SYRUP', 'SUSPENSION', 'INJECTION', 'OINTMENT', 'CREAM', 'GEL', 'DROPS',
  'INHALER', 'POWDER', 'SOLUTION', 'SPRAY', 'LOTION', 'SUPPOSITORY', 'PATCH', 'OTHER']
  .map((v) => ({ value: v, label: v.charAt(0) + v.slice(1).toLowerCase() }));

export const SCHEDULES = [
  { value: 'NONE', label: 'Not scheduled' },
  { value: 'G', label: 'Schedule G' },
  { value: 'H', label: 'Schedule H' },
  { value: 'H1', label: 'Schedule H1' },
  { value: 'X', label: 'Schedule X' },
  { value: 'NARCOTIC', label: 'Narcotic (NDPS)' },
];

/** Schedules that always need a prescription. */
export const PRESCRIPTION_SCHEDULES = ['H', 'H1', 'X', 'NARCOTIC'];

export const TAX_TYPES = [
  { value: 'TAXABLE', label: 'Taxable' },
  { value: 'NIL_RATED', label: 'Nil rated' },
  { value: 'EXEMPT', label: 'Exempt' },
  { value: 'NON_GST', label: 'Non-GST' },
];

export const CUSTOMER_TYPES = [
  { value: 'RETAIL', label: 'Retail' },
  { value: 'BUSINESS', label: 'Business' },
  { value: 'INSTITUTION', label: 'Institution' },
];

const num = (v: string | undefined) => (v ? Number(v) : undefined);

export const productSchema = z
  .object({
    code: z.string().trim().regex(/^$|^[A-Za-z0-9_-]{1,30}$/, "Letters, digits, '-' and '_' (max 30)").optional(),
    name: z.string().trim().min(1, 'Enter the product name').max(200),
    genericName: optionalText(300),
    composition: optionalText(1000),
    manufacturerId: z.string().optional(),
    categoryId: z.string().optional(),
    productType: z.string().min(1),
    dosageForm: z.string().optional(),
    strength: optionalText(100),
    packUnitId: z.string().min(1, 'Choose the pack unit'),
    baseUnitId: z.string().min(1, 'Choose the base unit'),
    unitsPerPack: z.string().trim().regex(/^[1-9]\d{0,4}$/, 'Enter a whole number from 1'),
    allowLooseSale: z.boolean(),
    hsnCode: z.string().trim().regex(/^[0-9]{4}([0-9]{2}){0,2}$/, 'Enter a 4, 6 or 8 digit HSN code'),
    taxCategoryId: z.string().min(1, 'Choose the GST category'),
    mrp: requiredMoney,
    purchasePrice: money,
    sellingPrice: requiredMoney,
    ptr: money,
    pts: money,
    schedule: z.string().min(1),
    prescriptionRequired: z.boolean(),
    barcode: z.string().trim().toUpperCase().refine((v) => v === '' || isValidBarcode(v),
      'Invalid barcode (EAN/UPC need a valid check digit)').optional(),
    status: status.optional(),
  })
  .superRefine((d, ctx) => {
    const mrp = num(d.mrp);
    const selling = num(d.sellingPrice);
    const ptr = num(d.ptr);
    const pts = num(d.pts);
    if (mrp !== undefined && selling !== undefined && selling > mrp) {
      ctx.addIssue({ code: 'custom', path: ['sellingPrice'], message: 'The selling price cannot exceed the MRP' });
    }
    if (mrp !== undefined && ptr !== undefined && ptr > mrp) {
      ctx.addIssue({ code: 'custom', path: ['ptr'], message: 'The PTR cannot exceed the MRP' });
    }
    if (ptr !== undefined && pts !== undefined && pts > ptr) {
      ctx.addIssue({ code: 'custom', path: ['pts'], message: 'The PTS cannot exceed the PTR' });
    }
  });
export type ProductForm = z.infer<typeof productSchema>;

export const PRODUCT_FIELDS = ['code', 'name', 'genericName', 'composition', 'manufacturerId', 'categoryId', 'productType',
  'dosageForm', 'strength', 'packUnitId', 'baseUnitId', 'unitsPerPack', 'hsnCode', 'taxCategoryId', 'mrp', 'purchasePrice',
  'sellingPrice', 'ptr', 'pts', 'schedule', 'barcode'] as const;

export const storeSettingSchema = z.object({
  sellingPrice: money,
  minStock: quantity,
  reorderLevel: quantity,
  reorderQuantity: quantity,
  shelfLocation: optionalText(50),
  active: z.boolean(),
});
export type StoreSettingForm = z.infer<typeof storeSettingSchema>;

export const unitSchema = z.object({
  code: z.string().trim().toUpperCase().regex(/^[A-Z0-9_]{1,20}$/, "Letters, digits and '_' (max 20)"),
  name: z.string().trim().min(1, 'Enter a name').max(100),
  status,
});
export type UnitForm = z.infer<typeof unitSchema>;

export const taxCategorySchema = z
  .object({
    code: z.string().trim().toUpperCase().regex(/^[A-Z0-9_]{1,20}$/, "Letters, digits and '_' (max 20)"),
    name: z.string().trim().min(1, 'Enter a name').max(100),
    taxType: z.string().min(1),
    gstRate: z.string().trim().regex(/^\d{1,3}(\.\d{1,2})?$/, 'Enter a rate'),
    cessRate: z.string().trim().regex(/^$|^\d{1,3}(\.\d{1,2})?$/, 'Enter a rate'),
    status,
  })
  .superRefine((d, ctx) => {
    const rate = Number(d.gstRate);
    if (rate > 100) ctx.addIssue({ code: 'custom', path: ['gstRate'], message: 'At most 100%' });
    if (d.taxType === 'TAXABLE' && rate === 0) {
      ctx.addIssue({ code: 'custom', path: ['gstRate'], message: 'A taxable category needs a rate; use Nil rated for 0%' });
    }
    if (d.taxType !== 'TAXABLE' && (rate !== 0 || Number(d.cessRate || 0) !== 0)) {
      ctx.addIssue({ code: 'custom', path: ['gstRate'], message: 'Only taxable categories carry a rate' });
    }
  });
export type TaxCategoryForm = z.infer<typeof taxCategorySchema>;

export const categorySchema = z.object({
  name: z.string().trim().min(1, 'Enter a name').max(100),
  parentId: z.string().optional(),
  status,
});
export type CategoryForm = z.infer<typeof categorySchema>;

export const manufacturerSchema = z.object({
  name: z.string().trim().min(1, 'Enter a name').max(200),
  shortName: optionalText(50),
  status,
});
export type ManufacturerForm = z.infer<typeof manufacturerSchema>;

const partyFields = {
  code: z.string().trim().regex(/^$|^[A-Za-z0-9_-]{1,30}$/, "Letters, digits, '-' and '_' (max 30)").optional(),
  name: z.string().trim().min(1, 'Enter the name').max(200),
  mobile: z.string().trim().regex(/^$|^[6-9][0-9]{9}$/, 'Enter a 10-digit mobile number'),
  email: z.string().trim().email('Enter a valid email').max(254).optional().or(z.literal('')),
  gstin: gstinField,
  drugLicenseNo: optionalText(100),
  addressLine1: optionalText(200),
  addressLine2: optionalText(200),
  city: optionalText(100),
  stateCode: z.string().regex(/^$|^[0-9]{2}$/).optional(),
  pincode: z.string().trim().regex(/^$|^[1-9][0-9]{5}$/, 'Enter a 6-digit PIN code').optional(),
  creditDays: z.string().trim().regex(/^$|^\d{1,3}$/, 'Enter days').refine((v) => v === '' || Number(v) <= 365, 'At most 365 days'),
  openingBalance: money,
  status,
};

function refineState(d: { gstin?: string; stateCode?: string }, ctx: z.RefinementCtx) {
  if (d.gstin && d.stateCode && !d.gstin.startsWith(d.stateCode)) {
    ctx.addIssue({ code: 'custom', path: ['stateCode'], message: "State must match the GSTIN's state" });
  }
}

export const customerSchema = z
  .object({ ...partyFields, customerType: z.string().min(1), creditLimit: money })
  .superRefine(refineState);
export type CustomerForm = z.infer<typeof customerSchema>;

export const supplierSchema = z
  .object({
    ...partyFields,
    gstin: z.string().trim().toUpperCase().min(1, "Enter the supplier's GSTIN")
      .refine((v) => v === '' || isValidGstin(v), 'Enter a valid 15-character GSTIN'),
    contactPerson: optionalText(150),
    phone: optionalText(20),
    pan: z.string().trim().toUpperCase().regex(/^$|^[A-Z]{5}[0-9]{4}[A-Z]$/, 'Enter a valid PAN').optional(),
  })
  .superRefine((d, ctx) => {
    refineState(d, ctx);
    if (d.gstin && d.pan && d.gstin.slice(2, 12) !== d.pan) {
      ctx.addIssue({ code: 'custom', path: ['pan'], message: 'The PAN must be the one in the GSTIN' });
    }
  });
export type SupplierForm = z.infer<typeof supplierSchema>;

export const PARTY_FIELDS = ['code', 'name', 'mobile', 'email', 'gstin', 'pan', 'drugLicenseNo', 'stateCode', 'pincode',
  'creditDays', 'creditLimit', 'openingBalance'] as const;

/** '' -> undefined, numbers parsed: turns form strings into an API body. */
export function toNumber(value: string | undefined): number | undefined {
  return value === undefined || value.trim() === '' ? undefined : Number(value);
}
