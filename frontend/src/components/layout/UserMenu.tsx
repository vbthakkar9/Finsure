import { Avatar, Box, Divider, IconButton, ListItemIcon, Menu, MenuItem, Typography } from '@mui/material';
import LogoutIcon from '@mui/icons-material/Logout';
import PersonOutlineIcon from '@mui/icons-material/PersonOutline';
import PublicOutlinedIcon from '@mui/icons-material/PublicOutlined';
import StorefrontOutlinedIcon from '@mui/icons-material/StorefrontOutlined';
import { useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { useAuth } from '@/context/AuthContext';

function initials(name: string | null | undefined, email: string) {
  const source = name?.trim() || email;
  return source.split(/\s+/).map((p) => p[0]).slice(0, 2).join('').toUpperCase();
}

export function UserMenu() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const inConsole = useLocation().pathname.startsWith('/platform');
  const { enqueueSnackbar } = useSnackbar();
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  if (!user) return null;

  return (
    <>
      <IconButton onClick={(e) => setAnchor(e.currentTarget)} aria-label="Account menu">
        <Avatar sx={{ width: 34, height: 34, bgcolor: 'secondary.main', fontSize: '0.85rem' }}>{initials(user.fullName, user.email)}</Avatar>
      </IconButton>
      <Menu anchorEl={anchor} open={!!anchor} onClose={() => setAnchor(null)}
        anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }} transformOrigin={{ vertical: 'top', horizontal: 'right' }}>
        <Box sx={{ px: 2, py: 1, minWidth: 220 }}>
          <Typography variant="subtitle2">{user.fullName ?? user.email}</Typography>
          <Typography variant="caption" color="text.secondary">{user.email}</Typography>
        </Box>
        <Divider />
        <MenuItem onClick={() => { setAnchor(null); navigate('/profile'); }}>
          <ListItemIcon><PersonOutlineIcon fontSize="small" /></ListItemIcon>
          My profile
        </MenuItem>
        {user.platformAdmin && !inConsole && (
          <MenuItem onClick={() => { setAnchor(null); navigate('/platform'); }}>
            <ListItemIcon><PublicOutlinedIcon fontSize="small" /></ListItemIcon>
            Platform console
          </MenuItem>
        )}
        {inConsole && user.organizations.length > 0 && (
          <MenuItem onClick={() => { setAnchor(null); navigate('/'); }}>
            <ListItemIcon><StorefrontOutlinedIcon fontSize="small" /></ListItemIcon>
            My organization
          </MenuItem>
        )}
        <MenuItem
          onClick={async () => {
            setAnchor(null);
            await logout();
            enqueueSnackbar('Signed out', { variant: 'info' });
            navigate('/login', { replace: true });
          }}
        >
          <ListItemIcon><LogoutIcon fontSize="small" /></ListItemIcon>
          Sign out
        </MenuItem>
      </Menu>
    </>
  );
}
