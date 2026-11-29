import { Chip } from '@mui/material';

const COLORS: Record<string, 'success' | 'default' | 'warning' | 'error'> = {
  ACTIVE: 'success',
  INACTIVE: 'default',
  SUSPENDED: 'warning',
  CLOSED: 'error',
  TRIAL: 'warning',
  PENDING: 'warning',
  ACCEPTED: 'success',
  EXPIRED: 'default',
  CANCELLED: 'default',
  REMOVED: 'error',
  ENDED: 'error',
  LOCKED: 'error',
  NONE: 'default',
};

export function StatusChip({ status }: { status: string }) {
  const label = status.charAt(0) + status.slice(1).toLowerCase();
  return <Chip size="small" variant="outlined" color={COLORS[status] ?? 'default'} label={label} />;
}
