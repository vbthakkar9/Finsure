import { api } from './client';
import type {
  Branch,
  Company,
  CompanySettings,
  ConfigChain,
  ConfigHistoryEntry,
  ConfigScope,
  ConfigScopeView,
  FeatureInfo,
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
  Warehouse,
  Invitation,
  InvitationPreview,
  Member,
  MemberDetail,
  PageResult,
  Permission,
  Role,
  RoleAssignment,
  ScopeType,
  SessionInfo,
} from '@/types/api';

export interface RegisterInput {
  fullName: string;
  email: string;
  password: string;
  mobile?: string;
  businessName: string;
  companyName?: string;
  gstin?: string;
  storeName?: string;
  storeCity?: string;
  storeStateCode?: string;
  storePincode?: string;
  drugLicenseNumber?: string;
}

export interface CreateCompanyInput {
  name: string;
  legalName?: string;
  pan?: string;
  businessType?: string;
  gstin?: string;
  registrationType?: string;
}

export interface OnboardingStoreItem {
  companyId?: string;
  newCompany?: CreateCompanyInput;
  store: StoreDetailsInput;
}

export const authApi = {
  login: (email: string, password: string) => api.post<Me>('/auth/login', { email, password }),
  register: (input: RegisterInput) => api.post<Me>('/auth/register', input),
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
  /** Blank company/store headers = organization level, regardless of the selected context. */
  organizationPermissions: () =>
    api.get<EffectivePermissions>('/me/permissions', { headers: { 'X-Company-Id': '', 'X-Store-Id': '' } }),
  storePermissions: (storeId: string) =>
    api.get<EffectivePermissions>('/me/permissions', { headers: { 'X-Store-Id': storeId, 'X-Company-Id': '' } }),
};

export const organizationApi = {
  get: (id: string) => api.get<Organization>(`/organizations/${id}`),
  update: (id: string, body: Partial<Organization> & { name: string; version: number }) =>
    api.put<Organization>(`/organizations/${id}`, body),
  create: (name: string) => api.post<Organization>('/organizations', { name }),
  modules: (id: string) => api.get<ModuleInfo[]>(`/organizations/${id}/modules`),
};

export const companyApi = {
  list: () => api.get<Company[]>('/companies'),
  get: (id: string) => api.get<Company>(`/companies/${id}`),
  create: (input: CreateCompanyInput) => api.post<Company>('/companies', input),
  update: (id: string, body: Omit<Company, 'id' | 'organizationId' | 'createdAt'>) => api.put<Company>(`/companies/${id}`, body),
  gstRegistrations: (id: string) => api.get<GstRegistration[]>(`/companies/${id}/gst-registrations`),
  addGstRegistration: (id: string, body: { gstin: string; legalName?: string; tradeName?: string; registrationType?: string; primary: boolean }) =>
    api.post<GstRegistration>(`/companies/${id}/gst-registrations`, body),
};

export const storeApi = {
  list: (companyId?: string) => api.get<Store[]>('/stores', { params: companyId ? { companyId } : undefined }),
  get: (id: string) => api.get<Store>(`/stores/${id}`),
  create: (companyId: string, store: StoreDetailsInput) => api.post<Store>('/stores', { companyId, store }),
  update: (id: string, store: StoreDetailsInput, status: string, version: number) =>
    api.put<Store>(`/stores/${id}`, { store, status, version }),
  warehouses: (id: string) => api.get<Warehouse[]>(`/stores/${id}/warehouses`),
  addWarehouse: (id: string, body: { code: string; name: string; addressLine1?: string; city?: string }) =>
    api.post<Warehouse>(`/stores/${id}/warehouses`, body),
  branches: (id: string) => api.get<Branch[]>(`/stores/${id}/branches`),
  addBranch: (id: string, body: { code: string; name: string; addressLine1?: string; city?: string; stateCode?: string; pincode?: string }) =>
    api.post<Branch>(`/stores/${id}/branches`, body),
};

export const onboardingApi = {
  status: () => api.get<OnboardingStatus>('/onboarding/status'),
  addStores: (stores: OnboardingStoreItem[]) =>
    api.post<{ stores: Store[]; companiesCreated: number }>('/onboarding/stores', { stores }),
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
  features: (orgId: string) => api.get<FeatureInfo[]>(`/organizations/${orgId}/features`),
  setFeature: (orgId: string, code: string, enabled: boolean) =>
    api.put<FeatureInfo>(`/organizations/${orgId}/features/${code}`, { enabled }),
};

export const profileSettingsApi = {
  store: (storeId: string) => api.get<StoreSettings>(`/stores/${storeId}/settings`),
  updateStore: (storeId: string, body: Omit<StoreSettings, 'storeId'>) => api.put<StoreSettings>(`/stores/${storeId}/settings`, body),
  company: (companyId: string) => api.get<CompanySettings>(`/companies/${companyId}/settings`),
  updateCompany: (companyId: string, body: Omit<CompanySettings, 'companyId'>) =>
    api.put<CompanySettings>(`/companies/${companyId}/settings`, body),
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

export interface RoleInput {
  code?: string;
  name: string;
  description?: string;
  scopeLevel: ScopeType;
  permissions: string[];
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

export const roleApi = {
  permissions: () => api.get<Permission[]>('/permissions'),
  list: () => api.get<Role[]>('/roles'),
  get: (id: string) => api.get<Role>(`/roles/${id}`),
  create: (input: RoleInput) => api.post<Role>('/roles', input),
  update: (id: string, body: { name: string; description?: string; permissions: string[]; version: number }) =>
    api.put<Role>(`/roles/${id}`, body),
  clone: (id: string, body: { name: string; code?: string }) => api.post<Role>(`/roles/${id}/clone`, body),
  deactivate: (id: string) => api.post<Role>(`/roles/${id}/deactivate`),
  activate: (id: string) => api.post<Role>(`/roles/${id}/activate`),
  remove: (id: string) => api.delete<void>(`/roles/${id}`),
};

export const profileApi = {
  update: (body: { fullName: string; mobile?: string }) => api.put<void>('/me/profile', body),
  changePassword: (currentPassword: string, newPassword: string) =>
    api.post<{ sessionsEnded: number }>('/me/change-password', { currentPassword, newPassword }),
  sessions: () => api.get<SessionInfo[]>('/auth/sessions'),
  revokeSession: (handle: string) => api.delete<void>(`/auth/sessions/${handle}`),
};

export const branchWarehouseApi = {
  updateBranch: (storeId: string, branchId: string, body: { code: string; name: string; addressLine1?: string; city?: string; stateCode?: string; pincode?: string }) =>
    api.put<Branch>(`/stores/${storeId}/branches/${branchId}`, body),
  setBranchActive: (storeId: string, branchId: string, active: boolean) =>
    api.post<Branch>(`/stores/${storeId}/branches/${branchId}/${active ? 'activate' : 'deactivate'}`),
  updateWarehouse: (storeId: string, warehouseId: string, body: { code: string; name: string; addressLine1?: string; city?: string }) =>
    api.put<Warehouse>(`/stores/${storeId}/warehouses/${warehouseId}`, body),
  setWarehouseActive: (storeId: string, warehouseId: string, active: boolean) =>
    api.post<Warehouse>(`/stores/${storeId}/warehouses/${warehouseId}/${active ? 'activate' : 'deactivate'}`),
  makeDefaultWarehouse: (storeId: string, warehouseId: string) =>
    api.post<Warehouse>(`/stores/${storeId}/warehouses/${warehouseId}/make-default`),
};
