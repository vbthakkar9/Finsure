import {
  Alert, Box, Button, Card, CardContent, Grid, IconButton, Paper, Stack, Table, TableBody, TableCell, TableContainer,
  TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import dayjs from 'dayjs';
import { useEffect, useState } from 'react';
import { useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { purchaseInvoiceApi, purchaseOrderApi } from '@/api/purchase';
import { ApiError, errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { ProductSearch, StoreRequiredHint } from '@/features/inventory/InventoryParts';
import { fieldKey } from '@/features/inventory/documentRules';
import { AmountSummary, SupplierSelect } from '@/features/purchase/PurchaseParts';
import {
  emptyInvoiceLine, invoiceTotals, lineAmounts, linesFromInvoice, toInvoiceInput, validateInvoice,
  type InvoiceDraftLine, type InvoiceHeader,
} from '@/features/purchase/purchaseRules';
import { formatMoney } from '@/utils/format';
import type { PurchaseInvoice, PurchaseOrder } from '@/types/purchase';

/** Enter (or edit a draft of) a supplier invoice; optionally received against a purchase order. */
export function PurchaseInvoiceFormPage() {
  const { invoiceId } = useParams();
  const [params] = useSearchParams();
  const orderId = params.get('orderId');
  const ctx = useBusinessContext();
  const existing = useQuery({
    queryKey: ['purchase-invoice', invoiceId],
    queryFn: () => purchaseInvoiceApi.get(invoiceId!),
    enabled: ctx.ready && !!invoiceId,
  });
  const order = useQuery({
    queryKey: ['purchase-order', orderId],
    queryFn: () => purchaseOrderApi.get(orderId!),
    enabled: ctx.ready && !!orderId && !invoiceId,
  });
  if (invoiceId) {
    if (existing.error) return <ErrorState error={existing.error} onRetry={existing.refetch} />;
    if (!existing.data) return <TableSkeleton />;
    return <InvoiceForm invoice={existing.data} />;
  }
  if (orderId) {
    if (order.error) return <ErrorState error={order.error} onRetry={order.refetch} />;
    if (!order.data) return <TableSkeleton />;
    return <InvoiceForm order={order.data} />;
  }
  return <InvoiceForm />;
}

function linesFromOrder(o: PurchaseOrder): InvoiceDraftLine[] {
  return o.lines.filter((l) => l.pendingQuantity > 0).map((l) => ({
    ...emptyInvoiceLine(), productId: l.productId, productLabel: `${l.productName}${l.strength ? ` ${l.strength}` : ''}`,
    gstRate: l.gstRate, poLineId: l.id, mrp: String(l.mrp), quantity: String(l.pendingQuantity),
    freeQuantity: l.freeQuantity ? String(l.freeQuantity) : '', rate: l.rate == null ? '' : String(l.rate),
  }));
}

function InvoiceForm({ invoice, order }: { invoice?: PurchaseInvoice; order?: PurchaseOrder }) {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { can, loading } = usePermissions();
  const today = dayjs().format('YYYY-MM-DD');
  const [header, setHeader] = useState<InvoiceHeader>(() => ({
    supplierId: invoice?.supplierId ?? order?.supplierId ?? '',
    supplierInvoiceNo: invoice?.supplierInvoiceNo ?? '',
    supplierInvoiceDate: invoice?.supplierInvoiceDate ?? today,
    supplierTotal: invoice?.supplierTotal == null ? '' : String(invoice.supplierTotal),
    remarks: invoice?.remarks ?? '',
    purchaseOrderId: invoice?.purchaseOrderId ?? order?.id ?? '',
  }));
  const [supplierName, setSupplierName] = useState(invoice?.supplierName ?? order?.supplierName ?? '');
  const [lines, setLines] = useState<InvoiceDraftLine[]>(() =>
    invoice ? linesFromInvoice(invoice) : order ? linesFromOrder(order) : [emptyInvoiceLine()]);
  const [errors, setErrors] = useState<Record<string, string>>({});
  useEffect(() => { setErrors({}); }, [invoice?.id]);

  const save = useMutation({
    mutationFn: () => {
      const input = toInvoiceInput(header, lines, invoice?.version);
      return invoice ? purchaseInvoiceApi.update(invoice.id, input) : purchaseInvoiceApi.create(input);
    },
    onSuccess: (saved) => {
      enqueueSnackbar(`Invoice ${saved.docNo} saved as draft · ${formatMoney(saved.netAmount)}`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['purchase-invoices'] });
      queryClient.setQueryData(['purchase-invoice', saved.id], saved);
      navigate(`/purchases/invoices/${saved.id}`, { replace: true });
    },
    onError: (e) => {
      if (e instanceof ApiError && e.fieldErrors.length) {
        setErrors(Object.fromEntries(e.fieldErrors.map((f) => [fieldKey(f.field), f.message])));
      }
    },
  });

  const title = invoice ? `Edit ${invoice.docNo}` : order ? `Receive ${order.poNo}` : 'Enter purchase invoice';
  if (ctx.level !== 'STORE') return <><PageHeader title={title} /><StoreRequiredHint action="enter purchase invoices" /></>;
  if (invoice && ctx.store && invoice.storeId !== ctx.store.id) {
    return <Alert severity="warning">This invoice belongs to {invoice.storeName}. Select that store to edit it.</Alert>;
  }
  if (!loading && !can('PURCHASE_INVOICE_MANAGE')) {
    return <Alert severity="warning">You don't have permission to enter purchase invoices in this store.</Alert>;
  }

  const set = (patch: Partial<InvoiceHeader>) => setHeader((h) => ({ ...h, ...patch }));
  const update = (key: string, patch: Partial<InvoiceDraftLine>) => setLines((all) => all.map((l) => (l.key === key ? { ...l, ...patch } : l)));
  const err = (i: number, f: string) => errors[`lines.${i}.${f}`];
  const totals = invoiceTotals(lines);
  const submit = () => {
    const found = validateInvoice(header, lines, today);
    setErrors(found);
    if (Object.keys(found).length === 0) save.mutate();
  };
  const fieldError = save.error instanceof ApiError && save.error.fieldErrors.some((f) => errors[fieldKey(f.field)]);

  return (
    <>
      <PageHeader title={title} subtitle={`${ctx.store?.name}${order ? ` · order from ${order.supplierName}` : ''}`} />
      <Stack spacing={2}>
        {save.error && !fieldError && <Alert severity="error">{errorMessage(save.error)}</Alert>}
        <Card variant="outlined">
          <CardContent>
            <Grid container spacing={2}>
              <Grid size={{ xs: 12, md: 4 }}>
                <SupplierSelect value={header.supplierId ? { id: header.supplierId, name: supplierName } : null}
                  disabled={!!header.purchaseOrderId}
                  onChange={(s) => { set({ supplierId: s?.id ?? '' }); setSupplierName(s?.name ?? ''); }}
                  error={!!errors.supplierId} helperText={errors.supplierId ?? (header.purchaseOrderId ? 'From the purchase order' : undefined)} />
              </Grid>
              <Grid size={{ xs: 6, md: 2 }}>
                <TextField fullWidth size="small" label="Bill number" required value={header.supplierInvoiceNo}
                  onChange={(e) => set({ supplierInvoiceNo: e.target.value })}
                  error={!!errors.supplierInvoiceNo} helperText={errors.supplierInvoiceNo} slotProps={{ htmlInput: { maxLength: 50 } }} />
              </Grid>
              <Grid size={{ xs: 6, md: 2 }}>
                <TextField fullWidth size="small" type="date" label="Bill date" required value={header.supplierInvoiceDate}
                  onChange={(e) => set({ supplierInvoiceDate: e.target.value })}
                  error={!!errors.supplierInvoiceDate} helperText={errors.supplierInvoiceDate} slotProps={{ inputLabel: { shrink: true } }} />
              </Grid>
              <Grid size={{ xs: 6, md: 2 }}>
                <TextField fullWidth size="small" label="Bill total" value={header.supplierTotal}
                  onChange={(e) => set({ supplierTotal: e.target.value.replace(/[^0-9.]/g, '') })}
                  error={!!errors.supplierTotal} helperText={errors.supplierTotal ?? 'Checked against the lines'}
                  slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
              </Grid>
              <Grid size={{ xs: 6, md: 2 }}>
                <TextField fullWidth size="small" label="Remarks" value={header.remarks} onChange={(e) => set({ remarks: e.target.value })} />
              </Grid>
            </Grid>
          </CardContent>
        </Card>

        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Invoice lines">
            <TableHead>
              <TableRow>
                <TableCell sx={{ minWidth: 220 }}>Product</TableCell>
                <TableCell sx={{ minWidth: 110 }}>Batch</TableCell>
                <TableCell sx={{ minWidth: 140 }}>Expiry</TableCell>
                <TableCell sx={{ minWidth: 90 }}>MRP</TableCell>
                <TableCell sx={{ minWidth: 80 }}>Qty</TableCell>
                <TableCell sx={{ minWidth: 70 }}>Free</TableCell>
                <TableCell sx={{ minWidth: 90 }}>Rate</TableCell>
                <TableCell sx={{ minWidth: 70 }}>Disc %</TableCell>
                <TableCell align="right">Taxable</TableCell>
                <TableCell align="right">GST</TableCell>
                <TableCell align="right">Cost/pack</TableCell>
                <TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {lines.map((l, i) => {
                const a = lineAmounts(l);
                return (
                  <TableRow key={l.key} sx={{ verticalAlign: 'top' }}>
                    <TableCell>
                      <ProductSearch value={l.productId ? { id: l.productId, label: l.productLabel } : null}
                        error={!!err(i, 'productId')} helperText={err(i, 'productId') ?? (l.poLineId ? 'From the order' : undefined)}
                        onChange={(p) => update(l.key, p ? {
                          productId: p.id, productLabel: p.strength ? `${p.name} ${p.strength}` : p.name, gstRate: p.gstRate,
                          mrp: l.mrp || String(p.mrp), poLineId: '',
                        } : { productId: '', productLabel: '', gstRate: 0, poLineId: '' })} />
                    </TableCell>
                    <Cell label="Batch" value={l.batchNo} error={err(i, 'batchNo')} onChange={(v) => update(l.key, { batchNo: v.toUpperCase() })} />
                    <Cell label="Expiry" type="date" value={l.expiryDate} error={err(i, 'expiryDate')} onChange={(v) => update(l.key, { expiryDate: v })} />
                    <Cell label="MRP" decimal value={l.mrp} error={err(i, 'mrp')} onChange={(v) => update(l.key, { mrp: v })} />
                    <Cell label="Qty" decimal value={l.quantity} error={err(i, 'quantity')} onChange={(v) => update(l.key, { quantity: v })} />
                    <Cell label="Free" decimal value={l.freeQuantity} error={err(i, 'freeQuantity')} onChange={(v) => update(l.key, { freeQuantity: v })} />
                    <Cell label="Rate" decimal value={l.rate} error={err(i, 'rate')} onChange={(v) => update(l.key, { rate: v })} />
                    <Cell label="Disc %" decimal value={l.discountPercent} error={err(i, 'discountPercent')} onChange={(v) => update(l.key, { discountPercent: v })} />
                    <TableCell align="right">{formatMoney(a.taxable)}</TableCell>
                    <TableCell align="right">{formatMoney(a.gst)}<Typography variant="caption" display="block" color="text.secondary">{l.gstRate}%</Typography></TableCell>
                    <TableCell align="right">{formatMoney(a.cost)}</TableCell>
                    <TableCell>
                      <Tooltip title="Remove line">
                        <span>
                          <IconButton aria-label={`Remove line ${i + 1}`} disabled={lines.length === 1}
                            onClick={() => setLines((all) => all.filter((x) => x.key !== l.key))}><DeleteOutlineIcon /></IconButton>
                        </span>
                      </Tooltip>
                    </TableCell>
                  </TableRow>
                );
              })}
            </TableBody>
          </Table>
          <Box sx={{ p: 1.5 }}>
            <Button startIcon={<AddIcon />} onClick={() => setLines((all) => [...all, emptyInvoiceLine()])}>Add line</Button>
            {errors.lines && <Typography color="error" variant="body2" component="span" sx={{ ml: 2 }}>{errors.lines}</Typography>}
          </Box>
        </TableContainer>

        <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" alignItems={{ md: 'flex-start' }} spacing={2}>
          <Typography variant="caption" color="text.secondary" sx={{ maxWidth: 520 }}>
            GST is split into CGST and SGST, or charged as IGST for a supplier in another state, when the invoice is saved.
            The selling price of each batch defaults to the product's store price (at most the MRP). Free quantity carries no
            value, so it lowers the cost per pack.
          </Typography>
          <AmountSummary rows={[['Gross', totals.gross], ['Discount', -totals.discount], ['Taxable', totals.taxable],
            ['GST', totals.gst], ['Round off', totals.roundOff]]} total={totals.net} />
        </Stack>

        <Stack direction="row" spacing={1} justifyContent="flex-end">
          <Button onClick={() => navigate(invoice ? `/purchases/invoices/${invoice.id}` : '/purchases')} disabled={save.isPending}>Cancel</Button>
          <Button variant="contained" onClick={submit} disabled={save.isPending}>Save draft</Button>
        </Stack>
      </Stack>
    </>
  );
}

function Cell({ value, label, onChange, error, type, decimal }: {
  value: string; label: string; onChange: (v: string) => void; error?: string; type?: string; decimal?: boolean;
}) {
  return (
    <TableCell>
      <TextField size="small" fullWidth value={value} type={type} error={!!error} helperText={error}
        onChange={(e) => onChange(decimal ? e.target.value.replace(/[^0-9.]/g, '') : e.target.value)}
        slotProps={{ htmlInput: { 'aria-label': label, inputMode: decimal ? 'decimal' : undefined } }} />
    </TableCell>
  );
}
