import { Alert, Box, Chip, MenuItem, TextField, Typography } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { platformApi } from '@/api/endpoints';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { DataTable } from '@/components/tables/DataTable';
import { fromNow } from '@/utils/format';
import type { PlatformUserRow } from '@/types/api';

/** All user accounts across tenants (support lookup). */
export function PlatformUsersPage() {
  const navigate = useNavigate();
  const [q, setQ] = useState('');
  const [status, setStatus] = useState('');
  const [admins, setAdmins] = useState(false);
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['platform-users', q, status, admins],
    queryFn: () => platformApi.users({ q: q.trim() || undefined, status: status || undefined, platformAdmin: admins || undefined, size: 100 }),
    staleTime: 0,
  });

  return (
    <>
      <PageHeader title="Users" subtitle="Every account on the platform: owners, staff and platform administrators" />
      <Box sx={{ display: 'flex', gap: 2, flexWrap: 'wrap', mb: 2 }}>
        <TextField size="small" label="Email or name" value={q} onChange={(e) => setQ(e.target.value)} sx={{ minWidth: 260 }} />
        <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 150 }}>
          <MenuItem value="">All</MenuItem>
          <MenuItem value="ACTIVE">Active</MenuItem>
          <MenuItem value="PENDING">Pending setup</MenuItem>
          <MenuItem value="LOCKED">Locked</MenuItem>
        </TextField>
        <TextField select size="small" label="Role" value={admins ? 'ADMIN' : ''} onChange={(e) => setAdmins(e.target.value === 'ADMIN')} sx={{ minWidth: 190 }}>
          <MenuItem value="">Everyone</MenuItem>
          <MenuItem value="ADMIN">Platform administrators</MenuItem>
        </TextField>
      </Box>
      {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton /> : (
        <>
          <DataTable<PlatformUserRow> rows={data.items} rowKey={(u) => u.id} onRowClick={(u) => navigate(`/platform/users/${u.id}`)}
            emptyMessage="No users match" searchPlaceholder="Filter the results"
            columns={[
              {
                key: 'name', header: 'User', value: (u) => `${u.fullName ?? ''} ${u.email}`,
                render: (u) => (
                  <Box>
                    <Typography variant="body2" fontWeight={600}>
                      {u.fullName ?? u.email} {u.platformAdmin && <Chip size="small" color="secondary" label="Platform admin" sx={{ ml: 0.5 }} />}
                    </Typography>
                    <Typography variant="caption" color="text.secondary">{u.email}</Typography>
                  </Box>
                ),
              },
              { key: 'memberships', header: 'Organizations', align: 'right', value: (u) => u.memberships, render: (u) => u.memberships },
              { key: 'login', header: 'Last sign-in', value: (u) => u.lastLoginAt ?? '', render: (u) => (u.lastLoginAt ? fromNow(u.lastLoginAt) : 'Never') },
              { key: 'status', header: 'Status', value: (u) => u.status, render: (u) => <StatusChip status={u.status} /> },
            ]} />
          {data.totalItems > data.items.length && (
            <Alert severity="info" sx={{ mt: 2 }}>Showing {data.items.length} of {data.totalItems} users. Search to narrow down.</Alert>
          )}
        </>
      )}
    </>
  );
}
