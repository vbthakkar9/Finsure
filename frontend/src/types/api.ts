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
  enabled: boolean;
  available: boolean;
  core: boolean;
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

export interface SubscriptionSummary {
  planCode: string;
  planName: string;
  status: string;
  startsAt: string;
  endsAt: string | null;
  limits: {
    maxOrganizations: number | null;
    maxCompanies: number | null;
    maxStores: number | null;
    maxUsers: number | null;
    storageLimitMb: number | null;
  };
  organizationsUsed: number;
  companiesUsed: number;
  storesUsed: number;
  usersUsed: number;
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
