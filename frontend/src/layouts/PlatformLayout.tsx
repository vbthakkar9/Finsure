import { AppBar, Box, Chip, IconButton, Stack, Toolbar, useMediaQuery, useTheme } from '@mui/material';
import MenuIcon from '@mui/icons-material/Menu';
import { useState } from 'react';
import { Navigate, Outlet } from 'react-router-dom';
import { Sidebar } from '@/components/layout/Sidebar';
import { PLATFORM_NAV_ITEMS } from '@/components/layout/navigation';
import { UserMenu } from '@/components/layout/UserMenu';
import { AppBreadcrumbs } from '@/components/layout/AppBreadcrumbs';
import { useAuth } from '@/context/AuthContext';

/**
 * Platform console (super admin). Visible to platform administrators only; every
 * /api/v1/platform request is checked again by the backend.
 */
export function PlatformLayout() {
  const theme = useTheme();
  const isMobile = useMediaQuery(theme.breakpoints.down('md'));
  const [collapsed, setCollapsed] = useState(false);
  const [mobileOpen, setMobileOpen] = useState(false);
  const { user } = useAuth();
  if (!user?.platformAdmin) return <Navigate to="/" replace />;

  return (
    <Box sx={{ display: 'flex', minHeight: '100vh', bgcolor: 'background.default' }}>
      <Sidebar collapsed={collapsed} onToggle={() => setCollapsed((c) => !c)} mobileOpen={mobileOpen}
        onMobileClose={() => setMobileOpen(false)} isMobile={isMobile} items={PLATFORM_NAV_ITEMS} caption="Platform console" />
      <Box sx={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column' }}>
        <AppBar position="sticky" color="inherit" elevation={0}
          sx={{ borderBottom: 1, borderColor: 'divider', bgcolor: 'rgba(255,255,255,0.92)', backdropFilter: 'blur(6px)' }}>
          <Toolbar sx={{ gap: 2, minHeight: 64 }}>
            {isMobile && <IconButton edge="start" onClick={() => setMobileOpen(true)} aria-label="Open navigation"><MenuIcon /></IconButton>}
            <Chip size="small" color="secondary" label="Platform administrator" />
            <Box sx={{ flex: 1 }} />
            <Stack direction="row" spacing={1} alignItems="center"><UserMenu /></Stack>
          </Toolbar>
        </AppBar>
        <Box component="main" sx={{ p: { xs: 2, md: 3 }, maxWidth: 1440, width: '100%', mx: 'auto' }}>
          <AppBreadcrumbs />
          <Outlet />
        </Box>
      </Box>
    </Box>
  );
}
