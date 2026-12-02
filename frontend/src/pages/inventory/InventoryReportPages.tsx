import {
  Box, Card, CardActionArea, CardContent, Chip, MenuItem, Stack, TextField, Typography,
} from '@mui/material';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { supplierApi } from '@/api/endpoints';
import { stockApi } from '@/api/inventory';
import { useBusinessContext } from '@/context/BusinessContext';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState } from '@/components/common/States';
import { ServerDataTable } from '@/components/tables/ServerDataTable';
import { ExpiryChip, InventoryTabs, LedgerTable } from '@/features/inventory/InventoryParts';
import { formatQty } from '@/features/inventory/documentRules';
import { formatMoney } from '@/utils/format';
import type { ExpiryBucketCode, ReorderItem, StockBatch, ValuationItem } from '@/types/inventory';

export function LedgerPage() {
  return (
    <>
      <PageHeader title="Inventory" subtitle="Every stock change, newest first. Movements are never edited." />
      <InventoryTabs />
      <LedgerTable />
    </>
  );
}

const BUCKET_LABEL: Record<ExpiryBucketCode, string> = {
  EXPIRED: 'Expired', D30: 'Within 30 days', D60: 'Within 60 days', D90: 'Within 90 days', ALERT: 'Alert period',
};

/** Expired stock and stock expiring within 30, 60, 90 days or the configured alert period. */
export function ExpiryPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const [bucket, setBucket] = useState<ExpiryBucketCode>('ALERT');
  const [supplierId, setSupplierId] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const query = { bucket, supplierId: supplierId || undefined, page, size };
  const { data, error, isFetching, refetch } = useQuery({
    queryKey: ['expiry', ctx.contextKey, query],
    queryFn: () => stockApi.expiry(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const suppliers = useQuery({
    queryKey: ['suppliers', ctx.selection?.organizationId, 'expiry-filter'],
    queryFn: () => supplierApi.list({ status: 'ACTIVE', page: 0, size: 100 }),
    enabled: ctx.ready,
  });
  const showStore = ctx.level === 'ORGANIZATION';

  return (
    <>
      <PageHeader title="Inventory" subtitle={data ? `Expiry alert period: ${data.alertDays} days` : 'Expiry'} />
      <InventoryTabs />
      {error && <ErrorState error={error} onRetry={refetch} />}
      <Box sx={{ display: 'grid', gap: 2, mb: 2, gridTemplateColumns: { xs: '1fr 1fr', md: 'repeat(5, 1fr)' } }}>
        {(data?.buckets ?? []).map((b) => (
          <Card key={b.bucket} variant="outlined" sx={{ borderColor: bucket === b.bucket ? 'primary.main' : undefined }}>
            <CardActionArea onClick={() => { setBucket(b.bucket); setPage(0); }} aria-pressed={bucket === b.bucket}>
              <CardContent>
                <Typography variant="body2" color={b.bucket === 'EXPIRED' ? 'error.main' : 'text.secondary'}>
                  {b.bucket === 'ALERT' ? `Alert period (${data?.alertDays} d)` : BUCKET_LABEL[b.bucket]}
                </Typography>
                <Typography variant="h5">{b.batches}</Typography>
                <Typography variant="caption" color="text.secondary">
                  {b.batches === 1 ? 'batch' : 'batches'} · {formatQty(b.quantity)} packs{b.value != null ? ` · ${formatMoney(b.value)}` : ''}
                </Typography>
              </CardContent>
            </CardActionArea>
          </Card>
        ))}
      </Box>
      <ServerDataTable<StockBatch>
        data={data?.items} loading={isFetching}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        rowKey={(b) => b.id}
        onRowClick={(b) => navigate(`/inventory/products/${b.productId}`)}
        emptyMessage={`No batches: ${BUCKET_LABEL[bucket].toLowerCase()}`}
        toolbar={
          <Stack direction="row" spacing={2} alignItems="center">
            <Typography variant="subtitle2">{BUCKET_LABEL[bucket]}</Typography>
            <TextField select size="small" label="Supplier" value={supplierId} sx={{ minWidth: 220 }}
              onChange={(e) => { setSupplierId(e.target.value); setPage(0); }}>
              <MenuItem value="">All suppliers</MenuItem>
              {(suppliers.data?.items ?? []).map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>)}
            </TextField>
          </Stack>
        }
        columns={[
          { key: 'product', header: 'Product', render: (b) => <Typography variant="body2" fontWeight={600}>{b.productName}</Typography> },
          ...(showStore ? [{ key: 'store', header: 'Store', render: (b: StockBatch) => b.storeName }] : []),
          { key: 'batch', header: 'Batch', render: (b) => b.batchNo },
          { key: 'expiry', header: 'Expiry', render: (b) => <ExpiryChip date={b.expiryDate} status={b.expiryStatus} /> },
          { key: 'days', header: 'Days left', align: 'right', render: (b) => (b.daysToExpiry < 0 ? `${-b.daysToExpiry} ago` : b.daysToExpiry) },
          { key: 'supplier', header: 'Supplier', render: (b) => b.supplierName ?? '-' },
          { key: 'qty', header: 'In stock', align: 'right', render: (b) => formatQty(b.quantityAvailable) },
          { key: 'mrp', header: 'MRP', align: 'right', render: (b) => formatMoney(b.mrp) },
        ]}
      />
    </>
  );
}

/** Products at or below their reorder level or minimum stock, with a suggested order quantity. */
export function ReorderPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const query = { q: q || undefined, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['reorder', ctx.contextKey, query],
    queryFn: () => stockApi.reorder(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const showStore = ctx.level === 'ORGANIZATION';
  return (
    <>
      <PageHeader title="Inventory" subtitle="Low stock and reorder suggestions. Levels are set per store on the product page." />
      <InventoryTabs />
      <ServerDataTable<ReorderItem>
        data={data} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }} searchPlaceholder="Search product"
        rowKey={(r) => `${r.storeId}-${r.productId}`}
        onRowClick={(r) => navigate(`/products/${r.productId}`)}
        emptyMessage="Nothing to reorder. Products appear here when stock falls to their reorder level."
        columns={[
          { key: 'product', header: 'Product', render: (r) => <Typography variant="body2" fontWeight={600}>{r.productName}{r.strength ? ` ${r.strength}` : ''}</Typography> },
          ...(showStore ? [{ key: 'store', header: 'Store', render: (r: ReorderItem) => r.storeName }] : []),
          { key: 'stock', header: 'Saleable stock', align: 'right', render: (r) => `${formatQty(r.saleableQuantity)} ${r.packUnitCode}` },
          { key: 'min', header: 'Minimum', align: 'right', render: (r) => formatQty(r.minStock) },
          { key: 'level', header: 'Reorder level', align: 'right', render: (r) => formatQty(r.reorderLevel) },
          {
            key: 'suggest', header: 'Suggested order', align: 'right',
            render: (r) => <Typography variant="body2" fontWeight={600}>{formatQty(r.suggestedQuantity)} {r.packUnitCode}</Typography>,
          },
          { key: 'flag', header: '', render: (r) => (r.belowMinimum ? <Chip size="small" color="error" label="Below minimum" /> : <Chip size="small" color="warning" label="Reorder" />) },
        ]}
      />
    </>
  );
}

/** Stock value by batch cost (FIFO) and by weighted-average cost. */
export function ValuationPage() {
  const ctx = useBusinessContext();
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const query = { q: q || undefined, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['valuation', ctx.contextKey, query],
    queryFn: () => stockApi.valuation(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const showStore = ctx.level === 'ORGANIZATION';
  const fifo = data?.method !== 'WEIGHTED_AVERAGE';
  const totals = data?.totals;
  return (
    <>
      <PageHeader title="Inventory" subtitle="Stock valuation at cost" />
      <InventoryTabs />
      <Box sx={{ display: 'grid', gap: 2, mb: 2, gridTemplateColumns: { xs: '1fr', sm: 'repeat(3, 1fr)' } }}>
        <Total label={`Stock value (${fifo ? 'FIFO, batch cost' : 'weighted average'})`} value={totals ? formatMoney(fifo ? totals.fifoValue : totals.weightedAverageValue) : '-'} primary />
        <Total label={fifo ? 'At weighted-average cost' : 'At batch cost (FIFO)'} value={totals ? formatMoney(fifo ? totals.weightedAverageValue : totals.fifoValue) : '-'} />
        <Total label="Of which expired (batch cost)" value={totals ? formatMoney(totals.expiredValue) : '-'} />
      </Box>
      <ServerDataTable<ValuationItem>
        data={data?.items} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }} searchPlaceholder="Search product"
        rowKey={(r) => `${r.storeId}-${r.productId}`}
        emptyMessage="No stock to value"
        toolbar={data && <Chip size="small" label={`Method: ${fifo ? 'FIFO' : 'Weighted average'} (Settings › Inventory)`} />}
        columns={[
          { key: 'product', header: 'Product', render: (r) => <Typography variant="body2" fontWeight={600}>{r.productName}{r.strength ? ` ${r.strength}` : ''}</Typography> },
          ...(showStore ? [{ key: 'store', header: 'Store', render: (r: ValuationItem) => r.storeName }] : []),
          { key: 'qty', header: 'Quantity', align: 'right', render: (r) => formatQty(r.quantity) },
          { key: 'avg', header: 'Avg cost', align: 'right', render: (r) => formatMoney(r.avgCost) },
          { key: 'fifo', header: 'FIFO value', align: 'right', render: (r) => formatMoney(r.fifoValue) },
          { key: 'wavg', header: 'Weighted avg value', align: 'right', render: (r) => formatMoney(r.weightedAverageValue) },
          { key: 'expired', header: 'Expired value', align: 'right', render: (r) => (r.expiredValue > 0 ? formatMoney(r.expiredValue) : '-') },
        ]}
      />
    </>
  );
}

function Total({ label, value, primary }: { label: string; value: string; primary?: boolean }) {
  return (
    <Card variant="outlined">
      <CardContent>
        <Typography variant="body2" color="text.secondary">{label}</Typography>
        <Typography variant={primary ? 'h5' : 'h6'}>{value}</Typography>
      </CardContent>
    </Card>
  );
}
