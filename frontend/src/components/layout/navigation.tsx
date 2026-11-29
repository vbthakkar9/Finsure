import DashboardOutlinedIcon from '@mui/icons-material/DashboardOutlined';
import StorefrontOutlinedIcon from '@mui/icons-material/StorefrontOutlined';
import ApartmentOutlinedIcon from '@mui/icons-material/ApartmentOutlined';
import CorporateFareOutlinedIcon from '@mui/icons-material/CorporateFareOutlined';
import TuneOutlinedIcon from '@mui/icons-material/TuneOutlined';
import RocketLaunchOutlinedIcon from '@mui/icons-material/RocketLaunchOutlined';
import PeopleAltOutlinedIcon from '@mui/icons-material/PeopleAltOutlined';
import AdminPanelSettingsOutlinedIcon from '@mui/icons-material/AdminPanelSettingsOutlined';
import PublicOutlinedIcon from '@mui/icons-material/PublicOutlined';
import InsightsOutlinedIcon from '@mui/icons-material/InsightsOutlined';
import WorkspacePremiumOutlinedIcon from '@mui/icons-material/WorkspacePremiumOutlined';
import FactCheckOutlinedIcon from '@mui/icons-material/FactCheckOutlined';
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
  { path: '/stores', label: 'Stores', icon: <StorefrontOutlinedIcon /> },
  { path: '/companies', label: 'Companies', icon: <ApartmentOutlinedIcon />, anyOf: ['COMPANY_VIEW'] },
  { path: '/organization', label: 'Organization', icon: <CorporateFareOutlinedIcon />, anyOf: ['ORG_VIEW'], orgLevelOnly: true },
  { path: '/users', label: 'Users', icon: <PeopleAltOutlinedIcon />, anyOf: ['USER_VIEW'] },
  { path: '/roles', label: 'Roles', icon: <AdminPanelSettingsOutlinedIcon />, anyOf: ['ROLE_VIEW'] },
  { path: '/settings', label: 'Settings', icon: <TuneOutlinedIcon />, anyOf: ['CONFIG_VIEW'] },
  { path: '/platform', label: 'Platform console', icon: <PublicOutlinedIcon />, platformAdminOnly: true },
];

/** Navigation of the platform console (platform administrators only; the API enforces it). */
export const PLATFORM_NAV_ITEMS: NavItem[] = [
  { path: '/platform', label: 'Dashboard', icon: <InsightsOutlinedIcon />, exact: true },
  { path: '/platform/tenants', label: 'Tenants', icon: <ApartmentOutlinedIcon /> },
  { path: '/platform/plans', label: 'Plans', icon: <WorkspacePremiumOutlinedIcon /> },
  { path: '/platform/users', label: 'Users', icon: <PeopleAltOutlinedIcon /> },
  { path: '/platform/audit', label: 'Audit', icon: <FactCheckOutlinedIcon /> },
  { path: '/platform/settings', label: 'Platform settings', icon: <TuneOutlinedIcon /> },
];

export const ROUTE_LABELS: Record<string, string> = {
  '': 'Dashboard',
  onboarding: 'Onboarding',
  stores: 'Stores',
  companies: 'Companies',
  organization: 'Organization',
  settings: 'Settings',
  users: 'Users',
  roles: 'Roles',
  profile: 'My profile',
  platform: 'Platform console',
  tenants: 'Tenants',
  plans: 'Plans',
  audit: 'Audit',
};
