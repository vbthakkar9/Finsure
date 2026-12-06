import { api, http } from './client';
import { errorFromBlob, fileNameFrom, saveBlob } from './reports';
import type {
  AccountSetupPreview,
  AuditRow,
  LoginRow,
  ModuleOption,
  PaymentInput,
  Plan,
  PlatformDashboard,
  EmailRow,
  EmailTransportStatus,
  PlatformUserDetail,
  ProductImportResult,
  PlatformUserRow,
  SubscriptionBanner,
  SubscriptionLimits,
  TenantDetail,
  TenantRow,
  ConfigChain,
  ConfigHistoryEntry,
  ConfigScope,
  ConfigScopeView,
  StoreSettings,
  EffectiveConfig,
  EffectivePermissions,
  GstRegistration,
  Me,
  ModuleInfo,
  NotificationList,
  OnboardingStatus,
  Organization,
  OrgNode,
  OwnerDashboard,
  SessionStatus,
  Store,
  StoreDetailsInput,
  Invitation,
  InvitationPreview,
  Member,
  MemberDetail,
  PageResult,
  Role,
  RoleAssignment,
  ScopeType,
  SessionInfo,
  Unit,
  TaxCategory,
  ProductCategory,
  Manufacturer,
  Product,
  ProductListItem,
  SimilarProduct,
  Barcode,
  StoreProductSetting,
  ProductHistoryEntry,
  Customer,
  Supplier,
} from '@/types/api';

export const authApi = {
  login: (email: string, password: string) => api.post<Me>('/auth/login', { email, password }),
  accountSetupPreview: (token: string) => api.post<AccountSetupPreview>('/auth/account-setup/preview', { token }),
  completeAccountSetup: (body: { token: string; fullName?: string; password: string }) =>
    api.post<Me>('/auth/account-setup/complete', body),
  logout: () => api.post<void>('/auth/logout'),
  me: () => api.get<Me>('/auth/me'),
  session: () => api.get<SessionStatus>('/auth/session'),
  forgotPassword: (email: string) => api.post<void>('/auth/forgot-password', { email }),
  resetPassword: (token: string, newPassword: string) => api.post<void>('/auth/reset-password', { token, newPassword }),
};

export const meApi = {
  context: () => api.get<OrgNode[]>('/me/context'),
  permissions: () => api.get<EffectivePermissions>('/me/permissions'),
  preferences: () => api.get<EffectiveConfig[]>('/me/preferences'),
  subscription: () => api.get<SubscriptionBanner>('/me/subscription'),
  /** A blank store header = organization level, regardless of the selected context. */
  organizationPermissions: () => api.get<EffectivePermissions>('/me/permissions', { headers: { 'X-Store-Id': '' } }),
  storePermissions: (storeId: string) => api.get<EffectivePermissions>('/me/permissions', { headers: { 'X-Store-Id': storeId } }),
};

export const organizationApi = {
  get: (id: string) => api.get<Organization>(`/organizations/${id}`),
  update: (id: string, body: OrganizationInput) => api.put<Organization>(`/organizations/${id}`, body),
  modules: (id: string) => api.get<ModuleInfo[]>(`/organizations/${id}/modules`),
  gstRegistrations: (id: string) => api.get<GstRegistration[]>(`/organizations/${id}/gst-registrations`),
  addGstRegistration: (id: string, body: GstRegistrationInput) =>
    api.post<GstRegistration>(`/organizations/${id}/gst-registrations`, body),
  makePrimary: (id: string, registrationId: string) =>
    api.post<GstRegistration>(`/organizations/${id}/gst-registrations/${registrationId}/make-primary`),
};

export type OrganizationInput = Omit<Organization, 'id' | 'status' | 'ownerUserId' | 'createdAt'>;

export interface GstRegistrationInput {
  gstin: string;
  legalName?: string;
  tradeName?: string;
  registrationType?: string;
  primary: boolean;
}

export const storeApi = {
  list: () => api.get<Store[]>('/stores'),
  get: (id: string) => api.get<Store>(`/stores/${id}`),
  create: (store: StoreDetailsInput) => api.post<Store>('/stores', store),
  update: (id: string, store: StoreDetailsInput, status: string, version: number) =>
    api.put<Store>(`/stores/${id}`, { store, status, version }),
};

export const onboardingApi = {
  status: () => api.get<OnboardingStatus>('/onboarding/status'),
  addStores: (stores: StoreDetailsInput[]) => api.post<{ stores: Store[] }>('/onboarding/stores', { stores }),
};

export const dashboardApi = {
  owner: () => api.get<OwnerDashboard>('/dashboard/owner'),
};

const configPath = (scope: ConfigScope, scopeId: string | null, key: string) =>
  `/configurations/${scope}/${scope === 'PLATFORM' ? 'platform' : scopeId}/${encodeURIComponent(key)}`;
const scopeParams = (scope: ConfigScope, scopeId: string | null) =>
  scope === 'PLATFORM' ? { scope } : { scope, scopeId: scopeId ?? '' };

export const configApi = {
  effective: () => api.get<EffectiveConfig[]>('/configurations/effective'),
  /** expectedVersion: version of the override at this level as read, -1 when none existed. */
  set: (scope: ConfigScope, scopeId: string | null, key: string, value: unknown, expectedVersion?: number) =>
    api.put(configPath(scope, scopeId, key), { value, expectedVersion }),
  remove: (scope: ConfigScope, scopeId: string | null, key: string, expectedVersion?: number) =>
    api.delete(configPath(scope, scopeId, key), { params: expectedVersion != null ? { expectedVersion } : undefined }),
  view: (scope: ConfigScope, scopeId: string | null) =>
    api.get<ConfigScopeView>('/configurations/view', { params: scopeParams(scope, scopeId) }),
  chain: (scope: ConfigScope, scopeId: string | null, key: string) =>
    api.get<ConfigChain>(`/configurations/keys/${encodeURIComponent(key)}/chain`, { params: scopeParams(scope, scopeId) }),
  history: (scope: ConfigScope, scopeId: string | null, key?: string) =>
    api.get<ConfigHistoryEntry[]>('/configurations/history', { params: { ...scopeParams(scope, scopeId), key } }),
};

export const moduleApi = {
  list: (orgId: string) => api.get<ModuleInfo[]>(`/organizations/${orgId}/modules`),
  set: (orgId: string, code: string, enabled: boolean) => api.put<ModuleInfo>(`/organizations/${orgId}/modules/${code}`, { enabled }),
};

export const profileSettingsApi = {
  store: (storeId: string) => api.get<StoreSettings>(`/stores/${storeId}/settings`),
  updateStore: (storeId: string, body: Omit<StoreSettings, 'storeId'>) => api.put<StoreSettings>(`/stores/${storeId}/settings`, body),
};

export const notificationApi = {
  list: () => api.get<NotificationList>('/notifications', { params: { limit: 20 } }),
  markRead: (id: string) => api.post<void>(`/notifications/${id}/read`),
  markAllRead: () => api.post<void>('/notifications/read-all'),
};

// ---------------------------------------------------------------- Phase 2

export interface MemberQuery {
  status?: string;
  q?: string;
  roleId?: string;
  storeId?: string;
  page?: number;
  size?: number;
}

export interface InviteInput {
  email: string;
  fullName?: string;
  roleId: string;
  scopeType: ScopeType;
  scopeId?: string | null;
}

export const memberApi = {
  list: (query: MemberQuery) => api.get<PageResult<Member>>('/users', { params: query }),
  get: (userId: string) => api.get<MemberDetail>(`/users/${userId}`),
  suspend: (userId: string) => api.post<MemberDetail>(`/users/${userId}/suspend`),
  reactivate: (userId: string) => api.post<MemberDetail>(`/users/${userId}/reactivate`),
  remove: (userId: string) => api.delete<void>(`/users/${userId}`),
  assignRole: (userId: string, body: { roleId: string; scopeType: ScopeType; scopeId?: string | null }) =>
    api.post<MemberDetail>(`/users/${userId}/roles`, body),
  revokeRole: (userId: string, a: RoleAssignment) => api.delete<MemberDetail>(`/users/${userId}/roles/${a.scopeType}/${a.id}`),
  sessions: (userId: string) => api.get<SessionInfo[]>(`/admin/users/${userId}/sessions`),
  revokeSessions: (userId: string) => api.delete<{ revoked: number }>(`/admin/users/${userId}/sessions`),
};

export const invitationApi = {
  list: () => api.get<Invitation[]>('/invitations'),
  create: (input: InviteInput) => api.post<Invitation>('/invitations', input),
  resend: (id: string) => api.post<Invitation>(`/invitations/${id}/resend`),
  cancel: (id: string) => api.delete<void>(`/invitations/${id}`),
  preview: (token: string) => api.post<InvitationPreview>('/invitations/preview', { token }),
  accept: (body: { token: string; fullName?: string; mobile?: string; password: string }) =>
    api.post<Me>('/invitations/accept', body),
};

/** Built-in roles (read-only in this release). */
export const roleApi = {
  list: () => api.get<Role[]>('/roles'),
};

export const profileApi = {
  update: (body: { fullName: string; mobile?: string }) => api.put<void>('/me/profile', body),
  changePassword: (currentPassword: string, newPassword: string) =>
    api.post<{ sessionsEnded: number }>('/me/change-password', { currentPassword, newPassword }),
  sessions: () => api.get<SessionInfo[]>('/auth/sessions'),
  revokeSession: (handle: string) => api.delete<void>(`/auth/sessions/${handle}`),
};

// ---------------------------------------------------------------- platform console (platform administrators)

export interface CreateTenantInput {
  businessName: string;
  ownerEmail: string;
  ownerFullName: string;
  ownerMobile?: string;
  legalName?: string;
  gstin?: string;
  drugLicenseNumber?: string;
  storeName?: string;
  storeCity?: string;
  storeStateCode?: string;
  storePincode?: string;
  planId: string;
  startDate: string;
  endDate: string;
  notes?: string;
  payment?: PaymentInput;
}

export interface RenewInput {
  planId: string;
  startDate?: string | null;
  endDate: string;
  notes?: string;
  payment?: PaymentInput;
}

export interface PlanInput {
  code?: string;
  name: string;
  description?: string;
  maxStores: number | null;
  maxUsers: number | null;
  storageLimitMb: number | null;
  price: number;
  billingPeriod: string;
  modules: string[];
  active: boolean;
  version?: number;
}

export interface TenantQuery {
  q?: string;
  status?: string;
  state?: string;
  expiringWithinDays?: number;
  page?: number;
  size?: number;
}

export const platformApi = {
  dashboard: () => api.get<PlatformDashboard>('/platform/dashboard'),
  emailStatus: () => api.get<EmailTransportStatus>('/platform/emails/status'),
  emails: (query: { status?: string; q?: string; page?: number; size?: number }) =>
    api.get<PageResult<EmailRow>>('/platform/emails', { params: query }),
  resendEmail: (id: string) => api.post<EmailRow>(`/platform/emails/${id}/resend`),
  cancelEmail: (id: string) => api.post<EmailRow>(`/platform/emails/${id}/cancel`),
  testEmail: (to: string) => api.post<{ sent: boolean; error: string | null }>('/platform/emails/test', { to }),
  tenants: (query: TenantQuery) => api.get<PageResult<TenantRow>>('/platform/tenants', { params: query }),
  tenant: (id: string) => api.get<TenantDetail>(`/platform/tenants/${id}`),
  createTenant: (input: CreateTenantInput) => api.post<TenantDetail>('/platform/tenants', input),
  renameTenant: (id: string, name: string) => api.put<TenantDetail>(`/platform/tenants/${id}`, { name }),
  suspendTenant: (id: string, reason?: string) => api.post<TenantDetail>(`/platform/tenants/${id}/suspend`, { reason }),
  reactivateTenant: (id: string) => api.post<TenantDetail>(`/platform/tenants/${id}/reactivate`),
  resendOwnerSetup: (id: string, userId: string) => api.post<void>(`/platform/tenants/${id}/owners/${userId}/setup-link`),
  renew: (id: string, input: RenewInput) => api.post<TenantDetail>(`/platform/tenants/${id}/subscriptions`, input),
  recordPayment: (id: string, periodId: string, input: PaymentInput) =>
    api.post<TenantDetail>(`/platform/tenants/${id}/subscriptions/${periodId}/payments`, input),
  setLimits: (id: string, limits: SubscriptionLimits) => api.put<TenantDetail>(`/platform/tenants/${id}/limits`, limits),
  cancel: (id: string, reason?: string) => api.post<TenantDetail>(`/platform/tenants/${id}/subscriptions/cancel`, { reason }),
  plans: () => api.get<Plan[]>('/platform/plans'),
  modules: () => api.get<ModuleOption[]>('/platform/modules'),
  createPlan: (input: PlanInput) => api.post<Plan>('/platform/plans', input),
  updatePlan: (id: string, input: PlanInput) => api.put<Plan>(`/platform/plans/${id}`, input),
  deletePlan: (id: string) => api.delete<void>(`/platform/plans/${id}`),
  users: (query: { q?: string; status?: string; platformAdmin?: boolean; page?: number; size?: number }) =>
    api.get<PageResult<PlatformUserRow>>('/platform/users', { params: query }),
  user: (id: string) => api.get<PlatformUserDetail>(`/platform/users/${id}`),
  lockUser: (id: string, reason?: string) => api.post<PlatformUserDetail>(`/platform/users/${id}/lock`, { reason }),
  unlockUser: (id: string) => api.post<PlatformUserDetail>(`/platform/users/${id}/unlock`),
  sendPasswordReset: (id: string) => api.post<void>(`/platform/users/${id}/password-reset`),
  grantPlatformAdmin: (id: string) => api.post<PlatformUserDetail>(`/platform/users/${id}/platform-admin`),
  revokePlatformAdmin: (id: string) => api.delete<PlatformUserDetail>(`/platform/users/${id}/platform-admin`),
  revokeSessions: (id: string) => api.delete<{ revoked: number }>(`/admin/users/${id}/sessions`),
  audit: (query: { tenantId?: string; category?: string; action?: string; actor?: string; from?: string; to?: string; page?: number; size?: number }) =>
    api.get<PageResult<AuditRow>>('/platform/audit', { params: query }),
  logins: (query: { email?: string; eventType?: string; from?: string; to?: string; page?: number; size?: number }) =>
    api.get<PageResult<LoginRow>>('/platform/logins', { params: query }),
};

// ------------------------------------------------------------ pharmacy master data

export interface UnitInput { code: string; name: string; status?: string; version?: number }
export interface TaxCategoryInput { code: string; name: string; taxType: string; gstRate: number; cessRate?: number; status?: string; version?: number }
export interface CategoryInput { name: string; parentId?: string | null; status?: string; version?: number }
export interface ManufacturerInput { name: string; shortName?: string; status?: string; version?: number }

export const unitApi = {
  list: () => api.get<Unit[]>('/units'),
  create: (input: UnitInput) => api.post<Unit>('/units', input),
  update: (id: string, input: UnitInput) => api.put<Unit>(`/units/${id}`, input),
};

export const taxCategoryApi = {
  list: () => api.get<TaxCategory[]>('/tax-categories'),
  create: (input: TaxCategoryInput) => api.post<TaxCategory>('/tax-categories', input),
  update: (id: string, input: TaxCategoryInput) => api.put<TaxCategory>(`/tax-categories/${id}`, input),
};

export const productCategoryApi = {
  list: () => api.get<ProductCategory[]>('/product-categories'),
  create: (input: CategoryInput) => api.post<ProductCategory>('/product-categories', input),
  update: (id: string, input: CategoryInput) => api.put<ProductCategory>(`/product-categories/${id}`, input),
};

export interface ListQuery { q?: string; status?: string; page?: number; size?: number }

export const manufacturerApi = {
  list: (query: ListQuery) => api.get<PageResult<Manufacturer>>('/manufacturers', { params: query }),
  create: (input: ManufacturerInput) => api.post<Manufacturer>('/manufacturers', input),
  update: (id: string, input: ManufacturerInput) => api.put<Manufacturer>(`/manufacturers/${id}`, input),
};

export interface ProductQuery extends ListQuery { categoryId?: string; manufacturerId?: string; schedule?: string }

export interface ProductInput {
  code?: string; name: string; genericName?: string; composition?: string; manufacturerId?: string; categoryId?: string;
  productType: string; dosageForm?: string; strength?: string; packUnitId: string; baseUnitId: string; unitsPerPack: number;
  allowLooseSale: boolean; hsnCode: string; taxCategoryId: string; mrp: number; purchasePrice?: number; sellingPrice: number;
  ptr?: number; pts?: number; schedule: string; prescriptionRequired: boolean; status?: string; barcode?: string; version?: number;
}

export interface StoreSettingInput {
  sellingPrice: number | null; minStock: number | null; reorderLevel: number | null; reorderQuantity: number | null;
  active: boolean; shelfLocation?: string; version: number | null;
}

export const productApi = {
  list: (query: ProductQuery) => api.get<PageResult<ProductListItem>>('/products', { params: query }),
  get: (id: string) => api.get<Product>(`/products/${id}`),
  create: (input: ProductInput) => api.post<Product>('/products', input),
  update: (id: string, input: ProductInput) => api.put<Product>(`/products/${id}`, input),
  similar: (name: string, excludeId?: string) => api.get<SimilarProduct[]>('/products/similar', { params: { name, excludeId } }),
  lookup: (barcode: string) => api.get<Product>('/products/lookup', { params: { barcode } }),
  history: (id: string, page = 0, size = 25) =>
    api.get<PageResult<ProductHistoryEntry>>(`/products/${id}/history`, { params: { page, size } }),
  addBarcode: (id: string, barcode: string) => api.post<Barcode[]>(`/products/${id}/barcodes`, { barcode }),
  generateBarcode: (id: string) => api.post<Barcode[]>(`/products/${id}/barcodes/generate`, {}),
  makePrimaryBarcode: (id: string, barcodeId: string) =>
    api.post<Barcode[]>(`/products/${id}/barcodes/${barcodeId}/make-primary`, {}),
  removeBarcode: (id: string, barcodeId: string) => api.delete<Barcode[]>(`/products/${id}/barcodes/${barcodeId}`),
  storeSettings: (id: string) => api.get<StoreProductSetting[]>(`/products/${id}/store-settings`),
  saveStoreSetting: (id: string, storeId: string, input: StoreSettingInput) =>
    api.put<StoreProductSetting>(`/products/${id}/store-settings/${storeId}`, input),
  resetStoreSetting: (id: string, storeId: string) =>
    api.delete<StoreProductSetting>(`/products/${id}/store-settings/${storeId}`),
  /** Uploads an Excel sheet: a preview (dryRun) or the all-or-nothing import. */
  importFile: (file: File, dryRun: boolean) => {
    const form = new FormData();
    form.append('file', file);
    return api.post<ProductImportResult>('/products/import', form, {
      params: { dryRun },
      headers: { 'Content-Type': 'multipart/form-data' },
    });
  },
  downloadImportTemplate: async () => {
    const res = await http.get('/products/import/template', { responseType: 'blob', validateStatus: () => true });
    if (res.status !== 200) throw await errorFromBlob(res.status, res.data);
    saveBlob(res.data as Blob, fileNameFrom(res.headers['content-disposition'], 'product-import-template.xlsx'));
  },
};

export interface PartyQuery extends ListQuery { type?: string }

export type CustomerInput = Partial<Omit<Customer, 'id' | 'createdAt'>> & { name: string };
export type SupplierInput = Partial<Omit<Supplier, 'id' | 'createdAt'>> & { name: string };

export const customerApi = {
  list: (query: PartyQuery) => api.get<PageResult<Customer>>('/customers', { params: query }),
  get: (id: string) => api.get<Customer>(`/customers/${id}`),
  create: (input: CustomerInput) => api.post<Customer>('/customers', input),
  update: (id: string, input: CustomerInput) => api.put<Customer>(`/customers/${id}`, input),
};

export const supplierApi = {
  list: (query: PartyQuery) => api.get<PageResult<Supplier>>('/suppliers', { params: query }),
  get: (id: string) => api.get<Supplier>(`/suppliers/${id}`),
  create: (input: SupplierInput) => api.post<Supplier>('/suppliers', input),
  update: (id: string, input: SupplierInput) => api.put<Supplier>(`/suppliers/${id}`, input),
};
