import { Alert, Box, Button, MenuItem, TextField, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { platformApi } from '@/api/endpoints';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { DataTable } from '@/components/tables/DataTable';
import { CreateTenantDialog } from '@/features/platform/CreateTenantDialog';
import { periodLastDay } from '@/features/platform/shared';
import type { TenantRow } from '@/types/api';

const PAGE_SIZE = 100;

export function TenantsPage() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const [creating, setCreating] = useState(false);
  const status = params.get('status') ?? '';
  const state = params.get('state') ?? '';
  const expiring = params.get('expiring') ?? '';
  const setFilter = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value); else next.delete(key);
    setParams(next, { replace: true });
  };
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['platform-tenants', status, state, expiring],
    queryFn: () => platformApi.tenants({
      status: status || undefined, state: state || undefined,
      expiringWithinDays: expiring ? Number(expiring) : undefined, size: PAGE_SIZE,
    }),
    staleTime: 0,
  });

  return (
    <>
      <PageHeader title="Tenants" subtitle="Customers of the platform, their subscription and usage"
        actions={<Button variant="contained" startIcon={<AddIcon />} onClick={() => setCreating(true)}>New tenant</Button>} />
      {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton /> : (
        <>
          <DataTable<TenantRow>
            rows={data.items}
            rowKey={(t) => t.id}
            onRowClick={(t) => navigate(`/platform/tenants/${t.id}`)}
            searchPlaceholder="Search by name, code or owner email"
            emptyMessage="No tenants match"
            toolbar={
              <Box sx={{ display: 'flex', gap: 2, flexWrap: 'wrap' }}>
                <TextField select size="small" label="Status" value={status} onChange={(e) => setFilter('status', e.target.value)} sx={{ minWidth: 150 }}>
                  <MenuItem value="">All</MenuItem>
                  <MenuItem value="ACTIVE">Active</MenuItem>
                  <MenuItem value="SUSPENDED">Suspended</MenuItem>
                </TextField>
                <TextField select size="small" label="Subscription" value={state} onChange={(e) => setFilter('state', e.target.value)} sx={{ minWidth: 170 }}>
                  <MenuItem value="">All</MenuItem>
                  <MenuItem value="ACTIVE">In force</MenuItem>
                  <MenuItem value="ENDED">Ended (read-only)</MenuItem>
                  <MenuItem value="NONE">Not started</MenuItem>
                </TextField>
                <TextField select size="small" label="Ending within" value={expiring} onChange={(e) => setFilter('expiring', e.target.value)} sx={{ minWidth: 150 }}>
                  <MenuItem value="">Any time</MenuItem>
                  <MenuItem value="7">7 days</MenuItem>
                  <MenuItem value="30">30 days</MenuItem>
                </TextField>
              </Box>
            }
            columns={[
              {
                key: 'name', header: 'Tenant', value: (t) => `${t.name} ${t.code} ${t.ownerEmail ?? ''}`,
                render: (t) => (
                  <Box>
                    <Typography variant="body2" fontWeight={600}>{t.name}</Typography>
                    <Typography variant="caption" color="text.secondary">{t.ownerEmail ?? t.code}</Typography>
                  </Box>
                ),
              },
              { key: 'plan', header: 'Plan', value: (t) => t.planName ?? '', render: (t) => t.planName ?? '-' },
              {
                key: 'sub', header: 'Subscription', value: (t) => t.subscriptionState,
                render: (t) => <StatusChip status={t.subscriptionState === 'ACTIVE' ? 'ACTIVE' : t.subscriptionState} />,
              },
              {
                key: 'ends', header: 'Last day', value: (t) => t.endsAt ?? '',
                render: (t) => (
                  <Box>
                    <Typography variant="body2">{periodLastDay(t.endsAt)}</Typography>
                    {t.daysLeft != null && t.daysLeft <= 30 && (
                      <Typography variant="caption" color={t.daysLeft <= 7 ? 'error' : 'warning.main'}>{t.daysLeft} day(s) left</Typography>
                    )}
                  </Box>
                ),
              },
              { key: 'stores', header: 'Stores', align: 'right', value: (t) => t.stores, render: (t) => t.stores },
              { key: 'users', header: 'Users', align: 'right', value: (t) => t.users, render: (t) => t.users },
              { key: 'status', header: 'Status', value: (t) => t.status, render: (t) => <StatusChip status={t.status} /> },
            ]}
          />
          {data.totalItems > data.items.length && (
            <Alert severity="info" sx={{ mt: 2 }}>Showing the newest {data.items.length} of {data.totalItems} tenants. Use the search or filters to narrow down.</Alert>
          )}
        </>
      )}
      {creating && <CreateTenantDialog onClose={() => setCreating(false)} onCreated={(t) => { setCreating(false); navigate(`/platform/tenants/${t.id}`); }} />}
    </>
  );
}
