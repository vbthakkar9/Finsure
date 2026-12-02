import {
  Alert, Box, Button, Card, CardContent, Grid, IconButton, Paper, Stack, Table, TableBody, TableCell, TableContainer,
  TableHead, TableRow, TextField, Tooltip, Typography,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import dayjs from 'dayjs';
import { useState } from 'react';
import { Link as RouterLink, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { purchaseInvoiceApi, purchaseOrderApi, purchaseReturnApi, supplierPaymentApi } from '@/api/purchase';
import { ApiError, errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { ProductSearch, StoreRequiredHint } from '@/features/inventory/InventoryParts';
import { fieldKey, formatQty } from '@/features/inventory/documentRules';
import { AmountSummary, PurchaseStatusChip, PurchaseTabs, SupplierSelect } from '@/features/purchase/PurchaseParts';
import { LEDGER_ENTRY_LABEL } from '@/features/purchase/purchaseRules';
import { formatDate, formatDateTime, formatMoney } from '@/utils/format';
import type { PurchaseOrder, PurchaseReturn } from '@/types/purchase';
import { PaymentDialog } from './PurchaseListPages';

const QTY = /^\d+(\.\d{1,3})?$/;

// ---------------------------------------------------------------- purchase orders

interface OrderDraftLine { key: string; productId: string; productLabel: string; quantity: string; freeQuantity: string; rate: string }
let orderSeq = 0;
const emptyOrderLine = (): OrderDraftLine => {
  orderSeq += 1;
  return { key: `ol-${orderSeq}`, productId: '', productLabel: '', quantity: '', freeQuantity: '', rate: '' };
};

export function PurchaseOrderFormPage() {
  const { orderId } = useParams();
  const ctx = useBusinessContext();
  const existing = useQuery({ queryKey: ['purchase-order', orderId], queryFn: () => purchaseOrderApi.get(orderId!), enabled: ctx.ready && !!orderId });
  if (orderId) {
    if (existing.error) return <ErrorState error={existing.error} onRetry={existing.refetch} />;
    if (!existing.data) return <TableSkeleton />;
    return <OrderForm order={existing.data} />;
  }
  return <OrderForm />;
}

function OrderForm({ order }: { order?: PurchaseOrder }) {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [supplier, setSupplier] = useState<{ id: string; name: string } | null>(order ? { id: order.supplierId, name: order.supplierName } : null);
  const [expectedDate, setExpectedDate] = useState(order?.expectedDate ?? '');
  const [remarks, setRemarks] = useState(order?.remarks ?? '');
  const [lines, setLines] = useState<OrderDraftLine[]>(() => (order ? order.lines.map((l) => ({
    ...emptyOrderLine(), productId: l.productId, productLabel: `${l.productName}${l.strength ? ` ${l.strength}` : ''}`,
    quantity: String(l.quantity), freeQuantity: l.freeQuantity ? String(l.freeQuantity) : '', rate: l.rate == null ? '' : String(l.rate),
  })) : [emptyOrderLine()]));
  const [errors, setErrors] = useState<Record<string, string>>({});
  const save = useMutation({
    mutationFn: () => {
      const input = {
        supplierId: supplier!.id, expectedDate: expectedDate || undefined, remarks: remarks.trim() || undefined, version: order?.version,
        lines: lines.map((l) => ({ productId: l.productId, quantity: Number(l.quantity), freeQuantity: l.freeQuantity ? Number(l.freeQuantity) : undefined, rate: l.rate ? Number(l.rate) : undefined })),
      };
      return order ? purchaseOrderApi.update(order.id, input) : purchaseOrderApi.create(input);
    },
    onSuccess: (saved) => {
      enqueueSnackbar(`Order ${saved.poNo} saved as draft`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['purchase-orders'] });
      queryClient.setQueryData(['purchase-order', saved.id], saved);
      navigate(`/purchases/orders/${saved.id}`, { replace: true });
    },
    onError: (e) => { if (e instanceof ApiError) setErrors(Object.fromEntries(e.fieldErrors.map((f) => [fieldKey(f.field), f.message]))); },
  });
  if (ctx.level !== 'STORE') return <><PageHeader title="Purchase order" /><StoreRequiredHint action="create purchase orders" /></>;
  const update = (key: string, patch: Partial<OrderDraftLine>) => setLines((all) => all.map((l) => (l.key === key ? { ...l, ...patch } : l)));
  const submit = () => {
    const e: Record<string, string> = {};
    if (!supplier) e.supplierId = 'Choose the supplier';
    if (expectedDate && expectedDate < dayjs().format('YYYY-MM-DD')) e.expectedDate = "Can't be in the past";
    lines.forEach((l, i) => {
      if (!l.productId) e[`lines.${i}.productId`] = 'Choose a product';
      if (!QTY.test(l.quantity) || Number(l.quantity) <= 0) e[`lines.${i}.quantity`] = 'Enter a quantity';
      if (l.freeQuantity && !QTY.test(l.freeQuantity)) e[`lines.${i}.freeQuantity`] = 'Enter a quantity';
      if (l.rate && !/^\d+(\.\d{1,2})?$/.test(l.rate)) e[`lines.${i}.rate`] = 'Enter the rate';
    });
    setErrors(e);
    if (Object.keys(e).length === 0) save.mutate();
  };
  const estimate = lines.reduce((a, l) => a + (Number(l.quantity) || 0) * (Number(l.rate) || 0), 0);
  return (
    <>
      <PageHeader title={order ? `Edit ${order.poNo}` : 'New purchase order'} subtitle={ctx.store?.name} />
      <Stack spacing={2}>
        {save.error && Object.keys(errors).length === 0 && <Alert severity="error">{errorMessage(save.error)}</Alert>}
        <Card variant="outlined"><CardContent>
          <Grid container spacing={2}>
            <Grid size={{ xs: 12, md: 5 }}>
              <SupplierSelect value={supplier} onChange={(s) => setSupplier(s ? { id: s.id, name: s.name } : null)} error={!!errors.supplierId} helperText={errors.supplierId} />
            </Grid>
            <Grid size={{ xs: 6, md: 3 }}>
              <TextField fullWidth size="small" type="date" label="Expected by" value={expectedDate} onChange={(e) => setExpectedDate(e.target.value)}
                error={!!errors.expectedDate} helperText={errors.expectedDate} slotProps={{ inputLabel: { shrink: true } }} />
            </Grid>
            <Grid size={{ xs: 6, md: 4 }}><TextField fullWidth size="small" label="Remarks" value={remarks} onChange={(e) => setRemarks(e.target.value)} /></Grid>
          </Grid>
        </CardContent></Card>
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Order lines">
            <TableHead><TableRow>
              <TableCell sx={{ minWidth: 260 }}>Product</TableCell><TableCell>Quantity</TableCell><TableCell>Free</TableCell>
              <TableCell>Expected rate</TableCell><TableCell align="right">Amount</TableCell><TableCell />
            </TableRow></TableHead>
            <TableBody>
              {lines.map((l, i) => (
                <TableRow key={l.key} sx={{ verticalAlign: 'top' }}>
                  <TableCell>
                    <ProductSearch value={l.productId ? { id: l.productId, label: l.productLabel } : null}
                      error={!!errors[`lines.${i}.productId`]} helperText={errors[`lines.${i}.productId`]}
                      onChange={(p) => update(l.key, p ? { productId: p.id, productLabel: p.strength ? `${p.name} ${p.strength}` : p.name } : { productId: '', productLabel: '' })} />
                  </TableCell>
                  {(['quantity', 'freeQuantity', 'rate'] as const).map((f) => (
                    <TableCell key={f}>
                      <TextField size="small" value={l[f]} error={!!errors[`lines.${i}.${f}`]} helperText={errors[`lines.${i}.${f}`] ?? (f === 'rate' && !l.rate ? 'PTR if empty' : undefined)}
                        onChange={(e) => update(l.key, { [f]: e.target.value.replace(/[^0-9.]/g, '') })}
                        slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': { quantity: 'Quantity', freeQuantity: 'Free', rate: 'Rate' }[f] } }} />
                    </TableCell>
                  ))}
                  <TableCell align="right">{l.rate ? formatMoney((Number(l.quantity) || 0) * Number(l.rate)) : '-'}</TableCell>
                  <TableCell>
                    <Tooltip title="Remove line"><span>
                      <IconButton aria-label={`Remove line ${i + 1}`} disabled={lines.length === 1} onClick={() => setLines((all) => all.filter((x) => x.key !== l.key))}><DeleteOutlineIcon /></IconButton>
                    </span></Tooltip>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Box sx={{ p: 1.5, display: 'flex', justifyContent: 'space-between' }}>
            <Button startIcon={<AddIcon />} onClick={() => setLines((all) => [...all, emptyOrderLine()])}>Add line</Button>
            <Typography variant="body2">Estimate (before tax): <strong>{formatMoney(estimate)}</strong></Typography>
          </Box>
        </TableContainer>
        <Stack direction="row" spacing={1} justifyContent="flex-end">
          <Button onClick={() => navigate(order ? `/purchases/orders/${order.id}` : '/purchases/orders')} disabled={save.isPending}>Cancel</Button>
          <Button variant="contained" onClick={submit} disabled={save.isPending}>Save draft</Button>
        </Stack>
      </Stack>
    </>
  );
}

export function PurchaseOrderDetailPage() {
  const { orderId = '' } = useParams();
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { can } = usePermissions();
  const [confirm, setConfirm] = useState<'place' | 'close' | 'cancel' | null>(null);
  const { data: o, error, refetch } = useQuery({ queryKey: ['purchase-order', orderId], queryFn: () => purchaseOrderApi.get(orderId), enabled: ctx.ready });
  const action = useMutation({
    mutationFn: (a: 'place' | 'close' | 'cancel') => purchaseOrderApi.action(orderId, a, o!.version),
    onSuccess: (saved) => {
      setConfirm(null);
      queryClient.setQueryData(['purchase-order', saved.id], saved);
      queryClient.invalidateQueries({ queryKey: ['purchase-orders'] });
      enqueueSnackbar(`${saved.poNo}: ${saved.status.toLowerCase().replace('_', ' ')}`, { variant: 'success' });
    },
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!o) return <TableSkeleton />;
  const a = o.actions;
  const receivable = ['ORDERED', 'PARTIALLY_RECEIVED'].includes(o.status) && can('PURCHASE_INVOICE_MANAGE') && ctx.store?.id === o.storeId;
  return (
    <>
      <PageHeader title={`Purchase order ${o.poNo}`} subtitle={`${o.supplierName} · ${formatDate(o.poDate)} · ${o.storeName}`}
        actions={
          <Stack direction="row" spacing={1} alignItems="center">
            <PurchaseStatusChip status={o.status} />
            {a.edit && <Button variant="outlined" onClick={() => navigate(`/purchases/orders/${o.id}/edit`)}>Edit</Button>}
            {a.cancel && <Button color="inherit" onClick={() => setConfirm('cancel')}>Cancel order</Button>}
            {a.close && <Button color="inherit" onClick={() => setConfirm('close')}>Close order</Button>}
            {a.submit && <Button variant="contained" onClick={() => setConfirm('place')}>Place order</Button>}
            {receivable && <Button variant="contained" onClick={() => navigate(`/purchases/invoices/new?orderId=${o.id}`)}>Receive (enter invoice)</Button>}
          </Stack>
        } />
      <PurchaseTabs />
      <Stack spacing={2}>
        {action.error && <Alert severity="error">{errorMessage(action.error)}</Alert>}
        <Typography variant="body2" color="text.secondary">
          Created by {o.createdByName ?? '-'} {formatDateTime(o.createdAt)}{o.orderedAt ? ` · placed ${formatDateTime(o.orderedAt)}` : ''}
          {o.expectedDate ? ` · expected ${formatDate(o.expectedDate)}` : ''}{o.remarks ? ` · ${o.remarks}` : ''}
        </Typography>
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Order lines">
            <TableHead><TableRow>
              <TableCell>Product</TableCell><TableCell align="right">Ordered</TableCell><TableCell align="right">Free</TableCell>
              <TableCell align="right">Rate</TableCell><TableCell align="right">Received</TableCell><TableCell align="right">Pending</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {o.lines.map((l) => (
                <TableRow key={l.id}>
                  <TableCell>{l.productName}{l.strength ? ` ${l.strength}` : ''}</TableCell>
                  <TableCell align="right">{formatQty(l.quantity)} {l.packUnitCode}</TableCell>
                  <TableCell align="right">{l.freeQuantity ? formatQty(l.freeQuantity) : '-'}</TableCell>
                  <TableCell align="right">{formatMoney(l.rate)}</TableCell>
                  <TableCell align="right">{formatQty(l.receivedQuantity)}</TableCell>
                  <TableCell align="right">{formatQty(l.pendingQuantity)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
        <Typography variant="body2" align="right">Estimate (before tax): <strong>{formatMoney(o.estimatedTotal)}</strong></Typography>
      </Stack>
      {confirm && (
        <ConfirmDialog open busy={action.isPending} destructive={confirm !== 'place'}
          title={{ place: 'Place order', close: 'Close order', cancel: 'Cancel order' }[confirm]}
          confirmLabel={{ place: 'Place order', close: 'Close order', cancel: 'Cancel order' }[confirm]}
          message={{ place: `${o.poNo} will be marked as ordered from ${o.supplierName}.`, close: `${o.poNo} will be closed; pending quantities are no longer expected.`, cancel: `${o.poNo} will be cancelled.` }[confirm]}
          onConfirm={() => action.mutate(confirm)} onClose={() => setConfirm(null)} />
      )}
    </>
  );
}

// ---------------------------------------------------------------- purchase returns

export function PurchaseReturnFormPage() {
  const [params] = useSearchParams();
  const invoiceId = params.get('invoiceId') ?? '';
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [qty, setQty] = useState<Record<string, string>>({});
  const [reason, setReason] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const { data: inv, error, refetch } = useQuery({ queryKey: ['purchase-invoice', invoiceId], queryFn: () => purchaseInvoiceApi.get(invoiceId), enabled: ctx.ready && !!invoiceId });
  const chosen = (inv?.lines ?? []).filter((l) => (qty[l.id] ?? '').trim() !== '');
  const save = useMutation({
    mutationFn: () => purchaseReturnApi.create({ invoiceId, reason: reason.trim() || undefined,
      lines: chosen.map((l) => ({ invoiceLineId: l.id, quantity: Number(qty[l.id]) })) }),
    onSuccess: (r) => {
      enqueueSnackbar(`Return ${r.docNo} saved as draft · ${formatMoney(r.netAmount)}`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['purchase-returns'] });
      navigate(`/purchases/returns/${r.id}`, { replace: true });
    },
    onError: (e) => {
      if (e instanceof ApiError) {
        setErrors(Object.fromEntries(e.fieldErrors.map((f) => {
          const m = /^lines\.(\d+)\./.exec(fieldKey(f.field));
          return [m ? chosen[Number(m[1])]?.id ?? f.field : f.field, f.message];
        })));
      }
    },
  });
  if (!invoiceId) return <Alert severity="info">Start a return from a posted purchase invoice.</Alert>;
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!inv) return <TableSkeleton />;
  if (ctx.store?.id !== inv.storeId) return <StoreRequiredHint action={`return goods of ${inv.storeName}`} />;
  const submit = () => {
    const e: Record<string, string> = {};
    if (chosen.length === 0) e.lines = 'Enter the quantity to return on at least one line';
    chosen.forEach((l) => {
      const v = qty[l.id].trim();
      if (!QTY.test(v) || Number(v) <= 0) e[l.id] = 'Enter a quantity';
      else if (Number(v) > l.returnableQuantity) e[l.id] = `At most ${formatQty(l.returnableQuantity)}`;
      else if (!l.allowLooseSale && !Number.isInteger(Number(v))) e[l.id] = 'Whole packs';
    });
    setErrors(e);
    if (Object.keys(e).length === 0) save.mutate();
  };
  return (
    <>
      <PageHeader title={`Return goods of ${inv.docNo}`} subtitle={`${inv.supplierName} · bill ${inv.supplierInvoiceNo}`} />
      <Stack spacing={2}>
        {save.error && Object.keys(errors).length === 0 && <Alert severity="error">{errorMessage(save.error)}</Alert>}
        <TextField size="small" label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} sx={{ maxWidth: 480 }} />
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Returnable lines">
            <TableHead><TableRow>
              <TableCell>Product</TableCell><TableCell>Batch</TableCell><TableCell align="right">Bought (incl. free)</TableCell>
              <TableCell align="right">Already returned</TableCell><TableCell align="right">In stock</TableCell>
              <TableCell align="right">Cost/pack</TableCell><TableCell sx={{ width: 150 }}>Return</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {inv.lines.map((l) => (
                <TableRow key={l.id}>
                  <TableCell>{l.productName}{l.strength ? ` ${l.strength}` : ''}</TableCell>
                  <TableCell>{l.batchNo}</TableCell>
                  <TableCell align="right">{formatQty(l.quantity + l.freeQuantity)}</TableCell>
                  <TableCell align="right">{l.returnedQuantity ? formatQty(l.returnedQuantity) : '-'}</TableCell>
                  <TableCell align="right">{formatQty(l.batchAvailable)}</TableCell>
                  <TableCell align="right">{formatMoney(l.costPrice)}</TableCell>
                  <TableCell>
                    <TextField size="small" value={qty[l.id] ?? ''} disabled={l.returnableQuantity <= 0} error={!!errors[l.id]} helperText={errors[l.id]}
                      onChange={(e) => setQty((q) => ({ ...q, [l.id]: e.target.value.replace(/[^0-9.]/g, '') }))}
                      slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Return ${l.productName} ${l.batchNo}` } }} />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
        {errors.lines && <Typography color="error" variant="body2">{errors.lines}</Typography>}
        <Typography variant="caption" color="text.secondary">Returned goods are valued at the line's cost per pack plus the GST charged on the invoice.</Typography>
        <Stack direction="row" spacing={1} justifyContent="flex-end">
          <Button onClick={() => navigate(`/purchases/invoices/${inv.id}`)} disabled={save.isPending}>Cancel</Button>
          <Button variant="contained" onClick={submit} disabled={save.isPending}>Save draft return</Button>
        </Stack>
      </Stack>
    </>
  );
}

export function PurchaseReturnDetailPage() {
  const { returnId = '' } = useParams();
  const ctx = useBusinessContext();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [confirm, setConfirm] = useState<'post' | 'cancel' | null>(null);
  const { data: r, error, refetch } = useQuery({ queryKey: ['purchase-return', returnId], queryFn: () => purchaseReturnApi.get(returnId), enabled: ctx.ready });
  const action = useMutation({
    mutationFn: (a: 'post' | 'cancel') => purchaseReturnApi.action(returnId, a, r!.version),
    onSuccess: (saved: PurchaseReturn) => {
      setConfirm(null);
      queryClient.setQueryData(['purchase-return', saved.id], saved);
      ['purchase-returns', 'purchase-invoice', 'purchase-invoices', 'stock', 'batches', 'ledger', 'supplier-ledger'].forEach((k) => queryClient.invalidateQueries({ queryKey: [k] }));
      enqueueSnackbar(`${saved.docNo}: ${saved.status.toLowerCase()}`, { variant: 'success' });
    },
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!r) return <TableSkeleton />;
  return (
    <>
      <PageHeader title={`Purchase return ${r.docNo}`}
        subtitle={<>{r.supplierName} · against <RouterLink to={`/purchases/invoices/${r.invoiceId}`}>{r.invoiceDocNo}</RouterLink> (bill {r.supplierInvoiceNo}) · {r.storeName}</>}
        actions={
          <Stack direction="row" spacing={1} alignItems="center">
            <PurchaseStatusChip status={r.status} />
            {r.actions.cancel && <Button color="inherit" onClick={() => setConfirm('cancel')}>Cancel return</Button>}
            {r.actions.submit && <Button variant="contained" onClick={() => setConfirm('post')}>Post return</Button>}
          </Stack>
        } />
      <PurchaseTabs />
      <Stack spacing={2}>
        {action.error && <Alert severity="error">{errorMessage(action.error)}</Alert>}
        <Typography variant="body2" color="text.secondary">
          Created by {r.createdByName ?? '-'} {formatDateTime(r.createdAt)}{r.postedAt ? ` · posted by ${r.postedByName} ${formatDateTime(r.postedAt)}` : ''}{r.reason ? ` · ${r.reason}` : ''}
        </Typography>
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Return lines">
            <TableHead><TableRow>
              <TableCell>Product</TableCell><TableCell>Batch</TableCell><TableCell align="right">Quantity</TableCell>
              <TableCell align="right">Rate</TableCell><TableCell align="right">Taxable</TableCell><TableCell align="right">GST</TableCell><TableCell align="right">Total</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {r.lines.map((l) => (
                <TableRow key={l.id}>
                  <TableCell>{l.productName}{l.strength ? ` ${l.strength}` : ''}</TableCell>
                  <TableCell>{l.batchNo}</TableCell>
                  <TableCell align="right">{formatQty(l.quantity)}</TableCell>
                  <TableCell align="right">{formatMoney(l.rate)}</TableCell>
                  <TableCell align="right">{formatMoney(l.taxableAmount)}</TableCell>
                  <TableCell align="right">{formatMoney(l.cgstAmount + l.sgstAmount + l.igstAmount + l.cessAmount)}</TableCell>
                  <TableCell align="right">{formatMoney(l.lineTotal)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
        <Stack direction="row" justifyContent="flex-end">
          <AmountSummary totalLabel="Debit note" rows={[['Taxable', r.taxableAmount], ['CGST', r.cgstAmount], ['SGST', r.sgstAmount],
            ['IGST', r.igstAmount], ['Cess', r.cessAmount], ['Round off', r.roundOff]]} total={r.netAmount} />
        </Stack>
      </Stack>
      {confirm && (
        <ConfirmDialog open busy={action.isPending} destructive={confirm === 'cancel'}
          title={confirm === 'post' ? 'Post return' : 'Cancel return'} confirmLabel={confirm === 'post' ? 'Post return' : 'Cancel return'}
          message={confirm === 'post' ? `The goods leave stock and ${formatMoney(r.netAmount)} is deducted from what you owe ${r.supplierName}.` : `${r.docNo} will be cancelled.`}
          onConfirm={() => action.mutate(confirm)} onClose={() => setConfirm(null)} />
      )}
    </>
  );
}

// ---------------------------------------------------------------- supplier ledger

export function SupplierLedgerPage() {
  const { supplierId = '' } = useParams();
  const ctx = useBusinessContext();
  const { can } = usePermissions();
  const [from, setFrom] = useState(dayjs().subtract(1, 'year').format('YYYY-MM-DD'));
  const [to, setTo] = useState(dayjs().format('YYYY-MM-DD'));
  const [paying, setPaying] = useState(false);
  const { data: l, error, refetch } = useQuery({
    queryKey: ['supplier-ledger', supplierId, ctx.contextKey, from, to],
    queryFn: () => supplierPaymentApi.ledger(supplierId, { from, to }),
    enabled: ctx.ready,
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!l) return <TableSkeleton />;
  const refLink = (e: typeof l.entries[number]) => {
    const path = { PURCHASE_INVOICE: 'invoices', PURCHASE_RETURN: 'returns' }[e.referenceType];
    return path ? <RouterLink to={`/purchases/${path}/${e.referenceId}`}>{e.referenceNo}</RouterLink> : e.referenceNo;
  };
  return (
    <>
      <PageHeader title={`${l.supplierName} · ledger`} subtitle={`${l.supplierCode}${l.organizationWide ? '' : ' · your stores only (no opening balance)'}`}
        actions={ctx.level === 'STORE' && can('SUPPLIER_PAYMENT_MANAGE') && <Button variant="contained" onClick={() => setPaying(true)}>Record payment</Button>} />
      <Stack spacing={2}>
        <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr 1fr', md: 'repeat(4, 1fr)' } }}>
          {([['Opening balance', l.openingBalance], ['Purchases (credit)', l.totalCredit], ['Payments and returns (debit)', l.totalDebit], ['Balance payable', l.closingBalance]] as [string, number][]).map(([label, v]) => (
            <Card key={label} variant="outlined"><CardContent>
              <Typography variant="body2" color="text.secondary">{label}</Typography>
              <Typography variant="h6">{formatMoney(v)}</Typography>
            </CardContent></Card>
          ))}
        </Box>
        <Stack direction="row" spacing={2}>
          <TextField size="small" type="date" label="From" value={from} onChange={(e) => setFrom(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
          <TextField size="small" type="date" label="To" value={to} onChange={(e) => setTo(e.target.value)} slotProps={{ inputLabel: { shrink: true } }} />
        </Stack>
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Ledger">
            <TableHead><TableRow>
              <TableCell>Date</TableCell><TableCell>Entry</TableCell><TableCell>Reference</TableCell><TableCell>Store</TableCell>
              <TableCell>Narration</TableCell><TableCell align="right">Debit</TableCell><TableCell align="right">Credit</TableCell><TableCell align="right">Balance</TableCell>
            </TableRow></TableHead>
            <TableBody>
              <TableRow><TableCell colSpan={7}><em>Opening balance</em></TableCell><TableCell align="right">{formatMoney(l.openingBalance)}</TableCell></TableRow>
              {l.entries.map((e) => (
                <TableRow key={e.id}>
                  <TableCell>{formatDate(e.entryDate)}</TableCell>
                  <TableCell>{LEDGER_ENTRY_LABEL[e.entryType] ?? e.entryType}</TableCell>
                  <TableCell>{refLink(e)}</TableCell>
                  <TableCell>{e.storeName}</TableCell>
                  <TableCell>{e.narration ?? '-'}</TableCell>
                  <TableCell align="right">{e.debit ? formatMoney(e.debit) : ''}</TableCell>
                  <TableCell align="right">{e.credit ? formatMoney(e.credit) : ''}</TableCell>
                  <TableCell align="right">{formatMoney(e.balance)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
        <Typography variant="subtitle1" fontWeight={600}>Outstanding invoices{l.overdueAmount > 0 ? ` · ${formatMoney(l.overdueAmount)} overdue` : ''}</Typography>
        {l.outstandingInvoices.length === 0 ? <Typography variant="body2" color="text.secondary">Nothing outstanding.</Typography> : (
          <TableContainer component={Paper} variant="outlined">
            <Table size="small" aria-label="Outstanding invoices">
              <TableHead><TableRow>
                <TableCell>Invoice</TableCell><TableCell>Bill</TableCell><TableCell>Store</TableCell><TableCell>Due</TableCell>
                <TableCell align="right">Amount</TableCell><TableCell align="right">Paid</TableCell><TableCell align="right">Returned</TableCell><TableCell align="right">Outstanding</TableCell>
              </TableRow></TableHead>
              <TableBody>
                {l.outstandingInvoices.map((i) => (
                  <TableRow key={i.id}>
                    <TableCell><RouterLink to={`/purchases/invoices/${i.id}`}>{i.docNo}</RouterLink></TableCell>
                    <TableCell>{i.supplierInvoiceNo} · {formatDate(i.supplierInvoiceDate)}</TableCell>
                    <TableCell>{i.storeName}</TableCell>
                    <TableCell><Typography variant="body2" color={i.overdue ? 'error.main' : undefined}>{formatDate(i.dueDate)}{i.overdue ? ' · overdue' : ''}</Typography></TableCell>
                    <TableCell align="right">{formatMoney(i.netAmount)}</TableCell>
                    <TableCell align="right">{formatMoney(i.paidAmount)}</TableCell>
                    <TableCell align="right">{i.returnedAmount ? formatMoney(i.returnedAmount) : '-'}</TableCell>
                    <TableCell align="right"><strong>{formatMoney(i.outstanding)}</strong></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Stack>
      {paying && <PaymentDialog supplier={{ id: l.supplierId, name: l.supplierName }} onClose={() => setPaying(false)} />}
    </>
  );
}
