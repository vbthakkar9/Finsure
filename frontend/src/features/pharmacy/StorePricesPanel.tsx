import {
  Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Grid, Paper, Stack, Table, TableBody,
  TableCell, TableContainer, TableHead, TableRow, Typography,
} from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useSnackbar } from 'notistack';
import { productApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { applyServerErrors } from '@/api/formErrors';
import { useBusinessContext } from '@/context/BusinessContext';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { FormSwitch, FormTextField } from '@/components/forms/FormFields';
import { formatMoney } from '@/utils/format';
import { storeSettingSchema, toNumber, type StoreSettingForm } from '@/validations/pharmacy';
import type { Product, StoreProductSetting } from '@/types/api';

const str = (v: number | string | null | undefined) => (v == null ? '' : String(v));

/**
 * The product in each store the user can access: price, stock levels and availability.
 * Editing is offered only where the user holds PRODUCT_PRICE_MANAGE at that store.
 */
export function StorePricesPanel({ product }: { product: Product }) {
  const ctx = useBusinessContext();
  const [editing, setEditing] = useState<StoreProductSetting | null>(null);
  const { data, error, refetch } = useQuery({
    queryKey: ['product-store-settings', product.id, ctx.contextKey],
    queryFn: () => productApi.storeSettings(product.id),
    enabled: ctx.ready,
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return <TableSkeleton />;

  return (
    <>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
        Catalogue price {formatMoney(product.sellingPrice)} · MRP {formatMoney(product.mrp)}. A store price must not exceed the MRP.
      </Typography>
      <TableContainer component={Paper} variant="outlined">
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>Store</TableCell>
              <TableCell align="right">Price</TableCell>
              <TableCell align="right">Min stock</TableCell>
              <TableCell align="right">Reorder level / qty</TableCell>
              <TableCell>Shelf</TableCell>
              <TableCell>Sold here</TableCell>
              <TableCell />
            </TableRow>
          </TableHead>
          <TableBody>
            {data.map((s) => (
              <TableRow key={s.storeId}>
                <TableCell><Typography variant="body2" fontWeight={600}>{s.storeName}</Typography>
                  <Typography variant="caption" color="text.secondary">{s.storeCode}</Typography></TableCell>
                <TableCell align="right">
                  {formatMoney(s.effectivePrice)}{' '}
                  {s.sellingPrice != null && <Chip size="small" variant="outlined" label="Store price" />}
                </TableCell>
                <TableCell align="right">{s.minStock ?? '-'}</TableCell>
                <TableCell align="right">{s.reorderLevel ?? '-'} / {s.reorderQuantity ?? '-'}</TableCell>
                <TableCell>{s.shelfLocation ?? '-'}</TableCell>
                <TableCell>{s.active ? 'Yes' : <Chip size="small" label="No" />}</TableCell>
                <TableCell align="right">
                  {s.canManage && <Button size="small" onClick={() => setEditing(s)} aria-label={`Edit ${s.storeName}`}>Edit</Button>}
                </TableCell>
              </TableRow>
            ))}
            {data.length === 0 && (
              <TableRow><TableCell colSpan={7}><Typography variant="body2" color="text.secondary">No stores accessible.</Typography></TableCell></TableRow>
            )}
          </TableBody>
        </Table>
      </TableContainer>
      {editing && <StoreSettingDialog product={product} setting={editing} onClose={() => setEditing(null)} />}
    </>
  );
}

function StoreSettingDialog({ product, setting, onClose }: { product: Product; setting: StoreProductSetting; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { control, handleSubmit, setError } = useForm<StoreSettingForm>({
    resolver: zodResolver(storeSettingSchema),
    defaultValues: {
      sellingPrice: str(setting.sellingPrice), minStock: str(setting.minStock), reorderLevel: str(setting.reorderLevel),
      reorderQuantity: str(setting.reorderQuantity), shelfLocation: str(setting.shelfLocation), active: setting.active,
    },
  });
  const done = (message: string) => {
    enqueueSnackbar(message, { variant: 'success' });
    queryClient.invalidateQueries({ queryKey: ['product-store-settings', product.id] });
    queryClient.invalidateQueries({ queryKey: ['product', product.id] });
    queryClient.invalidateQueries({ queryKey: ['products'] });
    onClose();
  };
  const save = useMutation({
    mutationFn: (v: StoreSettingForm) => productApi.saveStoreSetting(product.id, setting.storeId, {
      sellingPrice: toNumber(v.sellingPrice) ?? null, minStock: toNumber(v.minStock) ?? null,
      reorderLevel: toNumber(v.reorderLevel) ?? null, reorderQuantity: toNumber(v.reorderQuantity) ?? null,
      active: v.active, shelfLocation: v.shelfLocation || undefined, version: setting.version,
    }),
    onSuccess: () => done(`Saved for ${setting.storeName}`),
    onError: (e) => { applyServerErrors(e, setError, ['sellingPrice', 'minStock', 'reorderLevel', 'reorderQuantity', 'shelfLocation']); },
  });
  const reset = useMutation({
    mutationFn: () => productApi.resetStoreSetting(product.id, setting.storeId),
    onSuccess: () => done(`${setting.storeName} uses the catalogue values again`),
  });
  const error = save.error ?? reset.error;
  const busy = save.isPending || reset.isPending;

  return (
    <Dialog open onClose={busy ? undefined : onClose} maxWidth="sm" fullWidth>
      <form onSubmit={handleSubmit((v) => save.mutate(v))} noValidate>
        <DialogTitle>{product.name} at {setting.storeName}</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {error && <Alert severity="error">{errorMessage(error)}</Alert>}
            <Grid container spacing={2}>
              <Grid size={{ xs: 12, sm: 6 }}>
                <FormTextField control={control} name="sellingPrice" label="Store selling price" fullWidth inputMode="decimal"
                  helperText={`Empty = catalogue price ${formatMoney(product.sellingPrice)}; at most MRP ${formatMoney(product.mrp)}`} />
              </Grid>
              <Grid size={{ xs: 12, sm: 6 }}><FormTextField control={control} name="shelfLocation" label="Shelf location" fullWidth /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="minStock" label="Minimum stock (packs)" fullWidth inputMode="decimal" /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="reorderLevel" label="Reorder level (packs)" fullWidth inputMode="decimal" /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="reorderQuantity" label="Reorder quantity (packs)" fullWidth inputMode="decimal" /></Grid>
            </Grid>
            <FormSwitch control={control} name="active" label="Sold in this store" />
          </Stack>
        </DialogContent>
        <DialogActions>
          {setting.overridden && <Button color="inherit" onClick={() => reset.mutate()} disabled={busy} sx={{ mr: 'auto' }}>Use catalogue values</Button>}
          <Button onClick={onClose} disabled={busy}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={busy}>Save</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
