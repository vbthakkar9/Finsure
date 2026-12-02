import { Button, Stack, Typography } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { useParams, Link as RouterLink } from 'react-router-dom';
import { productApi } from '@/api/endpoints';
import { useBusinessContext } from '@/context/BusinessContext';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { BatchesTable, InventoryTabs, LedgerTable } from '@/features/inventory/InventoryParts';

/** Batches and stock ledger of one product. */
export function ProductStockPage() {
  const { productId = '' } = useParams();
  const ctx = useBusinessContext();
  const { data: product, error, refetch } = useQuery({
    queryKey: ['product', productId, ctx.contextKey],
    queryFn: () => productApi.get(productId),
    enabled: ctx.ready,
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!product) return <TableSkeleton />;
  return (
    <>
      <PageHeader title={`${product.name}${product.strength ? ` ${product.strength}` : ''}`}
        subtitle={`${product.code} · stock in ${product.packUnitCode} of ${product.unitsPerPack} ${product.baseUnitCode}`}
        actions={<Button component={RouterLink} to={`/products/${product.id}`} variant="outlined">Product details</Button>} />
      <InventoryTabs />
      <ProductStockPanel productId={product.id} />
    </>
  );
}

export function ProductStockPanel({ productId }: { productId: string }) {
  return (
    <Stack spacing={3}>
      <Stack spacing={1}>
        <Typography variant="subtitle1" fontWeight={600}>Batches</Typography>
        <BatchesTable productId={productId} />
      </Stack>
      <Stack spacing={1}>
        <Typography variant="subtitle1" fontWeight={600}>Stock ledger</Typography>
        <LedgerTable productId={productId} showProduct={false} />
      </Stack>
    </Stack>
  );
}
