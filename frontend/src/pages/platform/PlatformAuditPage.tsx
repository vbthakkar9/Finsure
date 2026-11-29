import { Alert, Box, Chip, MenuItem, Tab, Tabs, TextField, Tooltip, Typography } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { platformApi } from '@/api/endpoints';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { DataTable } from '@/components/tables/DataTable';
import { formatDateTime, humanize } from '@/utils/format';
import type { AuditRow, LoginRow } from '@/types/api';

const PAGE_SIZE = 200;

export function PlatformAuditPage() {
  const [tab, setTab] = useState(0);
  return (
    <>
      <PageHeader title="Audit" subtitle="Platform-wide activity and sign-in history (newest first)" />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
        <Tab label="Activity" />
        <Tab label="Sign-ins" />
      </Tabs>
      {tab === 0 ? <ActivityTab /> : <SignInsTab />}
    </>
  );
}

function DateFilters({ from, to, onFrom, onTo }: { from: string; to: string; onFrom: (v: string) => void; onTo: (v: string) => void }) {
  return (
    <>
      <TextField size="small" type="date" label="From" value={from} onChange={(e) => onFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
      <TextField size="small" type="date" label="To" value={to} onChange={(e) => onTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
    </>
  );
}

function ActivityTab() {
  const [category, setCategory] = useState('');
  const [action, setAction] = useState('');
  const [actor, setActor] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['platform-audit', category, action, actor, from, to],
    queryFn: () => platformApi.audit({
      category: category || undefined, action: action.trim() || undefined, actor: actor.trim() || undefined,
      from: from || undefined, to: to || undefined, size: PAGE_SIZE,
    }),
  });
  return (
    <>
      <Box sx={{ display: 'flex', gap: 2, flexWrap: 'wrap', mb: 2 }}>
        <TextField select size="small" label="Category" value={category} onChange={(e) => setCategory(e.target.value)} sx={{ minWidth: 160 }}>
          <MenuItem value="">All</MenuItem>
          {['SECURITY', 'AUTH', 'CONFIGURATION', 'DATA', 'SYSTEM'].map((c) => <MenuItem key={c} value={c}>{humanize(c)}</MenuItem>)}
        </TextField>
        <TextField size="small" label="Action contains" value={action} onChange={(e) => setAction(e.target.value)} placeholder="e.g. TENANT" />
        <TextField size="small" label="Actor email" value={actor} onChange={(e) => setActor(e.target.value)} />
        <DateFilters from={from} to={to} onFrom={setFrom} onTo={setTo} />
      </Box>
      {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton /> : (
        <>
          <DataTable<AuditRow> rows={data.items} rowKey={(r) => r.id} emptyMessage="No matching entries" searchPlaceholder="Filter the results"
            columns={[
              { key: 'at', header: 'When', value: (r) => r.createdAt, render: (r) => formatDateTime(r.createdAt) },
              {
                key: 'action', header: 'Action', value: (r) => `${r.action} ${r.category}`,
                render: (r) => (
                  <Box>
                    <Typography variant="body2" fontWeight={600}>{humanize(r.action)}</Typography>
                    <Typography variant="caption" color="text.secondary">{humanize(r.category)}{r.entityType ? ` · ${r.entityType}` : ''}</Typography>
                  </Box>
                ),
              },
              { key: 'tenant', header: 'Tenant', value: (r) => r.tenantName ?? '', render: (r) => r.tenantName ?? 'Platform' },
              { key: 'actor', header: 'By', value: (r) => r.actorEmail ?? '', render: (r) => r.actorEmail ?? 'System' },
              { key: 'outcome', header: 'Outcome', value: (r) => r.outcome, render: (r) => <Chip size="small" variant="outlined" label={humanize(r.outcome)} color={r.outcome === 'SUCCESS' ? 'success' : r.outcome === 'DENIED' ? 'warning' : 'error'} /> },
              {
                key: 'details', header: 'Details', value: (r) => JSON.stringify(r.details ?? ''),
                render: (r) => r.details ? (
                  <Tooltip title={<Box component="pre" sx={{ m: 0, fontSize: 12, whiteSpace: 'pre-wrap' }}>{JSON.stringify(r.details, null, 2)}</Box>}>
                    <Typography variant="caption" sx={{ display: 'block', maxWidth: 280 }} noWrap>{JSON.stringify(r.details)}</Typography>
                  </Tooltip>
                ) : '',
              },
            ]} />
          {data.totalItems > data.items.length && <Alert severity="info" sx={{ mt: 2 }}>Showing the newest {data.items.length} of {data.totalItems} entries. Narrow the filters to see older ones.</Alert>}
        </>
      )}
    </>
  );
}

function SignInsTab() {
  const [email, setEmail] = useState('');
  const [eventType, setEventType] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['platform-logins', email, eventType, from, to],
    queryFn: () => platformApi.logins({ email: email.trim() || undefined, eventType: eventType || undefined, from: from || undefined, to: to || undefined, size: PAGE_SIZE }),
  });
  return (
    <>
      <Box sx={{ display: 'flex', gap: 2, flexWrap: 'wrap', mb: 2 }}>
        <TextField size="small" label="Email" value={email} onChange={(e) => setEmail(e.target.value)} />
        <TextField select size="small" label="Event" value={eventType} onChange={(e) => setEventType(e.target.value)} sx={{ minWidth: 220 }}>
          <MenuItem value="">All</MenuItem>
          {['LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGOUT', 'SESSION_REVOKED', 'SESSION_EVICTED', 'PASSWORD_RESET_REQUESTED',
            'PASSWORD_RESET_COMPLETED', 'PASSWORD_CHANGED', 'ACCOUNT_SETUP_COMPLETED'].map((e) => <MenuItem key={e} value={e}>{humanize(e)}</MenuItem>)}
        </TextField>
        <DateFilters from={from} to={to} onFrom={setFrom} onTo={setTo} />
      </Box>
      {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton /> : (
        <DataTable<LoginRow> rows={data.items} rowKey={(r) => r.id} emptyMessage="No matching sign-in events" searchPlaceholder="Filter the results"
          columns={[
            { key: 'at', header: 'When', value: (r) => r.createdAt, render: (r) => formatDateTime(r.createdAt) },
            { key: 'email', header: 'Email', value: (r) => r.email ?? '', render: (r) => r.email ?? '-' },
            { key: 'event', header: 'Event', value: (r) => r.eventType, render: (r) => <>{humanize(r.eventType)}{r.failureReason && <Typography variant="caption" color="text.secondary"> · {humanize(r.failureReason)}</Typography>}</> },
            { key: 'ip', header: 'IP address', value: (r) => r.ipAddress ?? '', render: (r) => r.ipAddress ?? '-' },
            { key: 'agent', header: 'Device', value: (r) => r.userAgent ?? '', render: (r) => <Typography variant="caption" sx={{ display: 'block', maxWidth: 320 }} noWrap title={r.userAgent ?? ''}>{r.userAgent ?? '-'}</Typography> },
          ]} />
      )}
    </>
  );
}
