import { Box, Button, Divider, ListItemIcon, ListItemText, ListSubheader, Menu, MenuItem, Typography } from '@mui/material';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import StorefrontOutlinedIcon from '@mui/icons-material/StorefrontOutlined';
import ApartmentOutlinedIcon from '@mui/icons-material/ApartmentOutlined';
import LayersOutlinedIcon from '@mui/icons-material/LayersOutlined';
import CorporateFareOutlinedIcon from '@mui/icons-material/CorporateFareOutlined';
import CheckIcon from '@mui/icons-material/Check';
import { useState, type ReactNode } from 'react';
import { useBusinessContext } from '@/context/BusinessContext';

/**
 * Organization / company / store selector. Owners can switch between All stores, one company
 * and one store. Only entries the user can access are listed. The backend re-validates the selection.
 */
export function ContextSelector() {
  const ctx = useBusinessContext();
  const [anchor, setAnchor] = useState<HTMLElement | null>(null);
  const close = () => setAnchor(null);

  if (!ctx.organization) return null;
  const org = ctx.organization;
  const scopeLabel = ctx.store ? ctx.store.name : ctx.company ? ctx.company.name : 'All stores';
  const multipleOrgs = ctx.tree.length > 1;

  const item = (key: string, label: string, icon: ReactNode, selected: boolean, onClick: () => void, secondary?: string, indent = false) => (
    <MenuItem key={key} selected={selected} onClick={() => { onClick(); close(); }} sx={{ pl: indent ? 4 : 2, minWidth: 300 }}>
      <ListItemIcon>{icon}</ListItemIcon>
      <ListItemText primary={label} secondary={secondary} />
      {selected && <CheckIcon fontSize="small" color="primary" />}
    </MenuItem>
  );

  return (
    <>
      <Button
        color="inherit"
        onClick={(e) => setAnchor(e.currentTarget)}
        endIcon={<ExpandMoreIcon />}
        aria-haspopup="menu"
        aria-label="Select organization, company or store"
        sx={{ border: 1, borderColor: 'divider', bgcolor: 'background.paper', px: 1.5, maxWidth: 360, justifyContent: 'space-between' }}
      >
        <Box sx={{ textAlign: 'left', minWidth: 0 }}>
          <Typography variant="caption" color="text.secondary" noWrap component="div" sx={{ lineHeight: 1.2 }}>{org.name}</Typography>
          <Typography variant="body2" noWrap sx={{ fontWeight: 600, lineHeight: 1.3 }} data-testid="context-scope-label">{scopeLabel}</Typography>
        </Box>
      </Button>
      <Menu anchorEl={anchor} open={!!anchor} onClose={close} slotProps={{ paper: { sx: { maxHeight: 480 } } }}>
        {multipleOrgs && <ListSubheader>Organization</ListSubheader>}
        {multipleOrgs && ctx.tree.map((o) =>
          item(`org-${o.id}`, o.name, <CorporateFareOutlinedIcon fontSize="small" />, o.id === org.id, () => ctx.selectOrganization(o.id)))}
        {multipleOrgs && <Divider />}
        <ListSubheader>View</ListSubheader>
        {org.canViewAllStores &&
          item('all', 'All stores', <LayersOutlinedIcon fontSize="small" />, ctx.level === 'ORGANIZATION', ctx.selectAllStores, 'Consolidated view')}
        {org.companies.flatMap((c) => [
          c.fullAccess
            ? item(`c-${c.id}`, c.name, <ApartmentOutlinedIcon fontSize="small" />, ctx.level === 'COMPANY' && ctx.company?.id === c.id,
                () => ctx.selectCompany(c.id), `${c.stores.length} store${c.stores.length === 1 ? '' : 's'}`)
            : <ListSubheader key={`ch-${c.id}`} sx={{ lineHeight: '32px' }}>{c.name}</ListSubheader>,
          ...c.stores.map((s) =>
            item(`s-${s.id}`, s.name, <StorefrontOutlinedIcon fontSize="small" />, ctx.store?.id === s.id, () => ctx.selectStore(s.id),
              [s.code, s.city].filter(Boolean).join(' · '), true)),
        ])}
      </Menu>
    </>
  );
}
