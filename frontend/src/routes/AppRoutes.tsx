import { Navigate, Route, Routes } from 'react-router-dom';
import { AppLayout } from '@/layouts/AppLayout';
import { AuthLayout } from '@/layouts/AuthLayout';
import { GuestRoute, ProtectedRoute } from './RouteGuards';
import { LoginPage } from '@/pages/auth/LoginPage';
import { ForgotPasswordPage, ResetPasswordPage } from '@/pages/auth/PasswordPages';
import { DashboardPage } from '@/pages/dashboard/DashboardPage';
import { StoresPage } from '@/pages/stores/StoresPage';
import { StoreDetailPage } from '@/pages/stores/StoreDetailPage';
import { CompaniesPage } from '@/pages/companies/CompaniesPage';
import { CompanyDetailPage } from '@/pages/companies/CompanyDetailPage';
import { OrganizationPage } from '@/pages/organizations/OrganizationPage';
import { OnboardingPage } from '@/pages/onboarding/OnboardingPage';
import { SettingsPage } from '@/pages/settings/SettingsPage';
import { NotFoundPage } from '@/pages/NotFoundPage';
import { AcceptInvitationPage } from '@/pages/auth/AcceptInvitationPage';
import { UsersPage } from '@/pages/users/UsersPage';
import { UserDetailPage } from '@/pages/users/UserDetailPage';
import { RolesPage } from '@/pages/roles/RolesPage';
import { RoleDetailPage } from '@/pages/roles/RoleDetailPage';
import { ProfilePage } from '@/pages/profile/ProfilePage';
import { PlatformSettingsPage } from '@/pages/platform/PlatformSettingsPage';
import { PlatformLayout } from '@/layouts/PlatformLayout';
import { PlatformDashboardPage } from '@/pages/platform/PlatformDashboardPage';
import { TenantsPage } from '@/pages/platform/TenantsPage';
import { TenantDetailPage } from '@/pages/platform/TenantDetailPage';
import { PlansPage } from '@/pages/platform/PlansPage';
import { PlatformUsersPage } from '@/pages/platform/PlatformUsersPage';
import { PlatformUserDetailPage } from '@/pages/platform/PlatformUserDetailPage';
import { PlatformAuditPage } from '@/pages/platform/PlatformAuditPage';
import { SetPasswordPage } from '@/pages/auth/SetPasswordPage';

export function AppRoutes() {
  return (
    <Routes>
      <Route element={<GuestRoute />}>
        <Route element={<AuthLayout />}>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/forgot-password" element={<ForgotPasswordPage />} />
        </Route>
      </Route>
      <Route element={<AuthLayout />}>
        <Route path="/reset-password" element={<ResetPasswordPage />} />
        <Route path="/accept-invitation" element={<AcceptInvitationPage />} />
        <Route path="/set-password" element={<SetPasswordPage />} />
      </Route>
      <Route element={<ProtectedRoute />}>
        <Route element={<AppLayout />}>
          <Route index element={<DashboardPage />} />
          <Route path="onboarding" element={<OnboardingPage />} />
          <Route path="stores" element={<StoresPage />} />
          <Route path="stores/:storeId" element={<StoreDetailPage />} />
          <Route path="companies" element={<CompaniesPage />} />
          <Route path="companies/:companyId" element={<CompanyDetailPage />} />
          <Route path="organization" element={<OrganizationPage />} />
          <Route path="settings" element={<SettingsPage />} />
          <Route path="users" element={<UsersPage />} />
          <Route path="users/:userId" element={<UserDetailPage />} />
          <Route path="roles" element={<RolesPage />} />
          <Route path="roles/:roleId" element={<RoleDetailPage />} />
          <Route path="profile" element={<ProfilePage />} />
          <Route path="404" element={<NotFoundPage />} />
          <Route path="*" element={<Navigate to="/404" replace />} />
        </Route>
        <Route path="platform" element={<PlatformLayout />}>
          <Route index element={<PlatformDashboardPage />} />
          <Route path="tenants" element={<TenantsPage />} />
          <Route path="tenants/:tenantId" element={<TenantDetailPage />} />
          <Route path="plans" element={<PlansPage />} />
          <Route path="users" element={<PlatformUsersPage />} />
          <Route path="users/:userId" element={<PlatformUserDetailPage />} />
          <Route path="audit" element={<PlatformAuditPage />} />
          <Route path="settings" element={<PlatformSettingsPage />} />
          <Route path="*" element={<Navigate to="/platform" replace />} />
        </Route>
      </Route>
    </Routes>
  );
}
