import {
  Alert, Button, Card, CardContent, Chip, IconButton, List, ListItem, ListItemText, Stack, TextField, Tooltip, Typography,
} from '@mui/material';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import StarBorderIcon from '@mui/icons-material/StarBorder';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useSnackbar } from 'notistack';
import { productApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { formatDate } from '@/utils/format';
import { isValidBarcode } from '@/utils/barcode';
import type { Barcode, Product } from '@/types/api';

const TYPE_LABELS: Record<string, string> = { EAN13: 'EAN-13', EAN8: 'EAN-8', UPC: 'UPC-A', INTERNAL: 'In-store', OTHER: 'Other' };

/** Barcodes of a product: add a manufacturer code, generate an in-store code, choose the primary one. */
export function BarcodesPanel({ product, canManage }: { product: Product; canManage: boolean }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [code, setCode] = useState('');
  const [touched, setTouched] = useState(false);
  const [removing, setRemoving] = useState<Barcode | null>(null);
  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: ['product', product.id] });
    queryClient.invalidateQueries({ queryKey: ['products'] });
  };
  const onError = (e: unknown) => enqueueSnackbar(errorMessage(e), { variant: 'error' });

  const add = useMutation({
    mutationFn: () => productApi.addBarcode(product.id, code.trim().toUpperCase()),
    onSuccess: () => { enqueueSnackbar('Barcode added', { variant: 'success' }); setCode(''); setTouched(false); refresh(); },
  });
  const generate = useMutation({
    mutationFn: () => productApi.generateBarcode(product.id),
    onSuccess: (list) => { enqueueSnackbar(`Barcode ${list[list.length - 1].barcode} generated`, { variant: 'success' }); refresh(); },
    onError,
  });
  const primary = useMutation({
    mutationFn: (b: Barcode) => productApi.makePrimaryBarcode(product.id, b.id),
    onSuccess: refresh,
    onError,
  });
  const remove = useMutation({
    mutationFn: (b: Barcode) => productApi.removeBarcode(product.id, b.id),
    onSuccess: () => { enqueueSnackbar('Barcode removed', { variant: 'success' }); setRemoving(null); refresh(); },
    onError: (e) => { setRemoving(null); onError(e); },
  });

  const value = code.trim().toUpperCase();
  const invalid = touched && value !== '' && !isValidBarcode(value);

  return (
    <Card variant="outlined">
      <CardContent>
        <Stack spacing={2}>
          {product.barcodes.length === 0 ? (
            <Typography variant="body2" color="text.secondary">No barcode yet. Scan the manufacturer barcode or generate an in-store one.</Typography>
          ) : (
            <List dense disablePadding>
              {product.barcodes.map((b) => (
                <ListItem key={b.id} divider secondaryAction={canManage && (
                  <Stack direction="row">
                    {!b.primary && (
                      <Tooltip title="Make primary">
                        <IconButton aria-label={`Make ${b.barcode} primary`} onClick={() => primary.mutate(b)} disabled={primary.isPending}>
                          <StarBorderIcon />
                        </IconButton>
                      </Tooltip>
                    )}
                    <Tooltip title="Remove">
                      <IconButton aria-label={`Remove ${b.barcode}`} onClick={() => setRemoving(b)}><DeleteOutlineIcon /></IconButton>
                    </Tooltip>
                  </Stack>
                )}>
                  <ListItemText
                    primary={<Stack direction="row" spacing={1} alignItems="center">
                      <Typography fontFamily="monospace">{b.barcode}</Typography>
                      {b.primary && <Chip size="small" color="primary" label="Primary" />}
                    </Stack>}
                    secondary={`${TYPE_LABELS[b.barcodeType] ?? b.barcodeType} · added ${formatDate(b.createdAt)}`}
                  />
                </ListItem>
              ))}
            </List>
          )}
          {canManage && (
            <>
              {add.error && <Alert severity="error">{errorMessage(add.error)}</Alert>}
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'flex-start' }}>
                <TextField
                  label="Barcode"
                  value={code}
                  onChange={(e) => setCode(e.target.value)}
                  onBlur={() => setTouched(true)}
                  onKeyDown={(e) => { if (e.key === 'Enter' && value && isValidBarcode(value)) { e.preventDefault(); add.mutate(); } }}
                  error={invalid}
                  helperText={invalid ? 'Invalid barcode (EAN/UPC need a valid check digit)' : 'Scan or type the code'}
                  sx={{ minWidth: 260 }}
                />
                <Button variant="contained" onClick={() => { setTouched(true); if (value && isValidBarcode(value)) add.mutate(); }}
                  disabled={add.isPending || !value} sx={{ mt: { sm: 1 } }}>Add barcode</Button>
                <Button onClick={() => generate.mutate()} disabled={generate.isPending} sx={{ mt: { sm: 1 } }}>Generate in-store barcode</Button>
              </Stack>
            </>
          )}
        </Stack>
      </CardContent>
      <ConfirmDialog
        open={!!removing}
        title="Remove barcode"
        message={`Remove ${removing?.barcode} from ${product.name}?`}
        confirmLabel="Remove"
        destructive
        busy={remove.isPending}
        onConfirm={() => removing && remove.mutate(removing)}
        onClose={() => setRemoving(null)}
      />
    </Card>
  );
}
