import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, LinearProgress, Stack, TextField, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { platformApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { DataTable } from '@/components/tables/DataTable';
import { LimitsDialog, PaymentDialog, RenewDialog } from '@/features/platform/SubscriptionDialogs';
import { ReasonDialog, formatMoney, limitLabel, periodLastDay } from '@/features/platform/shared';
import { formatDate, formatDateTime, humanize } from '@/utils/format';
import type { SubscriptionPayment, SubscriptionPeriod, TenantDetail, TenantOrganization } from '@/types/api';

export function TenantDetailPage() {
  const { tenantId = '' } = useParams();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [dialog, setDialog] = useState<'renew' | 'limits' | 'cancel' | 'suspend' | 'rename' | null>(null);
  const [paymentFor, setPaymentFor] = useState<SubscriptionPeriod | null>(null);
  const { data: tenant, isPending, error, refetch } = useQuery({
    queryKey: ['platform-tenant', tenantId], queryFn: () => platformApi.tenant(tenantId), staleTime: 0,
  });
  const applied = (message: string) => (updated: TenantDetail) => {
    queryClient.setQueryData(['platform-tenant', tenantId], updated);
    queryClient.invalidateQueries({ queryKey: ['platform-tenants'] });
    queryClient.invalidateQueries({ queryKey: ['platform-dashboard'] });
    setDialog(null);
    enqueueSnackbar(message, { variant: 'success' });
  };
  const failed = (e: unknown) => { setDialog(null); enqueueSnackbar(errorMessage(e), { variant: 'error' }); };
  const suspend = useMutation({ mutationFn: (reason: string) => platformApi.suspendTenant(tenantId, reason || undefined),
    onSuccess: applied('Tenant suspended. Its members can no longer use Finsure.'), onError: failed });
  const reactivate = useMutation({ mutationFn: () => platformApi.reactivateTenant(tenantId), onSuccess: applied('Tenant reactivated'), onError: failed });
  const cancel = useMutation({ mutationFn: (reason: string) => platformApi.cancel(tenantId, reason || undefined),
    onSuccess: applied('Subscription cancelled. The tenant is read-only now.'), onError: failed });
  const resend = useMutation({
    mutationFn: (userId: string) => platformApi.resendOwnerSetup(tenantId, userId),
    onSuccess: () => enqueueSnackbar('A new set-password link was sent', { variant: 'success' }),
    onError: failed,
  });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending) return <TableSkeleton />;
  const s = tenant.subscription;
  const current = tenant.periods.find((p) => p.current) ?? null;
  const periodName = (id: string) => {
    const p = tenant.periods.find((x) => x.id === id);
    return p ? `${p.planName} · until ${periodLastDay(p.endsAt)}` : '-';
  };

  return (
    <>
      <PageHeader title={tenant.name} subtitle={`${tenant.code} · created ${formatDate(tenant.createdAt)}`}
        actions={
          <Stack direction="row" spacing={1} alignItems="center">
            <StatusChip status={tenant.status} />
            <Button onClick={() => setDialog('rename')}>Rename</Button>
            {tenant.status === 'ACTIVE'
              ? <Button color="warning" onClick={() => setDialog('suspend')}>Suspend</Button>
              : <Button variant="contained" onClick={() => reactivate.mutate()} disabled={reactivate.isPending}>Reactivate</Button>}
          </Stack>
        } />
      {tenant.status === 'SUSPENDED' && <Alert severity="warning" sx={{ mb: 2 }}>This tenant is suspended: none of its members can use Finsure until it is reactivated.</Alert>}

      <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', lg: '1fr 1fr' }, mb: 2 }}>
        <Card>
          <CardHeader title="Subscription" titleTypographyProps={{ variant: 'h6' }}
            action={<StatusChip status={s.state === 'ACTIVE' ? 'ACTIVE' : s.state} />}
            subheader={s.planName ? `${s.planName} · ${s.state === 'ACTIVE' ? 'last day' : 'ended'} ${periodLastDay(s.endsAt)}` : 'No subscription period yet'} />
          <CardContent>
            <Stack spacing={2}>
              {s.readOnly && <Alert severity="error">No period is in force: the tenant can view its data but cannot change anything.</Alert>}
              <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
                <Button variant="contained" onClick={() => setDialog('renew')}>Renew or change plan</Button>
                {current && <Button onClick={() => setDialog('limits')}>Edit limits</Button>}
                {current && <Button color="error" onClick={() => setDialog('cancel')}>Cancel subscription</Button>}
              </Stack>
            </Stack>
          </CardContent>
        </Card>
        <Card>
          <CardHeader title="Usage" titleTypographyProps={{ variant: 'h6' }} />
          <CardContent>
            <Stack spacing={1.5}>
              <Usage label="Organizations" used={s.organizationsUsed} limit={s.limits?.maxOrganizations ?? null} />
              <Usage label="Companies" used={s.companiesUsed} limit={s.limits?.maxCompanies ?? null} />
              <Usage label="Stores" used={s.storesUsed} limit={s.limits?.maxStores ?? null} />
              <Usage label="Users" used={s.usersUsed} limit={s.limits?.maxUsers ?? null} />
            </Stack>
          </CardContent>
        </Card>
      </Box>

      <Stack spacing={2}>
        <Box>
          <Typography variant="h6" sx={{ mb: 1 }}>Organizations</Typography>
          <DataTable<TenantOrganization> rows={tenant.organizations} rowKey={(o) => o.id} emptyMessage="No organizations"
            columns={[
              { key: 'name', header: 'Organization', value: (o) => o.name, render: (o) => <Typography variant="body2" fontWeight={600}>{o.name}</Typography> },
              {
                key: 'owner', header: 'Owner', value: (o) => o.owner.email,
                render: (o) => (
                  <Box>
                    <Typography variant="body2">{o.owner.fullName ?? o.owner.email}</Typography>
                    <Typography variant="caption" color="text.secondary">{o.owner.email}</Typography>
                    {o.owner.status === 'PENDING' && <Chip size="small" color="warning" variant="outlined" label="Password not set yet" sx={{ ml: 1 }} />}
                  </Box>
                ),
              },
              { key: 'companies', header: 'Companies', align: 'right', value: (o) => o.companies, render: (o) => o.companies },
              { key: 'stores', header: 'Stores', align: 'right', value: (o) => o.stores, render: (o) => o.stores },
              { key: 'members', header: 'Members', align: 'right', value: (o) => o.members, render: (o) => o.members },
              {
                key: 'actions', header: '', align: 'right',
                render: (o) => o.owner.status === 'PENDING' && (
                  <Button size="small" onClick={() => resend.mutate(o.owner.userId)} disabled={resend.isPending}>Resend set-password link</Button>
                ),
              },
            ]} />
        </Box>

        <Box>
          <Typography variant="h6" sx={{ mb: 1 }}>Subscription periods</Typography>
          <DataTable<SubscriptionPeriod> rows={tenant.periods} rowKey={(p) => p.id} emptyMessage="No periods"
            columns={[
              {
                key: 'plan', header: 'Plan', value: (p) => p.planName,
                render: (p) => <>{p.planName} {p.current && <Chip size="small" color="success" label="In force" sx={{ ml: 1 }} />}</>,
              },
              { key: 'from', header: 'First day', value: (p) => p.startsAt, render: (p) => formatDate(p.startsAt) },
              { key: 'to', header: 'Last day', value: (p) => p.endsAt ?? '', render: (p) => periodLastDay(p.endsAt) },
              { key: 'status', header: 'Status', value: (p) => p.status, render: (p) => <StatusChip status={p.status} /> },
              {
                key: 'limits', header: 'Limits', value: () => '',
                render: (p) => (
                  <Typography variant="caption">
                    {limitLabel(p.limits.maxStores)} stores · {limitLabel(p.limits.maxUsers)} users
                    {Object.values(p.overrides).some((v) => v != null) && ' (overridden)'}
                  </Typography>
                ),
              },
              { key: 'notes', header: 'Notes', value: (p) => p.notes ?? '', render: (p) => p.notes ?? '' },
              { key: 'actions', header: '', align: 'right', render: (p) => <Button size="small" onClick={() => setPaymentFor(p)}>Record payment</Button> },
            ]} />
        </Box>

        <Box>
          <Typography variant="h6" sx={{ mb: 1 }}>Payments</Typography>
          <DataTable<SubscriptionPayment> rows={tenant.payments} rowKey={(p) => p.id} emptyMessage="No payments recorded"
            columns={[
              { key: 'paidOn', header: 'Paid on', value: (p) => p.paidOn, render: (p) => formatDate(p.paidOn) },
              { key: 'amount', header: 'Amount', align: 'right', value: (p) => p.amount, render: (p) => formatMoney(p.amount, p.currencyCode) },
              { key: 'method', header: 'Method', value: (p) => p.method, render: (p) => humanize(p.method) },
              { key: 'reference', header: 'Reference', value: (p) => p.reference ?? '', render: (p) => p.reference ?? '-' },
              { key: 'period', header: 'Period', value: (p) => periodName(p.periodId), render: (p) => periodName(p.periodId) },
              { key: 'by', header: 'Recorded by', value: (p) => p.recordedBy, render: (p) => <>{p.recordedBy}<br /><Typography variant="caption" color="text.secondary">{formatDateTime(p.createdAt)}</Typography></> },
            ]} />
        </Box>
      </Stack>

      {dialog === 'renew' && <RenewDialog tenant={tenant} onClose={() => setDialog(null)} />}
      {dialog === 'limits' && current && <LimitsDialog tenantId={tenant.id} period={current} onClose={() => setDialog(null)} />}
      {dialog === 'rename' && <RenameDialog tenant={tenant} onClose={() => setDialog(null)} onSaved={applied('Tenant renamed')} />}
      {paymentFor && <PaymentDialog tenantId={tenant.id} period={paymentFor} onClose={() => setPaymentFor(null)} />}
      <ReasonDialog open={dialog === 'suspend'} title="Suspend tenant" confirmLabel="Suspend" busy={suspend.isPending}
        message="All members of this tenant lose access immediately and are signed out unless they belong to another organization. Data is kept."
        onConfirm={(r) => suspend.mutate(r)} onClose={() => setDialog(null)} />
      <ReasonDialog open={dialog === 'cancel'} title="Cancel subscription" confirmLabel="Cancel subscription" busy={cancel.isPending}
        message="The current period ends now. The tenant keeps read access to its data but cannot make changes until a new period is added."
        onConfirm={(r) => cancel.mutate(r)} onClose={() => setDialog(null)} />
    </>
  );
}

function Usage({ label, used, limit }: { label: string; used: number; limit: number | null }) {
  const pct = limit ? Math.min(100, (used / limit) * 100) : 0;
  return (
    <Box>
      <Stack direction="row" justifyContent="space-between">
        <Typography variant="body2">{label}</Typography>
        <Typography variant="body2" color="text.secondary">{used} of {limit ?? 'unlimited'}</Typography>
      </Stack>
      {limit != null && <LinearProgress variant="determinate" value={pct} color={pct >= 100 ? 'error' : pct >= 80 ? 'warning' : 'primary'}
        sx={{ height: 6, borderRadius: 3, mt: 0.5 }} aria-label={`${label} usage`} />}
    </Box>
  );
}

function RenameDialog({ tenant, onClose, onSaved }: { tenant: TenantDetail; onClose: () => void; onSaved: (t: TenantDetail) => void }) {
  const [name, setName] = useState(tenant.name);
  const mutation = useMutation({ mutationFn: () => platformApi.renameTenant(tenant.id, name.trim()), onSuccess: onSaved });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Rename tenant</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
          <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} autoFocus
            helperText="The tenant name used in the console and in emails. Organization names are not changed." />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={name.trim().length < 2 || mutation.isPending} onClick={() => mutation.mutate()}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}
