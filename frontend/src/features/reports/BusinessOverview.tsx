import { Box, Card, CardContent, CardHeader, Chip, List, ListItemButton, ListItemText, Stack, Table, TableBody, TableCell, TableHead, TableRow, Typography } from '@mui/material';
import TrendingUpIcon from '@mui/icons-material/TrendingUp';
import TrendingDownIcon from '@mui/icons-material/TrendingDown';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { Bar, BarChart, Cell, Line, LineChart, Pie, PieChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { businessDashboardApi } from '@/api/reports';
import { useBusinessContext } from '@/context/BusinessContext';
import { ErrorState } from '@/components/common/States';
import { brand } from '@/app/theme';
import { formatDate, formatMoney } from '@/utils/format';
import type { BusinessDashboard, Dues } from '@/types/reports';

const MODE_LABEL: Record<string, string> = { CASH: 'Cash', UPI: 'UPI', CARD: 'Card', BANK_TRANSFER: 'Bank', CREDIT: 'Credit' };
const PIE_COLORS = [brand.navyLight, '#2e7d32', '#ed6c02', '#6a1b9a', '#00838f'];

function Kpi({ label, value, hint, onClick, tone }: { label: string; value: string; hint?: React.ReactNode; onClick?: () => void; tone?: 'warning' | 'error' }) {
  return (
    <Card variant="outlined" sx={{ cursor: onClick ? 'pointer' : 'default' }} onClick={onClick}>
      <CardContent>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography variant="h5" fontWeight={700} color={tone ? `${tone}.main` : undefined}>{value}</Typography>
        {hint && <Typography variant="caption" color="text.secondary" component="div">{hint}</Typography>}
      </CardContent>
    </Card>
  );
}

function change(current: number, previous: number) {
  if (previous === 0) return null;
  return Math.round(((current - previous) / previous) * 1000) / 10;
}

/** Sales, stock, dues and pending work: the business part of the dashboard. */
export function BusinessOverview() {
  const ctx = useBusinessContext();
  const { data, error, refetch } = useQuery({
    queryKey: ['business-dashboard', ctx.contextKey],
    queryFn: () => businessDashboardApi.get(),
    enabled: ctx.ready,
    refetchInterval: 60_000,
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return null;
  return <Overview d={data} />;
}

function Overview({ d }: { d: BusinessDashboard }) {
  const navigate = useNavigate();
  const s = d.sales;
  const st = d.stock;
  const pct = s ? change(s.last30, s.previous30) : null;
  const pendingItems = [
    { label: 'Stock changes waiting for approval', count: d.pending.stockApprovals, to: '/inventory/documents?status=PENDING_APPROVAL' },
    { label: 'Purchase invoices waiting for approval', count: d.pending.purchaseApprovals, to: '/purchases' },
    { label: 'My drafts', count: d.pending.myDrafts, to: '/inventory/documents?status=DRAFT' },
    { label: 'Products to reorder', count: d.pending.reorder, to: '/inventory/reorder' },
  ].filter((x) => x.count > 0);

  return (
    <Stack spacing={3}>
      {s && (
        <>
          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr 1fr', md: 'repeat(4, 1fr)' } }}>
            <Kpi label="Sales today" value={formatMoney(s.todayNet)} hint={`${s.todayBills} bills${s.todayReturns ? ` · returns ${formatMoney(s.todayReturns)}` : ''}`}
              onClick={() => navigate('/sales')} />
            <Kpi label="Sales this month" value={formatMoney(s.monthNet)} hint={`${s.monthBills} bills · average ${formatMoney(s.monthAverageBill)}`}
              onClick={() => navigate('/reports/SALES_SUMMARY')} />
            {s.monthMargin != null
              ? <Kpi label="Margin this month" value={formatMoney(s.monthMargin)} hint={s.monthMarginPercent != null ? `${s.monthMarginPercent}% of taxable sales` : undefined} />
              : <Kpi label="Returns this month" value={formatMoney(s.monthReturns)} />}
            <Kpi label="Last 30 days" value={formatMoney(s.last30)}
              hint={pct == null ? 'No sales in the 30 days before' : (
                <Stack direction="row" spacing={0.5} alignItems="center" component="span">
                  {pct >= 0 ? <TrendingUpIcon fontSize="inherit" color="success" /> : <TrendingDownIcon fontSize="inherit" color="error" />}
                  <span>{pct >= 0 ? '+' : ''}{pct}% vs previous 30 days</span>
                </Stack>
              )} />
          </Box>
          <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', lg: '2fr 1fr' } }}>
            <Card variant="outlined">
              <CardHeader title="Daily sales" subheader="Last 30 days" titleTypographyProps={{ variant: 'h6' }} />
              <CardContent sx={{ height: 240 }}>
                <ResponsiveContainer width="100%" height="100%">
                  <LineChart data={s.trend.map((t) => ({ day: formatDate(t.date, 'DD MMM'), net: t.net }))} margin={{ top: 8, right: 8, left: 8, bottom: 0 }}>
                    <XAxis dataKey="day" tick={{ fontSize: 11, fill: brand.textMuted }} interval={4} tickLine={false} />
                    <YAxis tick={{ fontSize: 11, fill: brand.textMuted }} tickLine={false} axisLine={false} width={64}
                      tickFormatter={(v) => `₹${Number(v).toLocaleString('en-IN', { notation: 'compact' })}`} />
                    <Tooltip formatter={(v) => [formatMoney(Number(v)), 'Sales']} />
                    <Line type="monotone" dataKey="net" stroke={brand.navyLight} strokeWidth={2} dot={false} />
                  </LineChart>
                </ResponsiveContainer>
              </CardContent>
            </Card>
            <Card variant="outlined">
              <CardHeader title="Payment modes" subheader="This month" titleTypographyProps={{ variant: 'h6' }} />
              <CardContent sx={{ height: 240 }}>
                {s.paymentModes.length === 0 ? <Typography variant="body2" color="text.secondary">No sales this month.</Typography> : (
                  <ResponsiveContainer width="100%" height="100%">
                    <PieChart>
                      <Pie data={s.paymentModes.map((m) => ({ name: MODE_LABEL[m.label] ?? m.label, value: m.amount }))} dataKey="value"
                        nameKey="name" innerRadius={50} outerRadius={80} label={(e) => e.name}>
                        {s.paymentModes.map((m, i) => <Cell key={m.label} fill={PIE_COLORS[i % PIE_COLORS.length]} />)}
                      </Pie>
                      <Tooltip formatter={(v) => formatMoney(Number(v))} />
                    </PieChart>
                  </ResponsiveContainer>
                )}
              </CardContent>
            </Card>
          </Box>
          {s.topProducts.length > 0 && (
            <Card variant="outlined">
              <CardHeader title="Top products" subheader="By sales value this month" titleTypographyProps={{ variant: 'h6' }} />
              <CardContent sx={{ height: Math.max(160, s.topProducts.length * 28) }}>
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart layout="vertical" data={s.topProducts.map((p) => ({ name: p.label, value: p.amount }))} margin={{ left: 8, right: 16 }}>
                    <XAxis type="number" hide />
                    <YAxis type="category" dataKey="name" width={180} tick={{ fontSize: 11, fill: brand.textMuted }} tickLine={false} axisLine={false} />
                    <Tooltip formatter={(v) => [formatMoney(Number(v)), 'Sales']} />
                    <Bar dataKey="value" fill={brand.navyLight} radius={[0, 4, 4, 0]} maxBarSize={18} />
                  </BarChart>
                </ResponsiveContainer>
              </CardContent>
            </Card>
          )}
        </>
      )}

      {(st || d.receivables || d.payables) && (
        <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr 1fr', md: 'repeat(4, 1fr)' } }}>
          {st && st.value != null && <Kpi label="Stock value (cost)" value={formatMoney(st.value)} onClick={() => navigate('/inventory/valuation')} />}
          {st && (
            <Kpi label={`Expiring in ${st.alertDays} days`} value={String(st.nearExpiryBatches)} tone={st.nearExpiryBatches ? 'warning' : undefined}
              hint={`batches · MRP ${formatMoney(st.nearExpiryMrpValue)}${st.expiredBatches ? ` · ${st.expiredBatches} expired (${formatMoney(st.expiredMrpValue)})` : ''}`}
              onClick={() => navigate('/inventory/expiry')} />
          )}
          {st && (
            <Kpi label="Low stock" value={String(st.lowStock)} tone={st.lowStock ? 'warning' : undefined}
              hint={`${st.deadStock} dead stock (no sale in ${st.deadStockDays} days)`} onClick={() => navigate('/inventory/reorder')} />
          )}
          {d.receivables && <DuesCard label="Customers owe" dues={d.receivables} onClick={() => navigate('/sales?mode=UNPAID')} />}
          {d.payables && <DuesCard label="You owe suppliers" dues={d.payables} onClick={() => navigate('/purchases')} />}
        </Box>
      )}

      {pendingItems.length > 0 && (
        <Card variant="outlined">
          <CardHeader title="Needs attention" titleTypographyProps={{ variant: 'h6' }} />
          <List dense>
            {pendingItems.map((p) => (
              <ListItemButton key={p.label} onClick={() => navigate(p.to)}>
                <ListItemText primary={p.label} />
                <Chip size="small" color="warning" label={p.count} />
              </ListItemButton>
            ))}
          </List>
        </Card>
      )}

      {d.stores.length > 1 && (
        <Card variant="outlined">
          <CardHeader title="Stores" subheader="Sales and stock per store" titleTypographyProps={{ variant: 'h6' }} />
          <Table size="small" aria-label="Store comparison">
            <TableHead><TableRow>
              <TableCell>Store</TableCell><TableCell align="right">Today</TableCell><TableCell align="right">This month</TableCell>
              <TableCell align="right">Stock value</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {d.stores.map((r) => (
                <TableRow key={r.storeId}>
                  <TableCell>{r.storeName}</TableCell>
                  <TableCell align="right">{r.todayNet == null ? '-' : formatMoney(r.todayNet)}</TableCell>
                  <TableCell align="right">{r.monthNet == null ? '-' : formatMoney(r.monthNet)}</TableCell>
                  <TableCell align="right">{r.stockValue == null ? '-' : formatMoney(r.stockValue)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </Card>
      )}
    </Stack>
  );
}

function DuesCard({ label, dues, onClick }: { label: string; dues: Dues; onClick: () => void }) {
  return (
    <Kpi label={label} value={formatMoney(dues.outstanding)} tone={dues.overdue > 0 ? 'error' : undefined} onClick={onClick}
      hint={`${dues.parties} parties · overdue ${formatMoney(dues.overdue)} · due this week ${formatMoney(dues.dueThisWeek)}`} />
  );
}
