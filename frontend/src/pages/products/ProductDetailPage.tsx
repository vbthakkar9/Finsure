import { Button, Card, CardContent, Chip, Grid, Stack, Tab, Tabs, Typography } from '@mui/material';
import EditOutlinedIcon from '@mui/icons-material/EditOutlined';
import { useQuery } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { productApi } from '@/api/endpoints';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { BarcodesPanel } from '@/features/pharmacy/BarcodesPanel';
import { StorePricesPanel } from '@/features/pharmacy/StorePricesPanel';
import { ProductHistoryPanel } from '@/features/pharmacy/ProductHistoryPanel';
import { ProductStockPanel } from '@/pages/inventory/ProductStockPage';
import { formatMoney, humanize } from '@/utils/format';
import { SCHEDULES } from '@/validations/pharmacy';
import type { Product } from '@/types/api';

export function ProductDetailPage() {
  const { productId = '' } = useParams();
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const [tab, setTab] = useState(0);
  const { data: product, error, refetch } = useQuery({
    queryKey: ['product', productId, ctx.contextKey],
    queryFn: () => productApi.get(productId),
    enabled: ctx.ready,
  });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!product) return <TableSkeleton />;
  const canManage = can('PRODUCT_MANAGE');
  const canViewStock = can('INVENTORY_VIEW');

  return (
    <>
      <PageHeader
        title={`${product.name}${product.strength ? ` ${product.strength}` : ''}`}
        subtitle={[product.code, product.genericName, product.manufacturerName].filter(Boolean).join(' · ')}
        actions={
          <Stack direction="row" spacing={1} alignItems="center">
            {product.prescriptionRequired && <Chip size="small" color="warning" label="Prescription" />}
            <StatusChip status={product.status} />
            {canManage && (
              <Button variant="outlined" startIcon={<EditOutlinedIcon />} onClick={() => navigate(`/products/${product.id}/edit`)}>Edit</Button>
            )}
          </Stack>
        }
      />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
        <Tab label="Details" />
        <Tab label={`Barcodes (${product.barcodes.length})`} />
        <Tab label="Store prices" />
        <Tab label="History" />
        {canViewStock && <Tab label="Stock" />}
      </Tabs>
      {tab === 0 && <ProductDetails product={product} />}
      {tab === 1 && <BarcodesPanel product={product} canManage={canManage} />}
      {tab === 2 && <StorePricesPanel product={product} />}
      {tab === 3 && <ProductHistoryPanel productId={product.id} />}
      {tab === 4 && canViewStock && <ProductStockPanel productId={product.id} />}
    </>
  );
}

function ProductDetails({ product: p }: { product: Product }) {
  const schedule = SCHEDULES.find((s) => s.value === p.schedule)?.label ?? p.schedule;
  return (
    <Grid container spacing={2}>
      <Grid size={{ xs: 12, md: 6 }}>
        <InfoCard title="Product" rows={[
          ['Type', humanize(p.productType)],
          ['Dosage form', p.dosageForm ? humanize(p.dosageForm) : '-'],
          ['Category', p.categoryName ?? '-'],
          ['Manufacturer', p.manufacturerName ?? '-'],
          ['Composition', p.composition ?? '-'],
          ['Pack', `${p.unitsPerPack} ${p.baseUnitCode} per ${p.packUnitCode}${p.allowLooseSale ? ' · loose sale allowed' : ''}`],
          ['Schedule', schedule],
        ]} />
      </Grid>
      <Grid size={{ xs: 12, md: 6 }}>
        <InfoCard title="Prices and GST (per pack)" rows={[
          ['MRP', formatMoney(p.mrp)],
          ['Selling price', formatMoney(p.sellingPrice)],
          ...(p.store ? [['This store', <>{formatMoney(p.store.sellingPrice)}{p.store.priceOverridden ? ' (store price)' : ''}{!p.store.sellable ? ' · not sold here' : ''}</>] as [string, ReactNode]] : []),
          ['Purchase price', formatMoney(p.purchasePrice)],
          ['PTR / PTS', `${formatMoney(p.ptr)} / ${formatMoney(p.pts)}`],
          ['GST', `${p.taxCategoryName} (${p.gstRate}%)`],
          ['HSN', p.hsnCode],
        ]} />
      </Grid>
    </Grid>
  );
}

function InfoCard({ title, rows }: { title: string; rows: [string, ReactNode][] }) {
  return (
    <Card variant="outlined">
      <CardContent>
        <Typography variant="subtitle1" fontWeight={600} gutterBottom>{title}</Typography>
        <Stack spacing={1}>
          {rows.map(([label, value]) => (
            <Stack key={label} direction="row" spacing={2}>
              <Typography variant="body2" color="text.secondary" sx={{ width: 140, flexShrink: 0 }}>{label}</Typography>
              <Typography variant="body2">{value}</Typography>
            </Stack>
          ))}
        </Stack>
      </CardContent>
    </Card>
  );
}
