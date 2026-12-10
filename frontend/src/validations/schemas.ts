import { z } from 'zod';
import { isValidGstin } from '@/utils/gstin';

const optionalText = (max: number) => z.string().trim().max(max).optional().or(z.literal(''));
const stateCode = z.string().regex(/^$|^[0-9]{2}$/, 'Select a state').optional();
const pincode = z.string().trim().regex(/^$|^[1-9][0-9]{5}$/, 'Enter a 6-digit PIN code').optional();
export const gstinField = z
  .string()
  .trim()
  .toUpperCase()
  .refine((v) => v === '' || isValidGstin(v), 'Enter a valid 15-character GSTIN')
  .optional();

export const loginSchema = z.object({
  email: z.string().trim().min(1, 'Email is required').email('Enter a valid email'),
  password: z.string().min(1, 'Password is required'),
});
export type LoginForm = z.infer<typeof loginSchema>;

export const passwordField = z
  .string()
  .min(8, 'At least 8 characters')
  .max(72, 'At most 72 characters')
  .refine((v) => /[A-Za-z]/.test(v) && /[0-9]/.test(v), 'Use letters and digits');

export const PAYMENT_METHODS = [
  { value: 'UPI', label: 'UPI' },
  { value: 'BANK_TRANSFER', label: 'Bank transfer (NEFT/RTGS/IMPS)' },
  { value: 'CASH', label: 'Cash' },
  { value: 'CHEQUE', label: 'Cheque' },
  { value: 'CARD', label: 'Card' },
  { value: 'OTHER', label: 'Other' },
];

const isoDate = z.string().regex(/^\d{4}-\d{2}-\d{2}$/, 'Enter a date');

/** Optional payment block shared by "create tenant" and "renew". */
export const paymentFields = {
  recordPayment: z.boolean(),
  amount: z.string().trim().optional(),
  paidOn: z.string().optional(),
  method: z.string().optional(),
  reference: optionalText(100),
};

export function refinePayment<T extends { recordPayment: boolean; amount?: string; paidOn?: string; method?: string }>(
  d: T, ctx: z.RefinementCtx,
) {
  if (!d.recordPayment) return;
  if (!d.amount || !/^\d+(\.\d{1,2})?$/.test(d.amount)) ctx.addIssue({ code: 'custom', path: ['amount'], message: 'Enter the amount received' });
  if (!d.paidOn || !/^\d{4}-\d{2}-\d{2}$/.test(d.paidOn)) ctx.addIssue({ code: 'custom', path: ['paidOn'], message: 'Enter the payment date' });
  if (!d.method) ctx.addIssue({ code: 'custom', path: ['method'], message: 'Choose how it was paid' });
}

/** Platform console: a new tenant with owner, first store and first subscription period. */
export const createTenantSchema = z
  .object({
    businessName: z.string().trim().min(2, 'Enter the business name').max(200),
    ownerFullName: z.string().trim().min(2, "Enter the owner's name").max(150),
    ownerEmail: z.string().trim().email('Enter a valid email').max(254),
    ownerMobile: z.string().trim().regex(/^$|^[+0-9 -]{7,20}$/, 'Enter a valid phone number').optional(),
    legalName: optionalText(200),
    gstin: gstinField,
    storeName: optionalText(200),
    storeCity: optionalText(100),
    storeStateCode: stateCode,
    storePincode: pincode,
    drugLicenseNumber: optionalText(100),
    planId: z.string().min(1, 'Choose a plan'),
    startDate: isoDate,
    endDate: isoDate,
    notes: optionalText(1000),
    ...paymentFields,
  })
  .superRefine((d, ctx) => {
    if (d.gstin && d.storeStateCode && !d.gstin.startsWith(d.storeStateCode)) {
      ctx.addIssue({ code: 'custom', path: ['storeStateCode'], message: 'State must match the GSTIN state code' });
    }
    if (d.startDate && d.endDate && d.endDate < d.startDate) {
      ctx.addIssue({ code: 'custom', path: ['endDate'], message: 'The last day must not be before the first day' });
    }
    refinePayment(d, ctx);
  });
export type CreateTenantForm = z.infer<typeof createTenantSchema>;

export const forgotSchema = z.object({ email: z.string().trim().email('Enter a valid email') });
export const resetSchema = z
  .object({ password: passwordField, confirmPassword: z.string() })
  .refine((d) => d.password === d.confirmPassword, { path: ['confirmPassword'], message: 'Passwords do not match' });

export const storeDetailsSchema = z
  .object({
    name: z.string().trim().min(2, 'Enter the store name').max(200),
    code: z.string().trim().regex(/^$|^[A-Za-z0-9_-]{1,30}$/, 'Letters, digits, - and _ only').optional(),
    storeType: z.enum(['RETAIL', 'WHOLESALE']),
    /** '' = automatic (REGULAR when a GSTIN is entered, otherwise UNREGISTERED). */
    gstScheme: z.enum(['', 'REGULAR', 'COMPOSITION', 'UNREGISTERED']),
    /** The store's own GSTIN (any PAN). Its first two digits are the store's state. */
    gstin: gstinField,
    /** Legal name of the GSTIN holder printed on bills; empty = the organization's legal name. */
    gstLegalName: optionalText(200),
    drugLicenseNumber: optionalText(100),
    phone: z.string().trim().regex(/^$|^[+0-9 -]{7,20}$/, 'Enter a valid phone number').optional(),
    email: z.string().trim().email('Enter a valid email').optional().or(z.literal('')),
    addressLine1: optionalText(200),
    addressLine2: optionalText(200),
    city: optionalText(100),
    district: optionalText(100),
    stateCode,
    pincode,
  })
  .superRefine((d, ctx) => {
    if ((d.gstScheme === 'REGULAR' || d.gstScheme === 'COMPOSITION') && !d.gstin) {
      ctx.addIssue({ code: 'custom', path: ['gstin'], message: "Enter the store's GSTIN, or choose Unregistered" });
    }
    if (d.gstScheme !== 'UNREGISTERED' && d.gstin && d.stateCode && !d.gstin.startsWith(d.stateCode)) {
      ctx.addIssue({ code: 'custom', path: ['stateCode'], message: 'State must match the GSTIN state code' });
    }
  });
export type StoreDetailsForm = z.infer<typeof storeDetailsSchema>;

/** The organization: the business, its legal identity and invoice terms. */
export const organizationSchema = z.object({
  name: z.string().trim().min(2, 'Enter the business name').max(200),
  legalName: optionalText(200),
  pan: z.string().trim().toUpperCase().regex(/^$|^[A-Z]{5}[0-9]{4}[A-Z]$/, 'Enter a valid PAN').optional(),
  businessType: z.enum(['PROPRIETORSHIP', 'PARTNERSHIP', 'LLP', 'PRIVATE_LIMITED', 'PUBLIC_LIMITED', 'TRUST', 'OTHER']),
  email: z.string().trim().email('Enter a valid email').optional().or(z.literal('')),
  phone: z.string().trim().regex(/^$|^[+0-9 -]{7,20}$/, 'Enter a valid phone number').optional(),
  website: optionalText(200),
  addressLine1: optionalText(200),
  addressLine2: optionalText(200),
  city: optionalText(100),
  stateCode,
  pincode,
  invoiceTerms: optionalText(2000),
});
export type OrganizationForm = z.infer<typeof organizationSchema>;

export const BUSINESS_TYPES = [
  { value: 'PROPRIETORSHIP', label: 'Proprietorship' },
  { value: 'PARTNERSHIP', label: 'Partnership' },
  { value: 'LLP', label: 'LLP' },
  { value: 'PRIVATE_LIMITED', label: 'Private limited' },
  { value: 'PUBLIC_LIMITED', label: 'Public limited' },
  { value: 'TRUST', label: 'Trust' },
  { value: 'OTHER', label: 'Other' },
];

export const STORE_TYPES = [
  { value: 'RETAIL', label: 'Retail pharmacy' },
  { value: 'WHOLESALE', label: 'Wholesale' },
];

/** GST scheme of a store: decides whether its bills charge GST and how they are titled. */
export const GST_SCHEMES = [
  { value: 'REGULAR', label: 'Regular (tax invoice)' },
  { value: 'COMPOSITION', label: 'Composition (bill of supply, no GST)' },
  { value: 'UNREGISTERED', label: 'Unregistered (no GSTIN, no GST)' },
];

export function gstSchemeLabel(scheme: string | null | undefined): string {
  return scheme === 'COMPOSITION' ? 'Composition' : scheme === 'UNREGISTERED' ? 'Unregistered' : 'Regular';
}

/** Removes empty strings so optional fields are sent as absent. */
export function compact<T extends Record<string, unknown>>(values: T): T {
  const result: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(values)) {
    if (v !== '' && v !== undefined) result[k] = v;
  }
  return result as T;
}
