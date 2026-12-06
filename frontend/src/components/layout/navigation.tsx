import DashboardOutlinedIcon from '@mui/icons-material/DashboardOutlined';
import StorefrontOutlinedIcon from '@mui/icons-material/StorefrontOutlined';
import ApartmentOutlinedIcon from '@mui/icons-material/ApartmentOutlined';
import CorporateFareOutlinedIcon from '@mui/icons-material/CorporateFareOutlined';
import TuneOutlinedIcon from '@mui/icons-material/TuneOutlined';
import MailOutlineIcon from '@mui/icons-material/MailOutline';
import RocketLaunchOutlinedIcon from '@mui/icons-material/RocketLaunchOutlined';
import PeopleAltOutlinedIcon from '@mui/icons-material/PeopleAltOutlined';
import PublicOutlinedIcon from '@mui/icons-material/PublicOutlined';
import InsightsOutlinedIcon from '@mui/icons-material/InsightsOutlined';
import WorkspacePremiumOutlinedIcon from '@mui/icons-material/WorkspacePremiumOutlined';
import FactCheckOutlinedIcon from '@mui/icons-material/FactCheckOutlined';
import MedicationOutlinedIcon from '@mui/icons-material/MedicationOutlined';
import GroupsOutlinedIcon from '@mui/icons-material/GroupsOutlined';
import LocalShippingOutlinedIcon from '@mui/icons-material/LocalShippingOutlined';
import Inventory2OutlinedIcon from '@mui/icons-material/Inventory2Outlined';
import ReceiptLongOutlinedIcon from '@mui/icons-material/ReceiptLongOutlined';
import PointOfSaleOutlinedIcon from '@mui/icons-material/PointOfSaleOutlined';
import ShoppingBagOutlinedIcon from '@mui/icons-material/ShoppingBagOutlined';
import AssessmentOutlinedIcon from '@mui/icons-material/AssessmentOutlined';
import type { ReactNode } from 'react';

export interface NavItem {
  path: string;
  label: string;
  icon: ReactNode;
  /** Shown when the user has any of these permissions in the selected context. Omitted means always shown. */
  anyOf?: string[];
  /** Only meaningful at organization level ("All stores"). */
  orgLevelOnly?: boolean;
  /** Shown only to platform administrators (no organization permission needed). */
  platformAdminOnly?: boolean;
  /** Highlight only on this exact path (not on sub-paths). */
  exact?: boolean;
}

/** Only modules that exist in this release are listed. No placeholder entries. */
export const NAV_ITEMS: NavItem[] = [
  { path: '/', label: 'Dashboard', icon: <DashboardOutlinedIcon />, anyOf: ['DASHBOARD_VIEW'] },
  { path: '/onboarding', label: 'Onboarding', icon: <RocketLaunchOutlinedIcon />, anyOf: ['STORE_MANAGE'], orgLevelOnly: true },
  { path: '/products', label: 'Products', icon: <MedicationOutlinedIcon />, anyOf: ['PRODUCT_VIEW'] },
  { path: '/pos', label: 'Billing', icon: <PointOfSaleOutlinedIcon />, anyOf: ['SALES_CREATE'] },
  { path: '/sales', label: 'Sales', icon: <ShoppingBagOutlinedIcon />, anyOf: ['SALES_VIEW'] },
  { path: '/purchases', label: 'Purchases', icon: <ReceiptLongOutlinedIcon />, anyOf: ['PURCHASE_VIEW'] },
  { path: '/inventory', label: 'Inventory', icon: <Inventory2OutlinedIcon />, anyOf: ['INVENTORY_VIEW'] },
  { path: '/reports', label: 'Reports', icon: <AssessmentOutlinedIcon />, anyOf: ['SALES_VIEW', 'PURCHASE_VIEW', 'INVENTORY_VIEW'] },
  { path: '/customers', label: 'Customers', icon: <GroupsOutlinedIcon />, anyOf: ['CUSTOMER_VIEW'] },
  { path: '/suppliers', label: 'Suppliers', icon: <LocalShippingOutlinedIcon />, anyOf: ['SUPPLIER_VIEW'] },
  { path: '/stores', label: 'Stores', icon: <StorefrontOutlinedIcon /> },
  { path: '/organization', label: 'Organization', icon: <CorporateFareOutlinedIcon />, anyOf: ['ORG_VIEW'], orgLevelOnly: true },
  { path: '/users', label: 'Users', icon: <PeopleAltOutlinedIcon />, anyOf: ['USER_VIEW'] },
  { path: '/settings', label: 'Settings', icon: <TuneOutlinedIcon />, anyOf: ['CONFIG_VIEW'] },
  { path: '/platform', label: 'Platform console', icon: <PublicOutlinedIcon />, platformAdminOnly: true },
];

/** Navigation of the platform console (platform administrators only; the API enforces it). */
export const PLATFORM_NAV_ITEMS: NavItem[] = [
  { path: '/platform', label: 'Dashboard', icon: <InsightsOutlinedIcon />, exact: true },
  { path: '/platform/tenants', label: 'Tenants', icon: <ApartmentOutlinedIcon /> },
  { path: '/platform/plans', label: 'Plans', icon: <WorkspacePremiumOutlinedIcon /> },
  { path: '/platform/users', label: 'Users', icon: <PeopleAltOutlinedIcon /> },
  { path: '/platform/emails', label: 'Emails', icon: <MailOutlineIcon /> },
  { path: '/platform/audit', label: 'Audit', icon: <FactCheckOutlinedIcon /> },
  { path: '/platform/settings', label: 'Platform settings', icon: <TuneOutlinedIcon /> },
];

export const ROUTE_LABELS: Record<string, string> = {
  '': 'Dashboard',
  onboarding: 'Onboarding',
  stores: 'Stores',
  products: 'Products',
  new: 'New',
  edit: 'Edit',
  setup: 'Product setup',
  customers: 'Customers',
  inventory: 'Inventory',
  purchases: 'Purchases',
  pos: 'Billing',
  reports: 'Reports',
  exports: 'My exports',
  sales: 'Sales',
  receipts: 'Receipts',
  print: 'Print',
  invoices: 'Invoices',
  orders: 'Orders',
  returns: 'Returns',
  payments: 'Payments',
  documents: 'Documents',
  ledger: 'Stock ledger',
  expiry: 'Expiry',
  reorder: 'Reorder',
  valuation: 'Valuation',
  suppliers: 'Suppliers',
  organization: 'Organization',
  settings: 'Settings',
  users: 'Users',
  profile: 'My profile',
  platform: 'Platform console',
  tenants: 'Tenants',
  plans: 'Plans',
  audit: 'Audit',
  emails: 'Emails',
};
