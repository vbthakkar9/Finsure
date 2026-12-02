import { Button, Chip, MenuItem, Stack, TextField, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { stockApi } from '@/api/inventory';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ServerDataTable } from '@/components/tables/ServerDataTable';
import { InventoryTabs } from '@/features/inventory/InventoryParts';
import { formatQty } from '@/features/inventory/documentRules';
import { formatDate, formatMoney } from '@/utils/format';
import type { StockItem } from '@/types/inventory';

const FILTERS = [
  { value: 'ALL', label: 'All products with stock history' },
  { value: 'IN_STOCK', label: 'In stock' },
  { value: 'LOW', label: 'Low stock' },
  { value: 'ZERO', label: 'Out of stock' },
  { value: 'EXPIRED', label: 'Has expired stock' },
];

/** Stock per store and product. */
export function StockPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const [q, setQ] = useState('');
  const [filter, setFilter] = useState('IN_STOCK');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const query = { q: q || undefined, filter, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['stock', ctx.contextKey, query],
    queryFn: () => stockApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const atStore = ctx.level === 'STORE';
  const showValue = (data?.items ?? []).some((r) => r.value != null);

  return (
    <>
      <PageHeader title="Inventory" subtitle={atStore ? `Stock of ${ctx.store?.name}` : 'Stock across your stores'}
        actions={atStore && can('INVENTORY_OPENING') && (
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => navigate('/inventory/documents/new?type=OPENING')}>
            Opening stock
          </Button>
        )} />
      <InventoryTabs />
      <ServerDataTable<StockItem>
        data={data} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }}
        searchPlaceholder="Search product name, generic name or code"
        rowKey={(r) => `${r.storeId}-${r.productId}`}
        onRowClick={(r) => navigate(`/inventory/products/${r.productId}`)}
        emptyMessage={q ? 'No products match the search' : 'No stock yet. Enter opening stock to start.'}
        toolbar={
          <TextField select size="small" label="Show" value={filter} onChange={(e) => { setFilter(e.target.value); setPage(0); }} sx={{ minWidth: 220 }}>
            {FILTERS.map((f) => <MenuItem key={f.value} value={f.value}>{f.label}</MenuItem>)}
          </TextField>
        }
        columns={[
          {
            key: 'product', header: 'Product',
            render: (r) => (
              <Stack>
                <Typography variant="body2" fontWeight={600}>{r.productName}{r.strength ? ` ${r.strength}` : ''}</Typography>
                <Typography variant="caption" color="text.secondary">{r.productCode}</Typography>
              </Stack>
            ),
          },
          ...(atStore ? [] : [{ key: 'store', header: 'Store', render: (r: StockItem) => r.storeName }]),
          {
            key: 'qty', header: 'In stock', align: 'right',
            render: (r) => <Typography variant="body2" fontWeight={600}>{formatQty(r.quantity)} {r.packUnitCode}</Typography>,
          },
          { key: 'saleable', header: 'Saleable', align: 'right', render: (r) => formatQty(r.saleableQuantity) },
          { key: 'batches', header: 'Batches', align: 'right', render: (r) => r.batchCount },
          { key: 'expiry', header: 'Next expiry', render: (r) => formatDate(r.nearestExpiry, 'MMM YYYY') },
          {
            key: 'flags', header: 'Alerts',
            render: (r) => (
              <Stack direction="row" spacing={0.5}>
                {r.lowStock && <Chip size="small" color="warning" label="Low" />}
                {r.expiredQuantity > 0 && <Chip size="small" color="error" label={`${formatQty(r.expiredQuantity)} expired`} />}
              </Stack>
            ),
          },
          ...(showValue ? [{ key: 'value', header: 'Value (avg cost)', align: 'right' as const, render: (r: StockItem) => formatMoney(r.value) }] : []),
        ]}
      />
    </>
  );
}
