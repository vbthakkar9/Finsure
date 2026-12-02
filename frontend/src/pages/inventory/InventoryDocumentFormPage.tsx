import {
  Alert, Box, Button, Card, CardContent, Grid, IconButton, MenuItem, Paper, Stack, Table, TableBody, TableCell,
  TableContainer, TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import dayjs from 'dayjs';
import { useEffect, useState } from 'react';
import { useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { productCategoryApi } from '@/api/endpoints';
import { inventoryDocApi } from '@/api/inventory';
import { ApiError, errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { BatchSelect, ProductSearch, StoreRequiredHint } from '@/features/inventory/InventoryParts';
import {
  DOC_TYPES, DOC_TYPE_LABEL, DOC_TYPE_PERMISSION, REASONS, emptyLine, fieldKey, toInput, validateDocument,
  type DraftLine,
} from '@/features/inventory/documentRules';
import type { InventoryDoc, InventoryDocType } from '@/types/inventory';

function fromDoc(doc: InventoryDoc): DraftLine[] {
  const s = (v: number | string | null) => (v == null ? '' : String(v));
  return doc.lines.map((l) => ({
    ...emptyLine(),
    productId: l.productId, productLabel: `${l.productName}${l.strength ? ` ${l.strength}` : ''}`,
    allowLooseSale: l.allowLooseSale, batchId: l.batchId ?? '', batchLabel: l.batchNo ?? '',
    available: l.currentQuantity, batchNo: l.batchId ? '' : s(l.batchNo), mfgDate: l.batchId ? '' : s(l.mfgDate),
    expiryDate: l.batchId ? '' : s(l.expiryDate), mrp: l.batchId ? '' : s(l.mrp), costPrice: l.batchId ? '' : s(l.costPrice),
    sellingPrice: l.batchId ? '' : s(l.sellingPrice), quantity: s(l.quantity), reasonCode: l.reasonCode ?? '',
    remarks: s(l.remarks),
  }));
}

/** Create or edit a draft stock document in the selected store. */
export function InventoryDocumentFormPage() {
  const { docId } = useParams();
  const [params] = useSearchParams();
  const ctx = useBusinessContext();
  const existing = useQuery({
    queryKey: ['inventory-doc', docId],
    queryFn: () => inventoryDocApi.get(docId!),
    enabled: ctx.ready && !!docId,
  });
  if (docId) {
    if (existing.error) return <ErrorState error={existing.error} onRetry={existing.refetch} />;
    if (!existing.data) return <TableSkeleton />;
    return <DocumentForm type={existing.data.docType} doc={existing.data} />;
  }
  const type = params.get('type') as InventoryDocType | null;
  if (!type || !DOC_TYPES.some((t) => t.value === type)) return <ErrorState error={new Error('Unknown document type')} />;
  return <DocumentForm type={type} />;
}

function DocumentForm({ type, doc }: { type: InventoryDocType; doc?: InventoryDoc }) {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { can, loading } = usePermissions();
  const [lines, setLines] = useState<DraftLine[]>(() => (doc ? fromDoc(doc) : type === 'COUNT' ? [] : [emptyLine()]));
  const [reason, setReason] = useState(doc?.reason ?? '');
  const [remarks, setRemarks] = useState(doc?.remarks ?? '');
  const [targetStoreId, setTargetStoreId] = useState(doc?.targetStoreId ?? '');
  const [countCategoryId, setCountCategoryId] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const today = dayjs().format('YYYY-MM-DD');
  const categories = useQuery({
    queryKey: ['product-categories', ctx.selection?.organizationId],
    queryFn: productCategoryApi.list,
    enabled: ctx.ready && type === 'COUNT',
  });

  useEffect(() => { setErrors({}); }, [type]);

  const mutation = useMutation({
    mutationFn: () => {
      const input = toInput(type, lines, { reason, remarks, targetStoreId, countCategoryId, version: doc?.version });
      return doc ? inventoryDocApi.update(doc.id, input) : inventoryDocApi.create(input);
    },
    onSuccess: (saved) => {
      enqueueSnackbar(`${DOC_TYPE_LABEL[saved.docType]} ${saved.docNo} saved as draft`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['inventory-docs'] });
      queryClient.setQueryData(['inventory-doc', saved.id], saved);
      navigate(`/inventory/documents/${saved.id}`, { replace: true });
    },
    onError: (e) => {
      if (e instanceof ApiError && e.fieldErrors.length) {
        setErrors(Object.fromEntries(e.fieldErrors.map((fe) => [fieldKey(fe.field), fe.message])));
      }
    },
  });

  if (ctx.level !== 'STORE') {
    return (
      <>
        <PageHeader title={doc ? `Edit ${doc.docNo}` : `New ${DOC_TYPE_LABEL[type].toLowerCase()}`} />
        <StoreRequiredHint action="work with stock documents" />
      </>
    );
  }
  if (doc && ctx.store && doc.storeId !== ctx.store.id) {
    return <Alert severity="warning">This document belongs to {doc.storeName}. Select that store to edit it.</Alert>;
  }
  if (!loading && !can(DOC_TYPE_PERMISSION[type])) {
    return <Alert severity="warning">You don't have permission to create this kind of document in this store.</Alert>;
  }

  const update = (key: string, patch: Partial<DraftLine>) =>
    setLines((all) => all.map((l) => (l.key === key ? { ...l, ...patch } : l)));
  const err = (i: number, field: string) => errors[`lines.${i}.${field}`];
  const save = () => {
    const found = validateDocument(type, lines, today, targetStoreId);
    setErrors(found);
    if (Object.keys(found).length === 0) mutation.mutate();
  };
  const otherStores = (ctx.organization?.stores ?? []).filter((s) => s.id !== ctx.store?.id && s.status === 'ACTIVE');
  const generalError = mutation.error && !(mutation.error instanceof ApiError && mutation.error.fieldErrors.some((fe) => errors[fieldKey(fe.field)]));

  return (
    <>
      <PageHeader title={doc ? `Edit ${doc.docNo}` : `New ${DOC_TYPE_LABEL[type].toLowerCase()}`}
        subtitle={`${ctx.store?.name} · ${DOC_TYPES.find((t) => t.value === type)?.description}`} />
      <Stack spacing={2}>
        {generalError && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
        <Card variant="outlined">
          <CardContent>
            <Grid container spacing={2}>
              {type === 'TRANSFER' && (
                <Grid size={{ xs: 12, sm: 4 }}>
                  <TextField select fullWidth size="small" label="Transfer to" required value={targetStoreId}
                    onChange={(e) => setTargetStoreId(e.target.value)}
                    error={!!errors.targetStoreId} helperText={errors.targetStoreId ?? (otherStores.length === 0 ? 'The organization has no other active store' : undefined)}>
                    {otherStores.map((s) => <MenuItem key={s.id} value={s.id}>{s.name}</MenuItem>)}
                  </TextField>
                </Grid>
              )}
              {type === 'COUNT' && !doc && (
                <Grid size={{ xs: 12, sm: 4 }}>
                  <TextField select fullWidth size="small" label="Count" value={countCategoryId}
                    onChange={(e) => setCountCategoryId(e.target.value)}
                    helperText="The count lists every batch in stock (of the category)">
                    <MenuItem value="">All products</MenuItem>
                    {(categories.data ?? []).filter((c) => c.status === 'ACTIVE').map((c) => (
                      <MenuItem key={c.id} value={c.id}>{c.parentName ? `${c.parentName} › ${c.name}` : c.name}</MenuItem>
                    ))}
                  </TextField>
                </Grid>
              )}
              <Grid size={{ xs: 12, sm: type === 'TRANSFER' || (type === 'COUNT' && !doc) ? 4 : 6 }}>
                <TextField fullWidth size="small" label="Reason" value={reason} onChange={(e) => setReason(e.target.value)}
                  slotProps={{ htmlInput: { maxLength: 500 } }} />
              </Grid>
              <Grid size={{ xs: 12, sm: type === 'TRANSFER' || (type === 'COUNT' && !doc) ? 4 : 6 }}>
                <TextField fullWidth size="small" label="Remarks" value={remarks} onChange={(e) => setRemarks(e.target.value)}
                  slotProps={{ htmlInput: { maxLength: 1000 } }} />
              </Grid>
            </Grid>
          </CardContent>
        </Card>

        {type !== 'COUNT' && (
          <TableContainer component={Paper} variant="outlined">
            <Table size="small" aria-label="Lines">
              <TableHead>
                <TableRow>
                  <TableCell sx={{ minWidth: 240 }}>Product</TableCell>
                  {type === 'OPENING' ? (
                    <>
                      <TableCell>Batch no.</TableCell>
                      <TableCell>Mfg date</TableCell>
                      <TableCell>Expiry</TableCell>
                      <TableCell>MRP</TableCell>
                      <TableCell>Cost / pack</TableCell>
                      <TableCell>Selling</TableCell>
                    </>
                  ) : <TableCell sx={{ minWidth: 260 }}>Batch</TableCell>}
                  <TableCell sx={{ width: 110 }}>{type === 'ADJUSTMENT' ? 'Qty (+/-)' : 'Quantity'}</TableCell>
                  {(type === 'ADJUSTMENT' || type === 'WRITE_OFF') && <TableCell sx={{ minWidth: 140 }}>Reason</TableCell>}
                  <TableCell>Remarks</TableCell>
                  <TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {lines.map((l, i) => (
                  <TableRow key={l.key} sx={{ verticalAlign: 'top' }}>
                    <TableCell>
                      <ProductSearch value={l.productId ? { id: l.productId, label: l.productLabel } : null}
                        autoFocus={i === lines.length - 1 && !l.productId && lines.length > 1}
                        error={!!err(i, 'productId')} helperText={err(i, 'productId')}
                        onChange={(p) => update(l.key, p ? {
                          productId: p.id, productLabel: p.strength ? `${p.name} ${p.strength}` : p.name, batchId: '',
                          available: null, mrp: l.mrp || String(p.mrp), sellingPrice: l.sellingPrice || String(p.price),
                        } : { productId: '', productLabel: '', batchId: '', available: null })} />
                    </TableCell>
                    {type === 'OPENING' ? (
                      <>
                        <Cell value={l.batchNo} label="Batch no." error={err(i, 'batchNo')} onChange={(v) => update(l.key, { batchNo: v.toUpperCase() })} />
                        <Cell value={l.mfgDate} label="Mfg date" type="date" error={err(i, 'mfgDate')} onChange={(v) => update(l.key, { mfgDate: v })} />
                        <Cell value={l.expiryDate} label="Expiry date" type="date" error={err(i, 'expiryDate')} onChange={(v) => update(l.key, { expiryDate: v })} />
                        <Cell value={l.mrp} label="MRP" decimal error={err(i, 'mrp')} onChange={(v) => update(l.key, { mrp: v })} />
                        <Cell value={l.costPrice} label="Cost per pack" decimal error={err(i, 'costPrice')} onChange={(v) => update(l.key, { costPrice: v })} />
                        <Cell value={l.sellingPrice} label="Selling price" decimal error={err(i, 'sellingPrice')} onChange={(v) => update(l.key, { sellingPrice: v })} />
                      </>
                    ) : (
                      <TableCell>
                        <BatchSelect productId={l.productId} value={l.batchId} excludeExpired={type === 'TRANSFER'}
                          error={!!err(i, 'batchId')} helperText={err(i, 'batchId')}
                          onChange={(b) => update(l.key, { batchId: b?.id ?? '', batchLabel: b?.batchNo ?? '', available: b?.quantityAvailable ?? null })} />
                      </TableCell>
                    )}
                    <Cell value={l.quantity} label="Quantity" decimal signed={type === 'ADJUSTMENT'} error={err(i, 'quantity')}
                      onChange={(v) => update(l.key, { quantity: v })} />
                    {(type === 'ADJUSTMENT' || type === 'WRITE_OFF') && (
                      <TableCell>
                        <TextField select size="small" fullWidth label="Reason" value={l.reasonCode}
                          error={!!err(i, 'reasonCode')} helperText={err(i, 'reasonCode')}
                          onChange={(e) => update(l.key, { reasonCode: e.target.value as DraftLine['reasonCode'] })}>
                          {REASONS.filter((r) => r.types.includes(type)).map((r) => <MenuItem key={r.value} value={r.value}>{r.label}</MenuItem>)}
                        </TextField>
                      </TableCell>
                    )}
                    <Cell value={l.remarks} label="Remarks" onChange={(v) => update(l.key, { remarks: v })} />
                    <TableCell>
                      <Tooltip title="Remove line">
                        <span>
                          <IconButton aria-label={`Remove line ${i + 1}`} disabled={lines.length === 1}
                            onClick={() => setLines((all) => all.filter((x) => x.key !== l.key))}>
                            <DeleteOutlineIcon />
                          </IconButton>
                        </span>
                      </Tooltip>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            <Box sx={{ p: 1.5 }}>
              <Button startIcon={<AddIcon />} onClick={() => setLines((all) => [...all, emptyLine()])}>Add line</Button>
              {errors.lines && <Typography color="error" variant="body2" component="span" sx={{ ml: 2 }}>{errors.lines}</Typography>}
            </Box>
          </TableContainer>
        )}
        {type === 'COUNT' && !doc && (
          <Alert severity="info">
            Saving creates a count sheet with every batch in stock and its current quantity. Enter the counted quantities on the next screen.
          </Alert>
        )}

        <Stack direction="row" spacing={1} justifyContent="flex-end">
          <Button onClick={() => navigate(doc ? `/inventory/documents/${doc.id}` : '/inventory/documents')} disabled={mutation.isPending}>
            Cancel
          </Button>
          <Button variant="contained" onClick={save} disabled={mutation.isPending}>
            {type === 'COUNT' && !doc ? 'Create count sheet' : 'Save draft'}
          </Button>
        </Stack>
      </Stack>
    </>
  );
}

function Cell({ value, label, onChange, error, type, decimal, signed }: {
  value: string; label: string; onChange: (v: string) => void; error?: string; type?: string; decimal?: boolean; signed?: boolean;
}) {
  return (
    <TableCell>
      <TextField size="small" fullWidth value={value} type={type} error={!!error} helperText={error}
        onChange={(e) => onChange(decimal ? e.target.value.replace(signed ? /[^0-9.-]/g : /[^0-9.]/g, '') : e.target.value)}
        slotProps={{ htmlInput: { 'aria-label': label, inputMode: decimal ? 'decimal' : undefined }, inputLabel: type === 'date' ? { shrink: true } : undefined }} />
    </TableCell>
  );
}
