import { Breadcrumbs, Link, Typography } from '@mui/material';
import { Link as RouterLink, useLocation } from 'react-router-dom';
import { ROUTE_LABELS } from './navigation';

/** Breadcrumbs derived from the URL. Detail pages show "Details" for id segments. */
export function AppBreadcrumbs() {
  const { pathname } = useLocation();
  const segments = pathname.split('/').filter(Boolean);
  if (segments.length === 0) return null;
  return (
    <Breadcrumbs aria-label="Breadcrumb" sx={{ mb: 2, fontSize: '0.85rem' }}>
      <Link component={RouterLink} to="/" underline="hover" color="inherit">Home</Link>
      {segments.map((segment, i) => {
        const path = '/' + segments.slice(0, i + 1).join('/');
        const label = ROUTE_LABELS[segment] ?? 'Details';
        return i === segments.length - 1
          ? <Typography key={path} color="text.primary" sx={{ fontSize: 'inherit' }}>{label}</Typography>
          : <Link key={path} component={RouterLink} to={path} underline="hover" color="inherit">{label}</Link>;
      })}
    </Breadcrumbs>
  );
}
