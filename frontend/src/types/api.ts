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
  warehouseEnabled: boolean;
  status: string;
}

export interface CompanyNode {
  id: string;
  name: string;
  status: string;
  fullAccess: boolean;
  stores: StoreNode[];
}

export interface OrgNode {
  id: string;
  name: string;
  owner: boolean;
  canViewAllStores: boolean;
  companies: CompanyNode[];
}

export interface EffectivePermissions {
  organizationId: string;
  companyId: string | null;
  storeId: string | null;
  level: 'ORGANIZATION' | 'COMPANY' | 'STORE';
  permissions: string[];
}

export interface Company {
  id: string;
  organizationId: string;
  name: string;
  legalName: string | null;
  pan: string | null;
  businessType: string;
  status: string;
  version: number;
  createdAt: string;
}

export interface GstRegistration {
  id: string;
  companyId: string;
  gstin: string;
  stateCode: string;
  legalName: string | null;
  tradeName: string | null;
  registrationType: string;
  effectiveFrom: string | null;
  effectiveTo: string | null;
  primary: boolean;
  status: string;
}

export interface Store {
  id: string;
  organizationId: string;
  companyId: string;
  companyName: string;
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
  warehouseEnabled: boolean;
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
  warehouseEnabled: boolean;
}

export interface Warehouse {
  id: string;
  storeId: string;
  code: string;
  name: string;
  addressLine1: string | null;
  city: string | null;
  defaultWarehouse: boolean;
  status: string;
}

export interface Branch {
  id: string;
  storeId: string;
  code: string;
  name: string;
  addressLine1: string | null;
  city: string | null;
  stateCode: string | null;
  pincode: string | null;
  status: string;
}

export interface Organization {
  id: string;
  name: string;
  status: string;
  ownerUserId: string;
  version: number;
  createdAt: string;
  displayName: string | null;
  email: string | null;
  phone: string | null;
  website: string | null;
  addressLine1: string | null;
  addressLine2: string | null;
  city: string | null;
  stateCode: string | null;
  pincode: string | null;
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

export interface FeatureInfo {
  code: string;
  moduleCode: string;
  name: string;
  description: string | null;
  enabled: boolean;
  defaultEnabled: boolean;
  /** set explicitly by the organization (false = default applies) */
  overridden: boolean;
  moduleEnabled: boolean;
}

export interface StoreSettings {
  storeId: string;
  receiptHeader: string | null;
  receiptFooter: string | null;
  pharmacistName: string | null;
  pharmacistRegistrationNumber: string | null;
  version: number;
}

export interface CompanySettings {
  companyId: string;
  email: string | null;
  phone: string | null;
  addressLine1: string | null;
  addressLine2: string | null;
  city: string | null;
  stateCode: string | null;
  pincode: string | null;
  invoiceTerms: string | null;
  version: number;
}

export type ConfigScope = 'PLATFORM' | 'ORGANIZATION' | 'COMPANY' | 'STORE' | 'USER';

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
  maxOrganizations: number | null;
  maxCompanies: number | null;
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
  organizationsUsed: number;
  companiesUsed: number;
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
  status: string;
  companies: number;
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
  maxOrganizations: number | null;
  maxCompanies: number | null;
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
  organizations: number;
  stores: number;
  users: number;
  newTenantsThisMonth: number;
  paymentsThisMonth: number;
  paymentsByMonth: { month: string; amount: number }[];
  expiring: { tenantId: string; tenantName: string; planName: string; endsAt: string; daysLeft: number }[];
}

export interface DashboardStoreRow {
  id: string;
  code: string;
  name: string;
  companyId: string;
  companyName: string;
  city: string | null;
  stateCode: string | null;
  gstin: string | null;
  warehouseEnabled: boolean;
  status: string;
  branches: number;
}

export interface OwnerDashboard {
  scope: { level: string; organizationId: string; companyId: string | null; storeId: string | null };
  kpis: {
    companies: number;
    stores: number;
    activeStores: number;
    warehouseEnabledStores: number;
    branches: number;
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
  companies: number;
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

export type ScopeType = 'ORGANIZATION' | 'COMPANY' | 'STORE';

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
  companyId: string | null;
  storeId: string | null;
  scopeName: string;
  roleId: string;
  roleCode: string;
  roleName: string;
  roleSystem: boolean;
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
  moduleCode: string;
  category: string;
  /** Narrowest role level the permission can be granted at. */
  scopeLevel: ScopeType;
}

export interface Role {
  id: string;
  code: string;
  name: string;
  description: string | null;
  scopeLevel: ScopeType;
  system: boolean;
  status: 'ACTIVE' | 'INACTIVE';
  permissions: string[];
  assignedMembers: number;
  version: number;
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
