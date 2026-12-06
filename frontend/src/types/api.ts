/** Envelope returned by every backend endpoint. */
export interface ApiEnvelope<T> {
  success: boolean;
  data?: T;
  error?: ApiErrorBody;
  timestamp: string;
}

export interface ApiErrorBody {
  code: string;
  message: string;
  fieldErrors?: { field: string; message: string }[];
  requestId?: string;
}

export interface OrganizationMembership {
  id: string;
  name: string;
  owner: boolean;
}

export interface Me {
  userId: string;
  email: string;
  fullName: string | null;
  mobile: string | null;
  platformAdmin: boolean;
  organizations: OrganizationMembership[];
}

export interface SessionStatus {
  authenticated: boolean;
  userId: string;
  createdAt: string;
  lastAccessedAt: string;
  expiresAt: string;
  maxInactiveSeconds: number;
}

export interface StoreNode {
  id: string;
  code: string;
  name: string;
  city: string | null;
  stateCode: string | null;
  status: string;
}

export interface OrgNode {
  id: string;
  name: string;
  owner: boolean;
  /** the user has an organization-level role, so "All stores" can be selected */
  canViewAllStores: boolean;
  stores: StoreNode[];
}

export interface EffectivePermissions {
  organizationId: string;
  storeId: string | null;
  level: 'ORGANIZATION' | 'STORE';
  permissions: string[];
}

/** One GSTIN of the organization (one per state, all under the organization's PAN). */
export interface GstRegistration {
  id: string;
  gstin: string;
  stateCode: string;
  legalName: string | null;
  tradeName: string | null;
  registrationType: string;
  effectiveFrom: string | null;
  effectiveTo: string | null;
  primary: boolean;
  status: string;
  storesUsing: number;
}

export interface Store {
  id: string;
  organizationId: string;
  gstRegistrationId: string | null;
  gstin: string | null;
  code: string;
  name: string;
  storeType: string;
  drugLicenseNumber: string | null;
  phone: string | null;
  email: string | null;
  addressLine1: string | null;
  addressLine2: string | null;
  city: string | null;
  district: string | null;
  stateCode: string | null;
  pincode: string | null;
  status: string;
  version: number;
  createdAt: string;
}

export interface StoreDetailsInput {
  name: string;
  code?: string;
  storeType?: string;
  gstRegistrationId?: string | null;
  drugLicenseNumber?: string;
  phone?: string;
  email?: string;
  addressLine1?: string;
  addressLine2?: string;
  city?: string;
  district?: string;
  stateCode?: string;
  pincode?: string;
}

/** The organization is the business: profile, legal identity (PAN) and invoice terms. */
export interface Organization {
  id: string;
  name: string;
  legalName: string | null;
  pan: string | null;
  businessType: string;
  status: string;
  ownerUserId: string;
  version: number;
  createdAt: string;
  email: string | null;
  phone: string | null;
  website: string | null;
  addressLine1: string | null;
  addressLine2: string | null;
  city: string | null;
  stateCode: string | null;
  pincode: string | null;
  invoiceTerms: string | null;
}

export interface ModuleInfo {
  code: string;
  name: string;
  description: string | null;
  enabled: boolean;
  /** false = planned module that cannot be enabled yet */
  available: boolean;
  core: boolean;
  /** included in the tenant's subscription plan */
  inPlan: boolean;
}

export interface StoreSettings {
  storeId: string;
  receiptHeader: string | null;
  receiptFooter: string | null;
  pharmacistName: string | null;
  pharmacistRegistrationNumber: string | null;
  version: number;
}

export type ConfigScope = 'PLATFORM' | 'ORGANIZATION' | 'STORE' | 'USER';

export interface EffectiveConfig {
  key: string;
  moduleCode: string;
  category: string;
  name: string;
  description: string | null;
  dataType: 'STRING' | 'INTEGER' | 'DECIMAL' | 'BOOLEAN' | 'ENUM' | 'JSON';
  allowedValues: string[] | null;
  minValue: number | null;
  maxValue: number | null;
  allowedScopes: ConfigScope[];
  userOverridable: boolean;
  sensitive: boolean;
  defaultValue: unknown;
  value: unknown;
  source: ConfigScope | null;
  sourceId: string | null;
}

/** A setting as seen at one explicit level of the configuration administration. */
export interface ConfigAdminItem extends EffectiveConfig {
  settableHere: boolean;
  overriddenHere: boolean;
  /** version of the override at this level; null = no override (send -1 as expectedVersion) */
  version: number | null;
  canEdit: boolean;
}

export interface ConfigScopeView {
  scope: ConfigScope;
  scopeId: string | null;
  scopeName: string | null;
  items: ConfigAdminItem[];
}

export interface ConfigChainLevel {
  scope: ConfigScope;
  scopeId: string | null;
  scopeName: string | null;
  allowed: boolean;
  value: unknown;
  updatedAt: string | null;
  updatedBy: string | null;
  winner: boolean;
}

export interface ConfigChain {
  key: string;
  name: string;
  defaultValue: unknown;
  effectiveValue: unknown;
  winner: ConfigScope | null;
  levels: ConfigChainLevel[];
}

export interface ConfigHistoryEntry {
  id: string;
  at: string;
  action: 'CONFIG_SET' | 'CONFIG_REMOVE';
  key: string;
  settingName: string | null;
  scope: ConfigScope;
  scopeId: string | null;
  scopeName: string | null;
  before: unknown;
  after: unknown;
  actorName: string | null;
}

export type SubscriptionState = 'ACTIVE' | 'ENDED' | 'NONE';

export interface SubscriptionLimits {
  maxStores: number | null;
  maxUsers: number | null;
  storageLimitMb: number | null;
}

/** For an ended subscription the last period is described; without any period plan fields are null. */
export interface SubscriptionSummary {
  planCode: string | null;
  planName: string | null;
  status: string;
  startsAt: string | null;
  /** exclusive: the period's last day is the day before */
  endsAt: string | null;
  limits: SubscriptionLimits | null;
  storesUsed: number;
  usersUsed: number;
  state: SubscriptionState;
  readOnly: boolean;
}

export interface SubscriptionBanner {
  state: SubscriptionState;
  planName: string | null;
  endsAt: string | null;
  daysLeft: number | null;
  readOnly: boolean;
  endingSoon: boolean;
}

export interface AccountSetupPreview {
  email: string;
  fullName: string | null;
  tenantName: string | null;
}

// ---------------------------------------------------------------- platform console

export interface TenantRow {
  id: string;
  code: string;
  name: string;
  status: string;
  createdAt: string;
  planName: string | null;
  subscriptionState: SubscriptionState;
  endsAt: string | null;
  daysLeft: number | null;
  organizations: number;
  stores: number;
  users: number;
  ownerEmail: string | null;
}

export interface TenantOwner {
  userId: string;
  email: string;
  fullName: string | null;
  status: string;
}

export interface TenantOrganization {
  id: string;
  name: string;
  legalName: string | null;
  pan: string | null;
  status: string;
  gstRegistrations: number;
  stores: number;
  members: number;
  owner: TenantOwner;
}

export interface SubscriptionPeriod {
  id: string;
  planId: string;
  planCode: string;
  planName: string;
  status: string;
  startsAt: string;
  endsAt: string | null;
  notes: string | null;
  limits: SubscriptionLimits;
  overrides: SubscriptionLimits;
  current: boolean;
  createdAt: string;
}

export interface SubscriptionPayment {
  id: string;
  periodId: string;
  amount: number;
  currencyCode: string;
  paidOn: string;
  method: string;
  reference: string | null;
  notes: string | null;
  recordedBy: string;
  createdAt: string;
}

export interface TenantDetail {
  id: string;
  code: string;
  name: string;
  status: string;
  createdAt: string;
  subscription: SubscriptionSummary;
  periods: SubscriptionPeriod[];
  payments: SubscriptionPayment[];
  organizations: TenantOrganization[];
}

export interface PaymentInput {
  amount: number;
  paidOn: string;
  method: string;
  reference?: string;
  notes?: string;
}

export interface Plan {
  id: string;
  code: string;
  name: string;
  description: string | null;
  maxStores: number | null;
  maxUsers: number | null;
  storageLimitMb: number | null;
  price: number;
  currencyCode: string;
  billingPeriod: string;
  active: boolean;
  modules: string[];
  tenantsUsing: number;
  version: number;
}

export interface ModuleOption {
  code: string;
  name: string;
  core: boolean;
  available: boolean;
}

export interface PlatformUserRow {
  id: string;
  email: string;
  fullName: string | null;
  status: string;
  platformAdmin: boolean;
  lastLoginAt: string | null;
  createdAt: string;
  memberships: number;
}

export interface PlatformUserDetail {
  id: string;
  email: string;
  fullName: string | null;
  mobile: string | null;
  status: string;
  platformAdmin: boolean;
  lastLoginAt: string | null;
  createdAt: string;
  memberships: { tenantId: string; tenantName: string; organizationId: string; organizationName: string; status: string; owner: boolean }[];
  sessions: SessionInfo[];
}

export interface AuditRow {
  id: string;
  createdAt: string;
  tenantId: string | null;
  tenantName: string | null;
  organizationName: string | null;
  actorEmail: string | null;
  category: string;
  action: string;
  entityType: string | null;
  outcome: string;
  details: unknown;
  ipAddress: string | null;
}

export interface LoginRow {
  id: string;
  createdAt: string;
  email: string | null;
  eventType: string;
  failureReason: string | null;
  ipAddress: string | null;
  userAgent: string | null;
}

export interface PlatformDashboard {
  tenantsActive: number;
  tenantsSuspended: number;
  subscriptionsActive: number;
  subscriptionsEnded: number;
  subscriptionsNone: number;
  expiringIn7Days: number;
  expiringIn30Days: number;
  stores: number;
  users: number;
  newTenantsThisMonth: number;
  paymentsThisMonth: number;
  paymentsByMonth: { month: string; amount: number }[];
  expiring: { tenantId: string; tenantName: string; planName: string; endsAt: string; daysLeft: number }[];
  failedEmails: number;
}

export type EmailStatus = 'PENDING' | 'SENDING' | 'SENT' | 'FAILED' | 'CANCELLED';

export interface EmailRow {
  id: string;
  recipient: string;
  subject: string;
  status: EmailStatus;
  attempts: number;
  lastError: string | null;
  nextAttemptAt: string;
  createdAt: string;
  sentAt: string | null;
}

export interface EmailTransportStatus {
  transport: 'smtp' | 'log';
  host: string | null;
  from: string | null;
  maxAttempts: number;
  retentionDays: number;
  counts: Partial<Record<EmailStatus, number>>;
}

export interface DashboardStoreRow {
  id: string;
  code: string;
  name: string;
  city: string | null;
  stateCode: string | null;
  gstin: string | null;
  status: string;
}

export interface OwnerDashboard {
  scope: { level: string; organizationId: string; storeId: string | null };
  kpis: {
    stores: number;
    activeStores: number;
    gstRegistrations: number;
    members: number;
  };
  storesByState: { stateCode: string; stores: number }[];
  stores: DashboardStoreRow[];
  modules: ModuleInfo[];
  subscription: SubscriptionSummary | null;
  recentActivity: {
    id: string;
    action: string;
    entityType: string | null;
    actorName: string | null;
    storeName: string | null;
    createdAt: string;
  }[];
}

export interface OnboardingStatus {
  organizationId: string;
  gstRegistrations: number;
  stores: number;
  steps: { key: string; label: string; done: boolean }[];
  complete: boolean;
}

export interface NotificationItem {
  id: string;
  type: string;
  severity: string;
  title: string;
  message: string | null;
  link: string | null;
  readAt: string | null;
  createdAt: string;
}

export interface NotificationList {
  items: NotificationItem[];
  unreadCount: number;
}

// ---------------------------------------------------------------- Phase 2: users, roles, invitations

export type ScopeType = 'ORGANIZATION' | 'STORE';

export interface PageResult<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface RoleBadge {
  scopeType: ScopeType;
  scopeName: string;
  roleName: string;
}

export interface Member {
  userId: string;
  email: string;
  fullName: string | null;
  mobile: string | null;
  status: 'ACTIVE' | 'SUSPENDED' | 'REMOVED' | 'INVITED';
  owner: boolean;
  joinedAt: string | null;
  lastLoginAt: string | null;
  roles: RoleBadge[];
}

export interface RoleAssignment {
  id: string;
  scopeType: ScopeType;
  scopeId: string | null;
  storeId: string | null;
  scopeName: string;
  roleId: string;
  roleCode: string;
  roleName: string;
  roleStatus: string;
}

export interface MemberDetail {
  member: Member;
  assignments: RoleAssignment[];
  /** The current user may change this member (UI hint; the API re-checks). */
  manageable: boolean;
}

export interface Permission {
  code: string;
  name: string;
  description: string | null;
  category: string;
}

/** A built-in role (roles are fixed in this release). */
export interface Role {
  id: string;
  code: string;
  name: string;
  description: string | null;
  scopeLevel: ScopeType;
  permissions: Permission[];
}

export interface Invitation {
  id: string;
  email: string;
  fullName: string | null;
  roleId: string;
  roleName: string;
  scopeType: ScopeType;
  scopeId: string | null;
  scopeName: string;
  status: 'PENDING' | 'ACCEPTED' | 'CANCELLED' | 'EXPIRED';
  expiresAt: string;
  invitedByName: string;
  createdAt: string;
  acceptedAt: string | null;
}

export interface InvitationPreview {
  email: string;
  fullName: string | null;
  organizationName: string;
  inviterName: string;
  roleName: string;
  scopeType: ScopeType;
  scopeName: string;
  existingAccount: boolean;
  expiresAt: string;
}

export interface SessionInfo {
  handle: string;
  createdAt: string;
  lastAccessedAt: string;
  expiresAt: string;
  ipAddress: string | null;
  userAgent: string | null;
  current: boolean;
}

// ------------------------------------------------------------ pharmacy master data (Phase 4)

export type MasterStatus = 'ACTIVE' | 'INACTIVE';

export interface Unit { id: string; code: string; name: string; status: MasterStatus; version: number }

export type TaxType = 'TAXABLE' | 'NIL_RATED' | 'EXEMPT' | 'NON_GST';

export interface TaxCategory {
  id: string; code: string; name: string; taxType: TaxType; gstRate: number; cgstRate: number; sgstRate: number;
  igstRate: number; cessRate: number; status: MasterStatus; version: number;
}

export interface ProductCategory {
  id: string; parentId: string | null; parentName: string | null; name: string; status: MasterStatus; version: number;
}

export interface Manufacturer { id: string; name: string; shortName: string | null; status: MasterStatus; version: number }

export interface Barcode { id: string; barcode: string; barcodeType: string; primary: boolean; createdAt: string }

/** The selected store's view of a product. */
export interface StoreValues {
  storeId: string; sellingPrice: number; priceOverridden: boolean; activeInStore: boolean; sellable: boolean;
  minStock: number | null; reorderLevel: number | null; reorderQuantity: number | null; shelfLocation: string | null;
}

export interface Product {
  id: string; code: string; name: string; genericName: string | null; composition: string | null;
  manufacturerId: string | null; manufacturerName: string | null; categoryId: string | null; categoryName: string | null;
  productType: string; dosageForm: string | null; strength: string | null;
  packUnitId: string; packUnitCode: string; baseUnitId: string; baseUnitCode: string; unitsPerPack: number;
  allowLooseSale: boolean; hsnCode: string; taxCategoryId: string; taxCategoryName: string; gstRate: number;
  mrp: number; purchasePrice: number | null; sellingPrice: number; ptr: number | null; pts: number | null;
  schedule: string; prescriptionRequired: boolean; status: MasterStatus; barcodes: Barcode[];
  store: StoreValues | null; version: number; createdAt: string; updatedAt: string;
}

export interface ProductListItem {
  id: string; code: string; name: string; strength: string | null; genericName: string | null;
  manufacturerName: string | null; categoryName: string | null; packUnitCode: string; unitsPerPack: number;
  mrp: number; sellingPrice: number; price: number; priceOverridden: boolean; gstRate: number; schedule: string;
  prescriptionRequired: boolean; primaryBarcode: string | null; status: MasterStatus; sellable: boolean;
}

export interface SimilarProduct { id: string; code: string; name: string; strength: string | null; manufacturerName: string | null; status: string }

/** Result of a product import preview (dryRun) or import; the import is all or nothing. */
export interface ProductImportRowError { row: number; column: string | null; message: string }
export interface ProductImportResult {
  totalRows: number; validRows: number; createdCount: number; imported: boolean; errors: ProductImportRowError[];
}

export interface StoreProductSetting {
  storeId: string; storeCode: string; storeName: string; overridden: boolean; sellingPrice: number | null;
  effectivePrice: number; minStock: number | null; reorderLevel: number | null; reorderQuantity: number | null;
  active: boolean; shelfLocation: string | null; version: number | null; canManage: boolean;
}

export interface ProductHistoryEntry {
  id: string; action: string; actorName: string | null; storeId: string | null; storeName: string | null; at: string;
  before: Record<string, unknown> | null; after: Record<string, unknown> | null; details: Record<string, unknown> | null;
}

export type CustomerType = 'RETAIL' | 'BUSINESS' | 'INSTITUTION';

interface PartyFields {
  id: string; code: string; name: string; mobile: string | null; email: string | null; gstin: string | null;
  drugLicenseNo: string | null; addressLine1: string | null; addressLine2: string | null; city: string | null;
  stateCode: string | null; pincode: string | null; creditDays: number; openingBalance: number; status: MasterStatus;
  version: number; createdAt: string;
}

export interface Customer extends PartyFields { customerType: CustomerType; creditLimit: number }

export interface Supplier extends PartyFields { contactPerson: string | null; phone: string | null; pan: string | null }
