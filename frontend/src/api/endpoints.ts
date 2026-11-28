import { api } from './client';
import type {
  Branch,
  Company,
  ConfigScope,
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

export const configApi = {
  effective: () => api.get<EffectiveConfig[]>('/configurations/effective'),
  set: (scope: ConfigScope, scopeId: string, key: string, value: unknown) =>
    api.put(`/configurations/${scope}/${scope === 'PLATFORM' ? 'platform' : scopeId}/${encodeURIComponent(key)}`, { value }),
  remove: (scope: ConfigScope, scopeId: string, key: string) =>
    api.delete(`/configurations/${scope}/${scope === 'PLATFORM' ? 'platform' : scopeId}/${encodeURIComponent(key)}`),
};

export const notificationApi = {
  list: () => api.get<NotificationList>('/notifications', { params: { limit: 20 } }),
  markRead: (id: string) => api.post<void>(`/notifications/${id}/read`),
  markAllRead: () => api.post<void>('/notifications/read-all'),
};
