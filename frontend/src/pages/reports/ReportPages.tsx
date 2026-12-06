import {
  Alert, Autocomplete, Box, Button, Card, CardActionArea, CardContent, Chip, Grid, LinearProgress, MenuItem, Paper, Stack,
  Table, TableBody, TableCell, TableContainer, TableFooter, TableHead, TablePagination, TableRow, TextField, Typography,
} from '@mui/material';
import DownloadIcon from '@mui/icons-material/DownloadOutlined';
import PlayArrowIcon from '@mui/icons-material/PlayArrow';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { Link as RouterLink, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { customerApi } from '@/api/endpoints';
import { reportApi } from '@/api/reports';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { PageHeader } from '@/components/common/PageHeader';
import { EmptyState, ErrorState, TableSkeleton } from '@/components/common/States';
import { useDebouncedValue } from '@/components/tables/ServerDataTable';
import { ProductSearch } from '@/features/inventory/InventoryParts';
import { SupplierSelect } from '@/features/purchase/PurchaseParts';
import { PERIOD_PRESETS, initialParams, presetOf, presetRange } from '@/features/reports/periods';
import { formatDate, formatDateTime, formatMoney } from '@/utils/format';
import type { Customer } from '@/types/api';
import type { ExportFormat, ExportJob, ReportArea, ReportColumn, ReportInfo, ReportParameter } from '@/types/reports';

const AREA_LABEL: Record<ReportArea, string> = {
  SALES: 'Sales', PURCHASE: 'Purchase', STOCK: 'Stock', EXPIRY: 'Expiry and compliance',
};

/** Report catalogue: the reports the user may run, grouped by area. */
export function ReportsPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { data, error, refetch } = useQuery({ queryKey: ['reports', ctx.contextKey], queryFn: reportApi.catalogue, enabled: ctx.ready });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return <TableSkeleton />;
  const areas = (Object.keys(AREA_LABEL) as ReportArea[]).filter((a) => data.some((r) => r.area === a));
  return (
    <>
      <PageHeader title="Reports" subtitle={ctx.store ? ctx.store.name : 'All stores you can access'}
        actions={<Button component={RouterLink} to="/reports/exports" startIcon={<DownloadIcon />}>My exports</Button>} />
      {data.length === 0 && <EmptyState title="No reports available" description="Your role has no access to report data." />}
      <Stack spacing={3}>
        {areas.map((a) => (
          <Box key={a}>
            <Typography variant="h6" sx={{ mb: 1 }}>{AREA_LABEL[a]}</Typography>
            <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', sm: '1fr 1fr', lg: 'repeat(3, 1fr)' } }}>
              {data.filter((r) => r.area === a).map((r) => (
                <Card key={r.code} variant="outlined">
                  <CardActionArea onClick={() => navigate(`/reports/${r.code}`)} sx={{ height: '100%' }}>
                    <CardContent>
                      <Typography variant="subtitle1" fontWeight={600}>{r.title}</Typography>
                      <Typography variant="body2" color="text.secondary">{r.description}</Typography>
                    </CardContent>
                  </CardActionArea>
                </Card>
              ))}
            </Box>
          </Box>
        ))}
      </Stack>
    </>
  );
}

export function formatCell(value: unknown, type: ReportColumn['type']): string {
  if (value == null || value === '') return '';
  switch (type) {
    case 'MONEY': return formatMoney(Number(value));
    case 'QTY': case 'NUMBER': return Number(value).toLocaleString('en-IN', { maximumFractionDigits: 3 });
    case 'PERCENT': return `${Number(value).toFixed(2)}%`;
    case 'DATE': return formatDate(String(value));
    case 'DATETIME': return formatDateTime(String(value));
    default: return String(value);
  }
}

const numeric = (t: ReportColumn['type']) => t === 'MONEY' || t === 'QTY' || t === 'NUMBER' || t === 'PERCENT';

/** One report: parameters (kept in the URL), result with totals, and exports. */
export function ReportRunPage() {
  const { code = '' } = useParams();
  const ctx = useBusinessContext();
  const catalogue = useQuery({ queryKey: ['reports', ctx.contextKey], queryFn: reportApi.catalogue, enabled: ctx.ready });
  if (catalogue.error) return <ErrorState error={catalogue.error} onRetry={catalogue.refetch} />;
  if (!catalogue.data) return <TableSkeleton />;
  const info = catalogue.data.find((r) => r.code === code);
  if (!info) return <Alert severity="warning">This report isn't available to you here. <RouterLink to="/reports">All reports</RouterLink></Alert>;
  return <ReportRunner key={`${code}-${ctx.contextKey}`} info={info} />;
}

function ReportRunner({ info }: { info: ReportInfo }) {
  const ctx = useBusinessContext();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const navigate = useNavigate();
  const [search, setSearch] = useSearchParams();
  const urlParams = useMemo(() => Object.fromEntries(search.entries()), [search]);
  const [params, setParams] = useState<Record<string, string>>(() => initialParams(info.parameters, urlParams));
  const [applied, setApplied] = useState<Record<string, string>>(params);
  const [labels, setLabels] = useState<Record<string, string>>({});
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(50);
  const result = useQuery({
    queryKey: ['report', info.code, ctx.contextKey, applied, page, size],
    queryFn: () => reportApi.run(info.code, applied, page, size),
    placeholderData: keepPreviousData,
  });
  const exporting = useMutation({
    mutationFn: (format: ExportFormat) => reportApi.export(info.code, applied, format),
    onSuccess: (outcome) => {
      if (outcome.kind === 'file') {
        enqueueSnackbar(`Downloaded ${outcome.fileName}`, { variant: 'success' });
      } else {
        queryClient.invalidateQueries({ queryKey: ['export-jobs'] });
        enqueueSnackbar(`Preparing ${outcome.job.rowCount?.toLocaleString('en-IN')} rows in the background`, {
          variant: 'info', action: <Button color="inherit" size="small" onClick={() => navigate('/reports/exports')}>My exports</Button>,
        });
      }
    },
    onError: (e) => enqueueSnackbar(errorMessage(e), { variant: 'error' }),
  });

  const run = () => {
    setApplied(params);
    setPage(0);
    setSearch(Object.fromEntries(Object.entries(params).filter(([, v]) => v)), { replace: true });
  };
  const set = (key: string, value: string | null) => setParams((p) => {
    const next = { ...p };
    if (value) next[key] = value; else delete next[key];
    return next;
  });

  const data = result.data;
  return (
    <>
      <PageHeader title={info.title} subtitle={info.description}
        actions={info.canExport && (
          <Stack direction="row" spacing={1}>
            {(['XLSX', 'PDF', 'CSV'] as ExportFormat[]).map((f) => (
              <Button key={f} variant={f === 'XLSX' ? 'contained' : 'outlined'} startIcon={<DownloadIcon />}
                disabled={exporting.isPending || !data} onClick={() => exporting.mutate(f)}>
                {f === 'XLSX' ? 'Excel' : f}
              </Button>
            ))}
          </Stack>
        )} />
      <Card variant="outlined" sx={{ mb: 2 }}>
        <CardContent>
          <Grid container spacing={2} alignItems="flex-start">
            {info.parameters.map((p) => (
              <ParameterField key={p.key} parameter={p} params={params} label={labels[p.key]}
                onChange={(key, value, label) => { set(key, value); if (label !== undefined) setLabels((l) => ({ ...l, [key]: label })); }}
                setRange={(from, to) => setParams((x) => ({ ...x, from, to }))} />
            ))}
            <Grid size="auto">
              <Button variant="contained" startIcon={<PlayArrowIcon />} onClick={run} sx={{ mt: 0.25 }}>Run</Button>
            </Grid>
          </Grid>
        </CardContent>
      </Card>
      {result.error && <ErrorState error={result.error} onRetry={result.refetch} />}
      {!data && !result.error && <TableSkeleton />}
      {data && (
        <Paper variant="outlined">
          {result.isFetching && <LinearProgress />}
          <TableContainer sx={{ maxHeight: '65vh' }}>
            <Table size="small" stickyHeader aria-label={info.title}>
              <TableHead>
                <TableRow>
                  {data.columns.map((c) => <TableCell key={c.key} align={numeric(c.type) ? 'right' : 'left'}>{c.label}</TableCell>)}
                </TableRow>
              </TableHead>
              <TableBody>
                {data.rows.map((row, i) => (
                  <TableRow key={i} hover>
                    {data.columns.map((c) => (
                      <TableCell key={c.key} align={numeric(c.type) ? 'right' : 'left'}>{formatCell(row[c.key], c.type)}</TableCell>
                    ))}
                  </TableRow>
                ))}
                {data.rows.length === 0 && (
                  <TableRow><TableCell colSpan={data.columns.length}>
                    <Typography variant="body2" color="text.secondary" sx={{ py: 3, textAlign: 'center' }}>No data for these filters.</Typography>
                  </TableCell></TableRow>
                )}
              </TableBody>
              {data.rows.length > 0 && Object.keys(data.totals).length > 0 && (
                <TableFooter>
                  <TableRow>
                    {data.columns.map((c, i) => (
                      <TableCell key={c.key} align={numeric(c.type) ? 'right' : 'left'} sx={{ fontWeight: 700, color: 'text.primary' }}>
                        {data.totals[c.key] !== undefined ? formatCell(data.totals[c.key], c.type) : i === 0 ? 'Total' : ''}
                      </TableCell>
                    ))}
                  </TableRow>
                </TableFooter>
              )}
            </Table>
          </TableContainer>
          <TablePagination component="div" count={data.totalRows} page={page} rowsPerPage={size}
            onPageChange={(_, p) => setPage(p)} onRowsPerPageChange={(e) => { setSize(parseInt(e.target.value, 10)); setPage(0); }}
            rowsPerPageOptions={[25, 50, 100, 250]} />
        </Paper>
      )}
    </>
  );
}

function ParameterField({ parameter: p, params, label, onChange, setRange }: {
  parameter: ReportParameter; params: Record<string, string>; label?: string;
  onChange: (key: string, value: string | null, label?: string) => void; setRange: (from: string, to: string) => void;
}) {
  const ctx = useBusinessContext();
  switch (p.type) {
    case 'DATE_RANGE': {
      const preset = presetOf(params.from ?? null, params.to ?? null);
      return (
        <>
          <Grid size={{ xs: 12, sm: 3, md: 2 }}>
            <TextField select fullWidth size="small" label="Period" value={preset}
              onChange={(e) => { const r = presetRange(e.target.value); if (r) setRange(r.from, r.to); }}>
              {PERIOD_PRESETS.map((x) => <MenuItem key={x.value} value={x.value} disabled={x.value === 'CUSTOM'}>{x.label}</MenuItem>)}
            </TextField>
          </Grid>
          <Grid size={{ xs: 6, sm: 3, md: 2 }}>
            <TextField fullWidth size="small" type="date" label="From" value={params.from ?? ''}
              onChange={(e) => onChange('from', e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          </Grid>
          <Grid size={{ xs: 6, sm: 3, md: 2 }}>
            <TextField fullWidth size="small" type="date" label="To" value={params.to ?? ''}
              onChange={(e) => onChange('to', e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          </Grid>
        </>
      );
    }
    case 'STORE':
      if (ctx.level === 'STORE') return null;
      return (
        <Grid size={{ xs: 12, sm: 3, md: 2 }}>
          <TextField select fullWidth size="small" label="Store" value={params.storeId ?? ''} onChange={(e) => onChange('storeId', e.target.value || null)}>
            <MenuItem value="">All stores</MenuItem>
            {(ctx.organization?.stores ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>)}
          </TextField>
        </Grid>
      );
    case 'SELECT':
      return (
        <Grid size={{ xs: 12, sm: 3, md: 2 }}>
          <TextField select fullWidth size="small" label={p.label} value={params[p.key] ?? p.defaultValue ?? ''}
            onChange={(e) => onChange(p.key, e.target.value)}>
            {p.options.map((o) => <MenuItem key={o.value} value={o.value}>{o.label}</MenuItem>)}
          </TextField>
        </Grid>
      );
    case 'NUMBER':
      return (
        <Grid size={{ xs: 6, sm: 3, md: 2 }}>
          <TextField fullWidth size="small" label={p.label} value={params[p.key] ?? ''} slotProps={{ htmlInput: { inputMode: 'numeric' } }}
            onChange={(e) => onChange(p.key, e.target.value.replace(/\D/g, '') || null)} />
        </Grid>
      );
    case 'PRODUCT':
      return (
        <Grid size={{ xs: 12, sm: 4, md: 3 }}>
          <ProductSearch label={p.label} value={params[p.key] ? { id: params[p.key], label: label ?? 'Selected product' } : null}
            onChange={(x) => onChange(p.key, x?.id ?? null, x ? `${x.name}${x.strength ? ` ${x.strength}` : ''}` : '')} />
        </Grid>
      );
    case 'SUPPLIER':
      return (
        <Grid size={{ xs: 12, sm: 4, md: 3 }}>
          <SupplierSelect value={params[p.key] ? { id: params[p.key], name: label ?? 'Selected supplier' } : null}
            onChange={(x) => onChange(p.key, x?.id ?? null, x?.name ?? '')} />
        </Grid>
      );
    case 'CUSTOMER':
      return (
        <Grid size={{ xs: 12, sm: 4, md: 3 }}>
          <CustomerFilter value={params[p.key] ? { id: params[p.key], name: label ?? 'Selected customer' } : null}
            onChange={(x) => onChange(p.key, x?.id ?? null, x?.name ?? '')} />
        </Grid>
      );
    default:
      return null;
  }
}

function CustomerFilter({ value, onChange }: { value: { id: string; name: string } | null; onChange: (c: Customer | null) => void }) {
  const ctx = useBusinessContext();
  const [input, setInput] = useState('');
  const q = useDebouncedValue(input, 250);
  const options = useQuery({
    queryKey: ['customer-search', ctx.selection?.organizationId, q, 'report'],
    queryFn: () => customerApi.list({ q: q || undefined, page: 0, size: 15 }),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const items = options.data?.items ?? [];
  const selected = value ? (items.find((c) => c.id === value.id) ?? ({ id: value.id, name: value.name } as Customer)) : null;
  return (
    <Autocomplete<Customer> options={items} value={selected} onChange={(_, c) => onChange(c)} inputValue={input}
      onInputChange={(_, v, reason) => { if (reason !== 'reset') setInput(v); }}
      getOptionLabel={(c) => c.name} isOptionEqualToValue={(a, b) => a.id === b.id} filterOptions={(x) => x}
      renderInput={(params) => <TextField {...params} size="small" label="Customer" />} />
  );
}

const JOB_COLOR: Record<ExportJob['status'], 'default' | 'info' | 'success' | 'error' | 'warning'> = {
  PENDING: 'info', RUNNING: 'info', COMPLETED: 'success', FAILED: 'error', CANCELLED: 'default', EXPIRED: 'warning',
};

function size(bytes: number | null) {
  if (bytes == null) return '';
  return bytes > 1024 * 1024 ? `${(bytes / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

/** The user's export jobs; refreshes every 3 seconds while one is being prepared. */
export function MyExportsPage() {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { data, error, refetch } = useQuery({
    queryKey: ['export-jobs'],
    queryFn: reportApi.jobs,
    refetchInterval: (q) => ((q.state.data ?? []).some((j) => j.status === 'PENDING' || j.status === 'RUNNING') ? 3000 : false),
  });
  const cancel = useMutation({
    mutationFn: reportApi.cancel,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['export-jobs'] }),
    onError: (e) => enqueueSnackbar(errorMessage(e), { variant: 'error' }),
  });
  const download = useMutation({ mutationFn: reportApi.download, onError: (e) => enqueueSnackbar(errorMessage(e), { variant: 'error' }) });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return <TableSkeleton />;
  return (
    <>
      <PageHeader title="My exports" subtitle="Large reports are prepared in the background. Files are kept for a few days."
        actions={<Button component={RouterLink} to="/reports">All reports</Button>} />
      {data.length === 0 ? <EmptyState title="No exports yet" description="Export a report to Excel, PDF or CSV from its page." /> : (
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="My exports">
            <TableHead><TableRow>
              <TableCell>Report</TableCell><TableCell>Format</TableCell><TableCell>Requested</TableCell>
              <TableCell align="right">Rows</TableCell><TableCell align="right">Size</TableCell><TableCell>Status</TableCell>
              <TableCell>Available until</TableCell><TableCell />
            </TableRow></TableHead>
            <TableBody>
              {data.map((j) => (
                <TableRow key={j.id}>
                  <TableCell>{j.title}<Typography variant="caption" display="block" color="text.secondary">{j.fileName}</Typography></TableCell>
                  <TableCell>{j.format === 'XLSX' ? 'Excel' : j.format}</TableCell>
                  <TableCell>{formatDateTime(j.createdAt)}</TableCell>
                  <TableCell align="right">{j.rowCount?.toLocaleString('en-IN') ?? ''}</TableCell>
                  <TableCell align="right">{size(j.sizeBytes)}</TableCell>
                  <TableCell>
                    <Chip size="small" color={JOB_COLOR[j.status]} label={j.status.charAt(0) + j.status.slice(1).toLowerCase()} />
                    {j.errorMessage && <Typography variant="caption" display="block" color="error">{j.errorMessage}</Typography>}
                  </TableCell>
                  <TableCell>{j.expiresAt ? formatDateTime(j.expiresAt) : ''}</TableCell>
                  <TableCell align="right">
                    {j.status === 'COMPLETED' && <Button size="small" startIcon={<DownloadIcon />} onClick={() => download.mutate(j)}>Download</Button>}
                    {j.status === 'PENDING' && <Button size="small" color="inherit" onClick={() => cancel.mutate(j.id)}>Cancel</Button>}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}
    </>
  );
}
