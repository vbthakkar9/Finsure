import { Box, Divider, Drawer, IconButton, List, ListItemButton, ListItemIcon, ListItemText, Tooltip, Typography } from '@mui/material';
import ChevronLeftIcon from '@mui/icons-material/ChevronLeft';
import ChevronRightIcon from '@mui/icons-material/ChevronRight';
import { NavLink, useLocation } from 'react-router-dom';
import { brand } from '@/app/theme';
import { NAV_ITEMS, type NavItem } from './navigation';
import { usePermissions } from '@/hooks/usePermissions';
import { useBusinessContext } from '@/context/BusinessContext';
import { useAuth } from '@/context/AuthContext';

export const SIDEBAR_WIDTH = 248;
export const SIDEBAR_COLLAPSED_WIDTH = 72;

interface SidebarProps {
  collapsed: boolean;
  onToggle: () => void;
  mobileOpen: boolean;
  onMobileClose: () => void;
  isMobile: boolean;
  /** Fixed items (platform console); without it the organization navigation is filtered by permissions. */
  items?: NavItem[];
  /** Shown under the logo, e.g. "Platform console". */
  caption?: string;
}

export function Sidebar({ collapsed, onToggle, mobileOpen, onMobileClose, isMobile, items: fixedItems, caption }: SidebarProps) {
  const location = useLocation();
  const { canAny, loading } = usePermissions();
  const { level } = useBusinessContext();
  const { user } = useAuth();
  const width = isMobile ? SIDEBAR_WIDTH : collapsed ? SIDEBAR_COLLAPSED_WIDTH : SIDEBAR_WIDTH;
  const showLabels = isMobile || !collapsed;

  const items = fixedItems ?? NAV_ITEMS.filter((item) => {
    if (item.platformAdminOnly) return !!user?.platformAdmin;
    if (item.orgLevelOnly && level !== 'ORGANIZATION') return false;
    return !item.anyOf || (!loading && canAny(...item.anyOf));
  });

  const content = (
    <Box sx={{ height: '100%', display: 'flex', flexDirection: 'column', bgcolor: brand.navy, color: '#fff' }}>
      <Box sx={{ height: 64, display: 'flex', alignItems: 'center', px: 2, gap: 1.5 }}>
        <Box component="img" src="/favicon.svg" alt="" sx={{ width: 32, height: 32 }} />
        {showLabels && (
          <Box>
            <Typography variant="h6" sx={{ fontWeight: 700, letterSpacing: '0.02em', lineHeight: 1.2 }}>Finsure</Typography>
            {caption && <Typography variant="caption" sx={{ color: 'rgba(255,255,255,0.7)' }}>{caption}</Typography>}
          </Box>
        )}
      </Box>
      <Divider sx={{ borderColor: 'rgba(255,255,255,0.12)' }} />
      <List component="nav" aria-label="Main navigation" sx={{ px: 1, py: 1.5, flex: 1 }}>
        {items.map((item) => {
          const active = item.path === '/' || item.exact ? location.pathname === item.path : location.pathname.startsWith(item.path);
          const button = (
            <ListItemButton
              key={item.path}
              component={NavLink}
              to={item.path}
              onClick={isMobile ? onMobileClose : undefined}
              selected={active}
              sx={{
                borderRadius: 2, mb: 0.5, color: 'rgba(255,255,255,0.82)', minHeight: 44,
                justifyContent: showLabels ? 'initial' : 'center',
                '&.Mui-selected, &.Mui-selected:hover': { bgcolor: 'rgba(255,255,255,0.14)', color: '#fff' },
                '&:hover': { bgcolor: 'rgba(255,255,255,0.08)' },
              }}
            >
              <ListItemIcon sx={{ color: 'inherit', minWidth: showLabels ? 40 : 'auto' }}>{item.icon}</ListItemIcon>
              {showLabels && <ListItemText primary={item.label} slotProps={{ primary: { fontSize: '0.92rem', fontWeight: 500 } }} />}
            </ListItemButton>
          );
          return showLabels ? button : <Tooltip key={item.path} title={item.label} placement="right">{button}</Tooltip>;
        })}
      </List>
      {!isMobile && (
        <Box sx={{ p: 1, display: 'flex', justifyContent: collapsed ? 'center' : 'flex-end' }}>
          <IconButton onClick={onToggle} sx={{ color: 'rgba(255,255,255,0.7)' }} aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}>
            {collapsed ? <ChevronRightIcon /> : <ChevronLeftIcon />}
          </IconButton>
        </Box>
      )}
    </Box>
  );

  if (isMobile) {
    return (
      <Drawer open={mobileOpen} onClose={onMobileClose} ModalProps={{ keepMounted: true }}
        slotProps={{ paper: { sx: { width: SIDEBAR_WIDTH, border: 0 } } }}>
        {content}
      </Drawer>
    );
  }
  return (
    <Drawer variant="permanent"
      sx={{ width, flexShrink: 0, '& .MuiDrawer-paper': { width, border: 0, transition: 'width 150ms ease', overflowX: 'hidden' } }}>
      {content}
    </Drawer>
  );
}
