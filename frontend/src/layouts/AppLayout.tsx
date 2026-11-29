import { AppBar, Box, IconButton, Stack, Toolbar, useMediaQuery, useTheme } from '@mui/material';
import MenuIcon from '@mui/icons-material/Menu';
import { useState } from 'react';
import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '@/context/AuthContext';
import { SubscriptionBanner } from '@/components/layout/SubscriptionBanner';
import { Sidebar } from '@/components/layout/Sidebar';
import { ContextSelector } from '@/components/layout/ContextSelector';
import { GlobalSearch } from '@/components/layout/GlobalSearch';
import { NotificationsMenu } from '@/components/layout/NotificationsMenu';
import { UserMenu } from '@/components/layout/UserMenu';
import { AppBreadcrumbs } from '@/components/layout/AppBreadcrumbs';
import { useBusinessContext } from '@/context/BusinessContext';
import { EmptyState, TableSkeleton } from '@/components/common/States';

const COLLAPSE_KEY = 'finsure.sidebarCollapsed';

function readCollapsed(): boolean {
  try {
    return localStorage.getItem(COLLAPSE_KEY) === '1';
  } catch {
    return false;
  }
}

export function AppLayout() {
  const theme = useTheme();
  const isMobile = useMediaQuery(theme.breakpoints.down('md'));
  const [collapsed, setCollapsed] = useState(readCollapsed);
  const [mobileOpen, setMobileOpen] = useState(false);
  const ctx = useBusinessContext();
  const { user } = useAuth();
  const location = useLocation();

  const toggle = () => {
    setCollapsed((c) => {
      try { localStorage.setItem(COLLAPSE_KEY, c ? '0' : '1'); } catch { /* ignore */ }
      return !c;
    });
  };

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh', bgcolor: 'background.default' }}>
      <Sidebar collapsed={collapsed} onToggle={toggle} mobileOpen={mobileOpen} onMobileClose={() => setMobileOpen(false)} isMobile={isMobile} />
      <Box sx={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column' }}>
        <AppBar position="sticky" color="inherit" elevation={0} sx={{ borderBottom: 1, borderColor: 'divider', bgcolor: 'rgba(255,255,255,0.92)', backdropFilter: 'blur(6px)' }}>
          <Toolbar sx={{ gap: 2, minHeight: 64 }}>
            {isMobile && (
              <IconButton edge="start" onClick={() => setMobileOpen(true)} aria-label="Open navigation"><MenuIcon /></IconButton>
            )}
            <ContextSelector />
            <Box sx={{ flex: 1 }} />
            <Stack direction="row" spacing={1} alignItems="center">
              {!isMobile && <GlobalSearch />}
              <NotificationsMenu />
              <UserMenu />
            </Stack>
          </Toolbar>
        </AppBar>
        <Box component="main" sx={{ p: { xs: 2, md: 3 }, maxWidth: 1440, width: '100%', mx: 'auto' }}>
          <AppBreadcrumbs />
          {!ctx.ready ? (
            <TableSkeleton rows={6} />
          ) : ctx.tree.length === 0 ? (
            // Platform administrators without an organization work in the console (My profile stays reachable).
            user?.platformAdmin ? (location.pathname === '/profile' ? <Outlet /> : <Navigate to="/platform" replace />) : (
              <EmptyState title="No organization access" description="Your account is not a member of any active organization. Ask your administrator to invite you." />
            )
          ) : (
            <>
              <SubscriptionBanner />
              <Outlet />
            </>
          )}
        </Box>
      </Box>
    </Box>
  );
}
