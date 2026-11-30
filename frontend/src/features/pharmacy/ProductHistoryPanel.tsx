import { Button, Card, CardContent, Stack, Typography } from '@mui/material';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { productApi } from '@/api/endpoints';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { formatDateTime, humanize } from '@/utils/format';
import type { ProductHistoryEntry } from '@/types/api';

const IGNORED = new Set(['version', 'updatedAt', 'createdAt', 'barcodes', 'store', 'canManage']);

/** Field-level differences between the before and after snapshots of an audit entry. */
export function changedFields(entry: ProductHistoryEntry): { field: string; from: string; to: string }[] {
  const before = entry.before ?? {};
  const after = entry.after ?? {};
  const keys = new Set([...Object.keys(before), ...Object.keys(after)]);
  const show = (v: unknown) => (v == null || v === '' ? '—' : typeof v === 'object' ? JSON.stringify(v) : String(v));
  return [...keys]
    .filter((k) => !IGNORED.has(k) && !k.endsWith('Id') && JSON.stringify(before[k]) !== JSON.stringify(after[k]))
    .map((k) => ({ field: k, from: show(before[k]), to: show(after[k]) }));
}

function summary(entry: ProductHistoryEntry): string {
  const barcode = entry.details?.barcode;
  switch (entry.action) {
    case 'PRODUCT_CREATED': return 'Product created';
    case 'PRODUCT_BARCODE_ADDED': return `Barcode ${barcode} added`;
    case 'PRODUCT_BARCODE_REMOVED': return `Barcode ${barcode} removed`;
    case 'PRODUCT_BARCODE_PRIMARY': return `Barcode ${barcode} made primary`;
    case 'STORE_PRODUCT_UPDATED': return `Store settings changed${entry.storeName ? ` at ${entry.storeName}` : ''}`;
    case 'STORE_PRODUCT_RESET': return `Store settings removed${entry.storeName ? ` at ${entry.storeName}` : ''}`;
    default: return humanize(entry.action);
  }
}

/** Who changed what and when: the product, its barcodes and its store settings. */
export function ProductHistoryPanel({ productId }: { productId: string }) {
  const [page, setPage] = useState(0);
  const { data, error, refetch, isFetching } = useQuery({
    queryKey: ['product-history', productId, page],
    queryFn: () => productApi.history(productId, page, 20),
    placeholderData: keepPreviousData,
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return <TableSkeleton />;

  return (
    <Stack spacing={1}>
      {data.items.map((entry) => {
        const changes = entry.action === 'PRODUCT_CREATED' ? [] : changedFields(entry);
        return (
          <Card key={entry.id} variant="outlined">
            <CardContent sx={{ py: 1.5, '&:last-child': { pb: 1.5 } }}>
              <Stack direction={{ xs: 'column', sm: 'row' }} justifyContent="space-between" spacing={1}>
                <Typography variant="body2" fontWeight={600}>{summary(entry)}</Typography>
                <Typography variant="caption" color="text.secondary">
                  {entry.actorName ?? 'System'} · {formatDateTime(entry.at)}
                </Typography>
              </Stack>
              {changes.map((c) => (
                <Typography key={c.field} variant="body2" color="text.secondary">
                  {humanize(c.field.replace(/([A-Z])/g, '_$1'))}: {c.from} → {c.to}
                </Typography>
              ))}
            </CardContent>
          </Card>
        );
      })}
      {data.items.length === 0 && <Typography variant="body2" color="text.secondary">No changes recorded.</Typography>}
      {data.totalPages > 1 && (
        <Stack direction="row" spacing={1} justifyContent="center">
          <Button disabled={page === 0 || isFetching} onClick={() => setPage((p) => p - 1)}>Newer</Button>
          <Typography variant="body2" sx={{ alignSelf: 'center' }}>Page {page + 1} of {data.totalPages}</Typography>
          <Button disabled={page + 1 >= data.totalPages || isFetching} onClick={() => setPage((p) => p + 1)}>Older</Button>
        </Stack>
      )}
    </Stack>
  );
}
