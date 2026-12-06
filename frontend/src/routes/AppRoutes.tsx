import { lazy, Suspense, type ReactNode } from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { TableSkeleton } from '@/components/common/States';

// Loaded on demand: the dashboard (charts) and the reports screens.
const DashboardPage = lazy(() => import('@/pages/dashboard/DashboardPage').then((m) => ({ default: m.DashboardPage })));
const ReportsPage = lazy(() => import('@/pages/reports/ReportPages').then((m) => ({ default: m.ReportsPage })));
const ReportRunPage = lazy(() => import('@/pages/reports/ReportPages').then((m) => ({ default: m.ReportRunPage })));
const MyExportsPage = lazy(() => import('@/pages/reports/ReportPages').then((m) => ({ default: m.MyExportsPage })));
const PlatformDashboardPage = lazy(() => import('@/pages/platform/PlatformDashboardPage').then((m) => ({ default: m.PlatformDashboardPage })));
const page = (node: ReactNode) => <Suspense fallback={<TableSkeleton />}>{node}</Suspense>;

import { AppLayout } from '@/layouts/AppLayout';
import { AuthLayout } from '@/layouts/AuthLayout';
import { GuestRoute, ProtectedRoute } from './RouteGuards';
import { LoginPage } from '@/pages/auth/LoginPage';
import { ForgotPasswordPage, ResetPasswordPage } from '@/pages/auth/PasswordPages';
import { StoresPage } from '@/pages/stores/StoresPage';
import { StoreDetailPage } from '@/pages/stores/StoreDetailPage';
import { OrganizationPage } from '@/pages/organizations/OrganizationPage';
import { OnboardingPage } from '@/pages/onboarding/OnboardingPage';
import { SettingsPage } from '@/pages/settings/SettingsPage';
import { NotFoundPage } from '@/pages/NotFoundPage';
import { AcceptInvitationPage } from '@/pages/auth/AcceptInvitationPage';
import { UsersPage } from '@/pages/users/UsersPage';
import { UserDetailPage } from '@/pages/users/UserDetailPage';
import { ProfilePage } from '@/pages/profile/ProfilePage';
import { PlatformSettingsPage } from '@/pages/platform/PlatformSettingsPage';
import { PlatformLayout } from '@/layouts/PlatformLayout';
import { TenantsPage } from '@/pages/platform/TenantsPage';
import { TenantDetailPage } from '@/pages/platform/TenantDetailPage';
import { PlansPage } from '@/pages/platform/PlansPage';
import { PlatformUsersPage } from '@/pages/platform/PlatformUsersPage';
import { PlatformUserDetailPage } from '@/pages/platform/PlatformUserDetailPage';
import { PlatformAuditPage } from '@/pages/platform/PlatformAuditPage';
import { PlatformEmailsPage } from '@/pages/platform/PlatformEmailsPage';
import { SetPasswordPage } from '@/pages/auth/SetPasswordPage';
import { ProductsPage } from '@/pages/products/ProductsPage';
import { ProductFormPage } from '@/pages/products/ProductFormPage';
import { ProductDetailPage } from '@/pages/products/ProductDetailPage';
import { ProductSetupPage } from '@/pages/products/ProductSetupPage';
import { CustomersPage } from '@/pages/customers/CustomersPage';
import { SuppliersPage } from '@/pages/suppliers/SuppliersPage';
import { StockPage } from '@/pages/inventory/StockPage';
import { PosPage } from '@/pages/sales/PosPage';
import { CustomerLedgerPage, CustomerReceiptsPage, SalesInvoicesPage, SalesReturnsPage } from '@/pages/sales/SalesListPages';
import { SalesInvoiceDetailPage, SalesInvoicePrintPage, SalesReturnFormPage } from '@/pages/sales/SalesInvoicePages';
import { PurchaseInvoicesPage, PurchaseOrdersPage, PurchaseReturnsPage, SupplierPaymentsPage } from '@/pages/purchases/PurchaseListPages';
import { PurchaseInvoiceFormPage } from '@/pages/purchases/PurchaseInvoiceFormPage';
import { PurchaseInvoiceDetailPage } from '@/pages/purchases/PurchaseInvoiceDetailPage';
import { PurchaseOrderDetailPage, PurchaseOrderFormPage, PurchaseReturnDetailPage, PurchaseReturnFormPage, SupplierLedgerPage } from '@/pages/purchases/PurchaseDocPages';
import { ProductStockPage } from '@/pages/inventory/ProductStockPage';
import { InventoryDocumentsPage } from '@/pages/inventory/InventoryDocumentsPage';
import { InventoryDocumentFormPage } from '@/pages/inventory/InventoryDocumentFormPage';
import { InventoryDocumentDetailPage } from '@/pages/inventory/InventoryDocumentDetailPage';
import { ExpiryPage, LedgerPage, ReorderPage, ValuationPage } from '@/pages/inventory/InventoryReportPages';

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
          <Route index element={page(<DashboardPage />)} />
          <Route path="onboarding" element={<OnboardingPage />} />
          <Route path="products" element={<ProductsPage />} />
          <Route path="products/new" element={<ProductFormPage />} />
          <Route path="products/setup" element={<ProductSetupPage />} />
          <Route path="products/:productId" element={<ProductDetailPage />} />
          <Route path="products/:productId/edit" element={<ProductFormPage />} />
          <Route path="customers" element={<CustomersPage />} />
          <Route path="suppliers" element={<SuppliersPage />} />
          <Route path="reports" element={page(<ReportsPage />)} />
          <Route path="reports/exports" element={page(<MyExportsPage />)} />
          <Route path="reports/:code" element={page(<ReportRunPage />)} />
          <Route path="pos" element={<PosPage />} />
          <Route path="sales" element={<SalesInvoicesPage />} />
          <Route path="sales/invoices/:invoiceId" element={<SalesInvoiceDetailPage />} />
          <Route path="sales/invoices/:invoiceId/print" element={<SalesInvoicePrintPage />} />
          <Route path="sales/returns" element={<SalesReturnsPage />} />
          <Route path="sales/returns/new" element={<SalesReturnFormPage />} />
          <Route path="sales/receipts" element={<CustomerReceiptsPage />} />
          <Route path="customers/:customerId/ledger" element={<CustomerLedgerPage />} />
          <Route path="purchases" element={<PurchaseInvoicesPage />} />
          <Route path="purchases/invoices/new" element={<PurchaseInvoiceFormPage />} />
          <Route path="purchases/invoices/:invoiceId" element={<PurchaseInvoiceDetailPage />} />
          <Route path="purchases/invoices/:invoiceId/edit" element={<PurchaseInvoiceFormPage />} />
          <Route path="purchases/orders" element={<PurchaseOrdersPage />} />
          <Route path="purchases/orders/new" element={<PurchaseOrderFormPage />} />
          <Route path="purchases/orders/:orderId" element={<PurchaseOrderDetailPage />} />
          <Route path="purchases/orders/:orderId/edit" element={<PurchaseOrderFormPage />} />
          <Route path="purchases/returns" element={<PurchaseReturnsPage />} />
          <Route path="purchases/returns/new" element={<PurchaseReturnFormPage />} />
          <Route path="purchases/returns/:returnId" element={<PurchaseReturnDetailPage />} />
          <Route path="purchases/payments" element={<SupplierPaymentsPage />} />
          <Route path="suppliers/:supplierId/ledger" element={<SupplierLedgerPage />} />
          <Route path="inventory" element={<StockPage />} />
          <Route path="inventory/products/:productId" element={<ProductStockPage />} />
          <Route path="inventory/documents" element={<InventoryDocumentsPage />} />
          <Route path="inventory/documents/new" element={<InventoryDocumentFormPage />} />
          <Route path="inventory/documents/:docId" element={<InventoryDocumentDetailPage />} />
          <Route path="inventory/documents/:docId/edit" element={<InventoryDocumentFormPage />} />
          <Route path="inventory/ledger" element={<LedgerPage />} />
          <Route path="inventory/expiry" element={<ExpiryPage />} />
          <Route path="inventory/reorder" element={<ReorderPage />} />
          <Route path="inventory/valuation" element={<ValuationPage />} />
          <Route path="stores" element={<StoresPage />} />
          <Route path="stores/:storeId" element={<StoreDetailPage />} />
          <Route path="organization" element={<OrganizationPage />} />
          <Route path="settings" element={<SettingsPage />} />
          <Route path="users" element={<UsersPage />} />
          <Route path="users/:userId" element={<UserDetailPage />} />
          <Route path="profile" element={<ProfilePage />} />
          <Route path="404" element={<NotFoundPage />} />
          <Route path="*" element={<Navigate to="/404" replace />} />
        </Route>
        <Route path="platform" element={<PlatformLayout />}>
          <Route index element={page(<PlatformDashboardPage />)} />
          <Route path="tenants" element={<TenantsPage />} />
          <Route path="tenants/:tenantId" element={<TenantDetailPage />} />
          <Route path="plans" element={<PlansPage />} />
          <Route path="users" element={<PlatformUsersPage />} />
          <Route path="users/:userId" element={<PlatformUserDetailPage />} />
          <Route path="emails" element={<PlatformEmailsPage />} />
          <Route path="audit" element={<PlatformAuditPage />} />
          <Route path="settings" element={<PlatformSettingsPage />} />
          <Route path="*" element={<Navigate to="/platform" replace />} />
        </Route>
      </Route>
    </Routes>
  );
}
