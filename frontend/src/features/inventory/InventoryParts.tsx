import {
  Alert, Autocomplete, Chip, MenuItem, Paper, Stack, Tab, Table, TableBody, TableCell, TableContainer, TableHead,
  TableRow, Tabs, TextField, Typography,
} from '@mui/material';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink, useLocation } from 'react-router-dom';
import { productApi } from '@/api/endpoints';
import { stockApi } from '@/api/inventory';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { ServerDataTable, useDebouncedValue } from '@/components/tables/ServerDataTable';
import { formatDate, formatDateTime, formatMoney } from '@/utils/format';
import type { ProductListItem } from '@/types/api';
import type { InventoryDocStatus, StockBatch, StockMovement } from '@/types/inventory';
import { MOVEMENT_LABEL, STATUS_COLOR, STATUS_LABEL, formatQty } from './documentRules';

const TABS = [
  { path: '/inventory', label: 'Stock' },
  { path: '/inventory/documents', label: 'Documents' },
  { path: '/inventory/ledger', label: 'Stock ledger' },
  { path: '/inventory/expiry', label: 'Expiry' },
  { path: '/inventory/reorder', label: 'Reorder' },
  { path: '/inventory/valuation', label: 'Valuation', permission: 'INVENTORY_VALUATION_VIEW' },
];

/** Navigation between the inventory screens. */
export function InventoryTabs() {
  const { pathname } = useLocation();
  const { can } = usePermissions();
  const tabs = TABS.filter((t) => !t.permission || can(t.permission));
  const current = [...tabs].reverse().find((t) => pathname === t.path || pathname.startsWith(`${t.path}/`));
  return (
    <Tabs value={current?.path ?? false} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }} variant="scrollable">
      {tabs.map((t) => <Tab key={t.path} value={t.path} label={t.label} component={RouterLink} to={t.path} />)}
    </Tabs>
  );
}

export function DocStatusChip({ status }: { status: InventoryDocStatus }) {
  return <Chip size="small" variant="outlined" color={STATUS_COLOR[status]} label={STATUS_LABEL[status]} />;
}

/** Expiry date with a colour for expired (red) and near expiry (amber). */
export function ExpiryChip({ date, status }: { date: string; status: StockBatch['expiryStatus'] }) {
  const color = status === 'EXPIRED' ? 'error' : status === 'NEAR' ? 'warning' : 'default';
  const label = `${formatDate(date, 'MMM YYYY')}${status === 'EXPIRED' ? ' · expired' : ''}`;
  return <Chip size="small" variant={status === 'OK' ? 'outlined' : 'filled'} color={color} label={label} />;
}

/** Stock work happens in one store; asks the user to pick one from the context selector. */
export function StoreRequiredHint({ action }: { action: string }) {
  return <Alert severity="info" sx={{ mb: 2 }}>Select a store in the context selector to {action}.</Alert>;
}

/** Searches the catalogue (name, generic name, code or barcode). */
export function ProductSearch({ value, onChange, error, helperText, autoFocus, label = 'Product' }: {
  value: { id: string; label: string } | null;
  onChange: (product: ProductListItem | null) => void;
  error?: boolean; helperText?: string; autoFocus?: boolean; label?: string;
}) {
  const ctx = useBusinessContext();
  const [input, setInput] = useState('');
  const q = useDebouncedValue(input, 250);
  const options = useQuery({
    queryKey: ['product-search', ctx.contextKey, q],
    queryFn: () => productApi.list({ q: q || undefined, status: 'ACTIVE', page: 0, size: 20 }),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const items = options.data?.items ?? [];
  const selected = value ? (items.find((p) => p.id === value.id) ?? ({ id: value.id, name: value.label } as ProductListItem)) : null;
  return (
    <Autocomplete<ProductListItem>
      options={items}
      value={selected}
      onChange={(_, p) => onChange(p)}
      inputValue={input}
      onInputChange={(_, v, reason) => { if (reason !== 'reset') setInput(v); }}
      getOptionLabel={(p) => (p.strength ? `${p.name} ${p.strength}` : p.name)}
      isOptionEqualToValue={(a, b) => a.id === b.id}
      filterOptions={(x) => x}
      loading={options.isFetching}
      noOptionsText={q ? 'No product found' : 'Type to search'}
      renderOption={(props, p) => (
        <li {...props} key={p.id}>
          <Stack>
            <Typography variant="body2">{p.name}{p.strength ? ` ${p.strength}` : ''}</Typography>
            <Typography variant="caption" color="text.secondary">{p.code} · {p.packUnitCode} of {p.unitsPerPack}</Typography>
          </Stack>
        </li>
      )}
      renderInput={(params) => (
        <TextField {...params} size="small" label={label} error={error} helperText={helperText} autoFocus={autoFocus} />
      )}
    />
  );
}

/** Batches of a product with stock in the selected store. */
export function BatchSelect({ productId, value, onChange, error, helperText, excludeExpired }: {
  productId: string; value: string; onChange: (batch: StockBatch | null) => void;
  error?: boolean; helperText?: string; excludeExpired?: boolean;
}) {
  const ctx = useBusinessContext();
  const batches = useQuery({
    queryKey: ['batches', ctx.contextKey, productId],
    queryFn: () => stockApi.batches(productId),
    enabled: ctx.ready && !!productId,
  });
  const rows = (batches.data ?? []).filter((b) => !excludeExpired || b.expiryStatus !== 'EXPIRED');
  return (
    <TextField select size="small" label="Batch" value={rows.some((b) => b.id === value) ? value : ''} fullWidth
      disabled={!productId} error={error}
      helperText={helperText ?? (productId && batches.isSuccess && rows.length === 0 ? 'No stock in this store' : undefined)}
      onChange={(e) => onChange(rows.find((b) => b.id === e.target.value) ?? null)}>
      {rows.map((b) => (
        <MenuItem key={b.id} value={b.id}>
          {b.batchNo} · exp {formatDate(b.expiryDate, 'MMM YYYY')} · {formatQty(b.quantityAvailable)} in stock
          {b.expiryStatus === 'EXPIRED' ? ' · expired' : ''}
        </MenuItem>
      ))}
    </TextField>
  );
}

/** Batches of one product (in the selected store, or every accessible store). */
export function BatchesTable({ productId, includeEmpty }: { productId: string; includeEmpty?: boolean }) {
  const ctx = useBusinessContext();
  const { data, error, refetch } = useQuery({
    queryKey: ['batches', ctx.contextKey, productId, includeEmpty],
    queryFn: () => stockApi.batches(productId, { includeEmpty }),
    enabled: ctx.ready,
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return <TableSkeleton rows={3} />;
  if (data.length === 0) return <Typography color="text.secondary" sx={{ py: 2 }}>No batches with stock.</Typography>;
  const showStore = ctx.level === 'ORGANIZATION';
  const showCost = data.some((b) => b.costPrice != null);
  return (
    <TableContainer component={Paper} variant="outlined">
      <Table size="small" aria-label="Batches">
        <TableHead>
          <TableRow>
            {showStore && <TableCell>Store</TableCell>}
            <TableCell>Batch</TableCell>
            <TableCell>Expiry</TableCell>
            <TableCell>Supplier</TableCell>
            <TableCell align="right">MRP</TableCell>
            <TableCell align="right">Selling</TableCell>
            {showCost && <TableCell align="right">Cost</TableCell>}
            <TableCell align="right">Received</TableCell>
            <TableCell align="right">In stock</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {data.map((b) => (
            <TableRow key={b.id}>
              {showStore && <TableCell>{b.storeName}</TableCell>}
              <TableCell><Typography variant="body2" fontWeight={600}>{b.batchNo}</Typography></TableCell>
              <TableCell><ExpiryChip date={b.expiryDate} status={b.expiryStatus} /></TableCell>
              <TableCell>{b.supplierName ?? '-'}</TableCell>
              <TableCell align="right">{formatMoney(b.mrp)}</TableCell>
              <TableCell align="right">{formatMoney(b.sellingPrice)}</TableCell>
              {showCost && <TableCell align="right">{formatMoney(b.costPrice)}</TableCell>}
              <TableCell align="right">{formatQty(b.quantityReceived)}</TableCell>
              <TableCell align="right"><strong>{formatQty(b.quantityAvailable)}</strong></TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </TableContainer>
  );
}

/** The stock ledger, newest first, optionally fixed to a product, batch or document. */
export function LedgerTable({ productId, referenceId, showProduct = true }: {
  productId?: string; referenceId?: string; showProduct?: boolean;
}) {
  const ctx = useBusinessContext();
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [type, setType] = useState('');
  const query = { productId, referenceId, type: type || undefined, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['ledger', ctx.contextKey, query],
    queryFn: () => stockApi.ledger(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const showStore = ctx.level === 'ORGANIZATION';
  const showCost = (data?.items ?? []).some((m) => m.value != null);
  return (
    <ServerDataTable<StockMovement>
      data={data} loading={isFetching} error={error}
      page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
      rowKey={(m) => m.id}
      emptyMessage="No stock movements yet"
      toolbar={
        <TextField select size="small" label="Movement" value={type} onChange={(e) => { setType(e.target.value); setPage(0); }} sx={{ minWidth: 180 }}>
          <MenuItem value="">All movements</MenuItem>
          {Object.entries(MOVEMENT_LABEL).slice(0, 9).map(([k, v]) => <MenuItem key={k} value={k}>{v}</MenuItem>)}
        </TextField>
      }
      columns={[
        { key: 'when', header: 'When', render: (m) => formatDateTime(m.occurredAt), width: 160 },
        ...(showStore ? [{ key: 'store', header: 'Store', render: (m: StockMovement) => m.storeName }] : []),
        ...(showProduct ? [{ key: 'product', header: 'Product', render: (m: StockMovement) => m.productName }] : []),
        { key: 'batch', header: 'Batch', render: (m) => m.batchNo },
        { key: 'type', header: 'Movement', render: (m) => MOVEMENT_LABEL[m.movementType] ?? m.movementType },
        {
          key: 'qty', header: 'Quantity', align: 'right',
          render: (m) => <Typography variant="body2" color={m.quantity < 0 ? 'error.main' : 'success.main'} fontWeight={600}>
            {m.quantity > 0 ? '+' : ''}{formatQty(m.quantity)}</Typography>,
        },
        ...(showCost ? [{ key: 'value', header: 'Value', align: 'right' as const, render: (m: StockMovement) => formatMoney(m.value) }] : []),
        { key: 'batchBal', header: 'Batch balance', align: 'right', render: (m) => formatQty(m.batchBalanceAfter) },
        { key: 'bal', header: 'Product balance', align: 'right', render: (m) => formatQty(m.productBalanceAfter) },
        {
          key: 'ref', header: 'Reference',
          render: (m) => (m.referenceType === 'INVENTORY_DOCUMENT'
            ? <RouterLink to={`/inventory/documents/${m.referenceId}`} onClick={(e) => e.stopPropagation()}>{m.referenceNo}</RouterLink>
            : m.referenceNo ?? '-'),
        },
        { key: 'reason', header: 'Reason', render: (m) => m.reason ?? '-' },
        { key: 'by', header: 'By', render: (m) => m.createdByName ?? '-' },
      ]}
    />
  );
}
