import { Alert, Box, Button, Card, CardContent, CardHeader, Typography } from '@mui/material';
import ApartmentOutlinedIcon from '@mui/icons-material/ApartmentOutlined';
import EventBusyOutlinedIcon from '@mui/icons-material/EventBusyOutlined';
import ScheduleOutlinedIcon from '@mui/icons-material/ScheduleOutlined';
import PaymentsOutlinedIcon from '@mui/icons-material/PaymentsOutlined';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import dayjs from 'dayjs';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { platformApi } from '@/api/endpoints';
import { brand } from '@/app/theme';
import { PageHeader } from '@/components/common/PageHeader';
import { StatCard } from '@/components/common/StatCard';
import { CardsSkeleton, EmptyState, ErrorState } from '@/components/common/States';
import { DataTable } from '@/components/tables/DataTable';
import { formatMoney, periodLastDay } from '@/features/platform/shared';
import type { PlatformDashboard } from '@/types/api';

type ExpiringRow = PlatformDashboard['expiring'][number];

export function PlatformDashboardPage() {
  const navigate = useNavigate();
  const { data, isPending, error, refetch } = useQuery({ queryKey: ['platform-dashboard'], queryFn: platformApi.dashboard, staleTime: 0 });

  return (
    <>
      <PageHeader title="Platform dashboard" subtitle="Tenants, subscriptions and payments across Finsure"
        actions={<Button variant="contained" onClick={() => navigate('/platform/tenants')}>Manage tenants</Button>} />
      {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <CardsSkeleton /> : (
        <Box sx={{ display: 'grid', gap: 2 }}>
          {data.failedEmails > 0 && (
            <Alert severity="error" action={<Button color="inherit" size="small" onClick={() => navigate('/platform/emails?status=FAILED')}>Review</Button>}>
              {data.failedEmails === 1 ? '1 email could not be delivered.' : `${data.failedEmails} emails could not be delivered.`}
            </Alert>
          )}
          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', sm: 'repeat(2, 1fr)', lg: 'repeat(4, 1fr)' } }}>
            <StatCard label="Active tenants" value={data.tenantsActive} icon={<ApartmentOutlinedIcon />}
              hint={`${data.tenantsSuspended} suspended · ${data.newTenantsThisMonth} new this month`} />
            <StatCard label="Ending within 30 days" value={data.expiringIn30Days} icon={<ScheduleOutlinedIcon />}
              hint={`${data.expiringIn7Days} within 7 days`} />
            <StatCard label="Ended (read-only)" value={data.subscriptionsEnded} icon={<EventBusyOutlinedIcon />}
              hint={`${data.subscriptionsActive} in force · ${data.subscriptionsNone} not started`} />
            <StatCard label="Payments this month" value={formatMoney(data.paymentsThisMonth)} icon={<PaymentsOutlinedIcon />}
              hint={`${data.stores} stores · ${data.users} users`} />
          </Box>
          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', lg: '3fr 2fr' } }}>
            <Card>
              <CardHeader title="Payments recorded per month" titleTypographyProps={{ variant: 'h6' }} subheader="Last 6 months, INR" />
              <CardContent sx={{ height: 280 }}>
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={data.paymentsByMonth.map((m) => ({ month: dayjs(`${m.month}-01`).format('MMM YY'), amount: Number(m.amount) }))}
                    margin={{ top: 8, right: 8, bottom: 8, left: 8 }} barCategoryGap="35%" accessibilityLayer>
                    <CartesianGrid vertical={false} stroke={brand.border} />
                    <XAxis dataKey="month" tickLine={false} axisLine={{ stroke: brand.border }} tick={{ fontSize: 12, fill: brand.textMuted }} />
                    <YAxis tickLine={false} axisLine={false} width={72} tick={{ fontSize: 12, fill: brand.textMuted }}
                      tickFormatter={(v: number) => (v >= 100000 ? `${(v / 100000).toFixed(1)}L` : v >= 1000 ? `${Math.round(v / 1000)}k` : String(v))} />
                    <Tooltip cursor={{ fill: 'rgba(11,46,89,0.05)' }} formatter={(v) => [formatMoney(Number(v)), 'Payments']} />
                    <Bar dataKey="amount" fill={brand.navyLight} radius={[4, 4, 0, 0]} maxBarSize={40} />
                  </BarChart>
                </ResponsiveContainer>
              </CardContent>
            </Card>
            <Box>
              <Typography variant="h6" sx={{ mb: 1.5 }}>Ending soon without renewal</Typography>
              {data.expiring.length === 0 ? (
                <EmptyState title="Nothing ending soon" description="No subscription ends in the next 30 days without a follow-up period." />
              ) : (
                <DataTable<ExpiringRow> rows={data.expiring} rowKey={(r) => r.tenantId} onRowClick={(r) => navigate(`/platform/tenants/${r.tenantId}`)}
                  columns={[
                    { key: 'tenant', header: 'Tenant', value: (r) => r.tenantName, render: (r) => <Typography variant="body2" fontWeight={600}>{r.tenantName}</Typography> },
                    { key: 'plan', header: 'Plan', value: (r) => r.planName, render: (r) => r.planName },
                    { key: 'ends', header: 'Last day', value: (r) => r.endsAt, render: (r) => periodLastDay(r.endsAt) },
                    {
                      key: 'days', header: 'Days left', align: 'right', value: (r) => r.daysLeft,
                      render: (r) => <Typography variant="body2" color={r.daysLeft <= 7 ? 'error' : 'text.primary'}>{r.daysLeft}</Typography>,
                    },
                  ]} />
              )}
            </Box>
          </Box>
        </Box>
      )}
    </>
  );
}
