import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, LinearProgress, List, ListItem, ListItemText, Stack, Typography } from '@mui/material';
import StorefrontOutlinedIcon from '@mui/icons-material/StorefrontOutlined';
import ApartmentOutlinedIcon from '@mui/icons-material/ApartmentOutlined';
import ReceiptLongOutlinedIcon from '@mui/icons-material/ReceiptLongOutlined';
import WarehouseOutlinedIcon from '@mui/icons-material/WarehouseOutlined';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { dashboardApi, onboardingApi } from '@/api/endpoints';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { StatCard } from '@/components/common/StatCard';
import { StatusChip } from '@/components/common/StatusChip';
import { CardsSkeleton, ErrorState } from '@/components/common/States';
import { DataTable } from '@/components/tables/DataTable';
import { stateName } from '@/utils/indianStates';
import { fromNow, humanize, limitText } from '@/utils/format';
import { brand } from '@/app/theme';
import { lastDay } from '@/components/layout/SubscriptionBanner';
import type { DashboardStoreRow } from '@/types/api';

export function DashboardPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['dashboard', ctx.contextKey],
    queryFn: dashboardApi.owner,
    enabled: ctx.ready,
  });
  const onboarding = useQuery({
    queryKey: ['onboarding-status', ctx.selection?.organizationId],
    queryFn: onboardingApi.status,
    enabled: ctx.ready && ctx.level === 'ORGANIZATION' && can('ORG_VIEW'),
  });

  const scopeName = ctx.store?.name ?? ctx.company?.name ?? 'All stores';
  if (error) return <><PageHeader title="Dashboard" /><ErrorState error={error} onRetry={refetch} /></>;

  return (
    <>
      <PageHeader title="Dashboard" subtitle={`${ctx.organization?.name ?? ''} · ${scopeName}`} />
      {isPending || !data ? (
        <CardsSkeleton />
      ) : (
        <Stack spacing={3}>
          {onboarding.data && !onboarding.data.complete && (
            <Alert severity="info" action={<Button color="inherit" size="small" onClick={() => navigate('/onboarding')}>Continue setup</Button>}>
              Setup: {onboarding.data.steps.filter((s) => s.done).length} of {onboarding.data.steps.length} steps done.
              {' '}Next: {onboarding.data.steps.find((s) => !s.done)?.label}.
            </Alert>
          )}

          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', sm: 'repeat(2, 1fr)', lg: 'repeat(4, 1fr)' } }}>
            <StatCard label="Stores" value={data.kpis.stores} hint={`${data.kpis.activeStores} active`} icon={<StorefrontOutlinedIcon />} />
            <StatCard label="Companies" value={data.kpis.companies} icon={<ApartmentOutlinedIcon />} />
            <StatCard label="GST registrations" value={data.kpis.gstRegistrations} icon={<ReceiptLongOutlinedIcon />} />
            <StatCard label="Stores with warehouses" value={data.kpis.warehouseEnabledStores}
              hint={data.kpis.branches ? `${data.kpis.branches} branches` : 'Warehouses are optional'} icon={<WarehouseOutlinedIcon />} />
          </Box>

          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', lg: '2fr 1fr' } }}>
            <Card>
              <CardHeader title="Stores by state" titleTypographyProps={{ variant: 'h6' }}
                subheader="Number of stores in each GST state" />
              <CardContent sx={{ height: 260 }}>
                {data.storesByState.length === 0 ? (
                  <Typography variant="body2" color="text.secondary">No stores in this view.</Typography>
                ) : (
                  <ResponsiveContainer width="100%" height="100%">
                    <BarChart data={data.storesByState.map((s) => ({ state: s.stateCode === 'NA' ? 'State not set' : stateName(s.stateCode), stores: s.stores }))}
                      margin={{ top: 8, right: 8, bottom: 8, left: -16 }} barCategoryGap="35%">
                      <CartesianGrid vertical={false} stroke={brand.border} />
                      <XAxis dataKey="state" tickLine={false} axisLine={{ stroke: brand.border }} tick={{ fontSize: 12, fill: brand.textMuted }} />
                      <YAxis allowDecimals={false} tickLine={false} axisLine={false} tick={{ fontSize: 12, fill: brand.textMuted }} />
                      <Tooltip cursor={{ fill: 'rgba(11,46,89,0.05)' }} formatter={(v) => [v, 'Stores']} />
                      <Bar dataKey="stores" fill={brand.navyLight} radius={[4, 4, 0, 0]} maxBarSize={36} />
                    </BarChart>
                  </ResponsiveContainer>
                )}
              </CardContent>
            </Card>

            {data.subscription ? (
              <Card>
                <CardHeader title="Subscription" titleTypographyProps={{ variant: 'h6' }}
                  action={<StatusChip status={data.subscription.status} />}
                  subheader={data.subscription.planName
                    ? `${data.subscription.planName}${data.subscription.endsAt ? ` · ${data.subscription.readOnly ? 'ended' : 'last day'} ${lastDay(data.subscription.endsAt)}` : ''}`
                    : 'No subscription yet'} />
                <CardContent>
                  <Stack spacing={2}>
                    <Usage label="Stores" used={data.subscription.storesUsed} limit={data.subscription.limits?.maxStores ?? null} />
                    <Usage label="Companies" used={data.subscription.companiesUsed} limit={data.subscription.limits?.maxCompanies ?? null} />
                    <Usage label="Users" used={data.subscription.usersUsed} limit={data.subscription.limits?.maxUsers ?? null} />
                  </Stack>
                </CardContent>
              </Card>
            ) : (
              <Card>
                <CardHeader title="Modules" titleTypographyProps={{ variant: 'h6' }} />
                <CardContent><ModuleChips modules={data.modules} /></CardContent>
              </Card>
            )}
          </Box>

          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', lg: '2fr 1fr' } }}>
            <Box>
              <Typography variant="h6" sx={{ mb: 1.5 }}>Stores</Typography>
              <DataTable<DashboardStoreRow>
                rows={data.stores}
                rowKey={(s) => s.id}
                onRowClick={(s) => navigate(`/stores/${s.id}`)}
                searchPlaceholder="Search stores"
                emptyMessage="No stores in this view"
                columns={[
                  { key: 'name', header: 'Store', value: (s) => s.name,
                    render: (s) => <><Typography variant="body2" fontWeight={600}>{s.name}</Typography><Typography variant="caption" color="text.secondary">{s.code}</Typography></> },
                  { key: 'company', header: 'Company', value: (s) => s.companyName, render: (s) => s.companyName },
                  { key: 'location', header: 'Location', value: (s) => `${s.city ?? ''} ${stateName(s.stateCode)}`,
                    render: (s) => [s.city, stateName(s.stateCode)].filter((v) => v && v !== '-').join(', ') || '-' },
                  { key: 'gstin', header: 'GSTIN', value: (s) => s.gstin ?? '', render: (s) => s.gstin ?? <Typography variant="caption" color="text.secondary">Not linked</Typography> },
                  { key: 'status', header: 'Status', value: (s) => s.status, render: (s) => <StatusChip status={s.status} /> },
                ]}
              />
            </Box>
            <Card>
              <CardHeader title="Recent activity" titleTypographyProps={{ variant: 'h6' }} />
              <CardContent sx={{ pt: 0 }}>
                {data.recentActivity.length === 0 ? (
                  <Typography variant="body2" color="text.secondary">
                    {can('AUDIT_VIEW') ? 'No activity yet.' : 'Activity is visible to users with audit access.'}
                  </Typography>
                ) : (
                  <List dense disablePadding>
                    {data.recentActivity.map((a) => (
                      <ListItem key={a.id} disableGutters>
                        <ListItemText primary={humanize(a.action)}
                          secondary={[a.actorName, a.storeName, fromNow(a.createdAt)].filter(Boolean).join(' · ')} />
                      </ListItem>
                    ))}
                  </List>
                )}
              </CardContent>
            </Card>
          </Box>

          <Alert severity="info" variant="outlined">
            Sales, purchase and stock figures appear here once the billing and inventory modules are set up for your stores.
          </Alert>
        </Stack>
      )}
    </>
  );
}

function Usage({ label, used, limit }: { label: string; used: number; limit: number | null }) {
  const pct = limit ? Math.min(100, (used / limit) * 100) : 0;
  return (
    <Box>
      <Stack direction="row" justifyContent="space-between">
        <Typography variant="body2">{label}</Typography>
        <Typography variant="body2" color="text.secondary">{limitText(used, limit)}</Typography>
      </Stack>
      {limit != null && <LinearProgress variant="determinate" value={pct} sx={{ mt: 0.5, height: 6, borderRadius: 3 }}
        color={pct >= 100 ? 'warning' : 'primary'} aria-label={`${label} usage`} />}
    </Box>
  );
}

function ModuleChips({ modules }: { modules: { code: string; name: string; enabled: boolean; available: boolean }[] }) {
  return (
    <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
      {modules.map((m) => (
        <Chip key={m.code} label={m.available ? m.name : `${m.name} (planned)`} size="small"
          color={m.enabled ? 'primary' : 'default'} variant={m.enabled ? 'filled' : 'outlined'} />
      ))}
    </Stack>
  );
}
