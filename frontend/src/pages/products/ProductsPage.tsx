import { Button, Chip, MenuItem, Stack, TextField, Tooltip, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import SettingsOutlinedIcon from '@mui/icons-material/SettingsOutlined';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import UploadFileIcon from '@mui/icons-material/UploadFile';
import { useCallback, useState } from 'react';
import { ProductImportDialog } from '@/features/pharmacy/ProductImportDialog';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { manufacturerApi, productApi, productCategoryApi } from '@/api/endpoints';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { StatusChip } from '@/components/common/StatusChip';
import { ServerDataTable } from '@/components/tables/ServerDataTable';
import { formatMoney } from '@/utils/format';
import { SCHEDULES } from '@/validations/pharmacy';
import type { ProductListItem } from '@/types/api';

/** The organization's shared catalogue; in a store context prices are that store's prices. */
export function ProductsPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const [params, setParams] = useSearchParams();
  const q = params.get('q') ?? '';
  const categoryId = params.get('categoryId') ?? '';
  const manufacturerId = params.get('manufacturerId') ?? '';
  const schedule = params.get('schedule') ?? '';
  const status = params.get('status') ?? 'ACTIVE';
  const page = Number(params.get('page') ?? 0);
  const size = Number(params.get('size') ?? 25);
  const atStore = !!ctx.selection?.storeId;
  const [importing, setImporting] = useState(false);

  const update = useCallback((changes: Record<string, string | number>) => {
    setParams((prev) => {
      const next = new URLSearchParams(prev);
      for (const [k, v] of Object.entries(changes)) {
        if (v === '' || v === undefined) next.delete(k); else next.set(k, String(v));
      }
      if (!('page' in changes)) next.delete('page');
      return next;
    }, { replace: true });
  }, [setParams]);

  const query = { q: q || undefined, categoryId: categoryId || undefined, manufacturerId: manufacturerId || undefined,
    schedule: schedule || undefined, status: status === 'ALL' ? undefined : status, page, size };
  const products = useQuery({
    queryKey: ['products', ctx.contextKey, query],
    queryFn: () => productApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const categories = useQuery({ queryKey: ['product-categories', ctx.selection?.organizationId], queryFn: productCategoryApi.list, enabled: ctx.ready });
  const manufacturers = useQuery({
    queryKey: ['manufacturers', ctx.selection?.organizationId, 'filter'],
    queryFn: () => manufacturerApi.list({ size: 100 }),
    enabled: ctx.ready,
  });

  const filter = (label: string, value: string, key: string, options: { value: string; label: string }[]) => (
    <TextField select size="small" label={label} value={value} onChange={(e) => update({ [key]: e.target.value })} sx={{ minWidth: 160 }}>
      {options.map((o) => <MenuItem key={o.value} value={o.value}>{o.label}</MenuItem>)}
    </TextField>
  );

  return (
    <>
      <PageHeader
        title="Products"
        subtitle={atStore ? 'Shared catalogue with this store’s prices' : 'Catalogue shared by all stores'}
        actions={
          <Stack direction="row" spacing={1}>
            <Button startIcon={<SettingsOutlinedIcon />} onClick={() => navigate('/products/setup')}>Product setup</Button>
            {can('PRODUCT_MANAGE') && (
              <Button startIcon={<UploadFileIcon />} onClick={() => setImporting(true)}>Import</Button>
            )}
            {can('PRODUCT_MANAGE') && (
              <Button variant="contained" startIcon={<AddIcon />} onClick={() => navigate('/products/new')}>Add product</Button>
            )}
          </Stack>
        }
      />
      <ServerDataTable<ProductListItem>
        data={products.data}
        loading={products.isFetching}
        error={products.error}
        page={page}
        pageSize={size}
        onPageChange={(p) => update({ page: p })}
        onPageSizeChange={(s) => update({ size: s })}
        search={q}
        onSearchChange={(term) => update({ q: term })}
        searchPlaceholder="Search name, generic name, code or barcode"
        rowKey={(p) => p.id}
        onRowClick={(p) => navigate(`/products/${p.id}`)}
        emptyMessage={q ? 'No products match the search' : 'No products yet'}
        toolbar={
          <>
            {filter('Category', categoryId, 'categoryId', [{ value: '', label: 'All categories' },
              ...(categories.data ?? []).map((c) => ({ value: c.id, label: c.parentName ? `${c.parentName} › ${c.name}` : c.name }))])}
            {filter('Manufacturer', manufacturerId, 'manufacturerId', [{ value: '', label: 'All manufacturers' },
              ...(manufacturers.data?.items ?? []).map((m) => ({ value: m.id, label: m.name }))])}
            {filter('Schedule', schedule, 'schedule', [{ value: '', label: 'All schedules' }, ...SCHEDULES])}
            {filter('Status', status, 'status', [{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Inactive' }, { value: 'ALL', label: 'All' }])}
          </>
        }
        columns={[
          { key: 'code', header: 'Code', render: (p) => p.code, width: 110 },
          {
            key: 'name', header: 'Product', render: (p) => (
              <>
                <Typography variant="body2" fontWeight={600}>{p.name}{p.strength ? ` ${p.strength}` : ''}</Typography>
                <Typography variant="caption" color="text.secondary">
                  {[p.genericName, p.manufacturerName].filter(Boolean).join(' · ') || '-'}
                </Typography>
              </>
            ),
          },
          { key: 'pack', header: 'Pack', render: (p) => `${p.unitsPerPack > 1 ? `${p.unitsPerPack} / ` : ''}${p.packUnitCode}` },
          { key: 'mrp', header: 'MRP', align: 'right', render: (p) => formatMoney(p.mrp) },
          {
            key: 'price', header: atStore ? 'Store price' : 'Price', align: 'right', render: (p) => (
              <Tooltip title={p.priceOverridden ? 'Store price (catalogue ' + formatMoney(p.sellingPrice) + ')' : ''}>
                <span>{formatMoney(p.price)}{p.priceOverridden ? ' *' : ''}</span>
              </Tooltip>
            ),
          },
          { key: 'gst', header: 'GST', align: 'right', render: (p) => `${p.gstRate}%` },
          {
            key: 'schedule', header: 'Schedule', render: (p) => p.schedule === 'NONE' ? '-' : (
              <Chip size="small" color={p.prescriptionRequired ? 'warning' : 'default'} label={p.schedule === 'NARCOTIC' ? 'NDPS' : p.schedule} />
            ),
          },
          {
            key: 'status', header: 'Status', render: (p) => atStore && p.status === 'ACTIVE' && !p.sellable
              ? <Chip size="small" variant="outlined" label="Not sold here" /> : <StatusChip status={p.status} />,
          },
        ]}
      />
      <ProductImportDialog open={importing} onClose={() => setImporting(false)} />
    </>
  );
}
