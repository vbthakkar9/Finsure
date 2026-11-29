import { Navigate, Route, Routes } from 'react-router-dom';
import { AppLayout } from '@/layouts/AppLayout';
import { AuthLayout } from '@/layouts/AuthLayout';
import { GuestRoute, ProtectedRoute } from './RouteGuards';
import { LoginPage } from '@/pages/auth/LoginPage';
import { RegisterPage } from '@/pages/auth/RegisterPage';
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

export function AppRoutes() {
  return (
    <Routes>
      <Route element={<GuestRoute />}>
        <Route element={<AuthLayout />}>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route path="/forgot-password" element={<ForgotPasswordPage />} />
        </Route>
      </Route>
      <Route element={<AuthLayout />}>
        <Route path="/reset-password" element={<ResetPasswordPage />} />
        <Route path="/accept-invitation" element={<AcceptInvitationPage />} />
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
          <Route path="platform/settings" element={<PlatformSettingsPage />} />
          <Route path="404" element={<NotFoundPage />} />
          <Route path="*" element={<Navigate to="/404" replace />} />
        </Route>
      </Route>
    </Routes>
  );
}
