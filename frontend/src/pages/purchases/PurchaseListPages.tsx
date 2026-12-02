import {
  Alert, Button, Checkbox, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, Grid, MenuItem, Paper,
  Stack, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import dayjs from 'dayjs';
import { useState } from 'react';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { purchaseInvoiceApi, purchaseOrderApi, purchaseReturnApi, supplierPaymentApi } from '@/api/purchase';
import { ApiError, errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ServerDataTable } from '@/components/tables/ServerDataTable';
import { StoreRequiredHint } from '@/features/inventory/InventoryParts';
import { fieldKey } from '@/features/inventory/documentRules';
import { PurchaseStatusChip, PurchaseTabs, SupplierSelect } from '@/features/purchase/PurchaseParts';
import { PAYMENT_MODES, PURCHASE_STATUS_LABEL, autoAllocate } from '@/features/purchase/purchaseRules';
import { formatDate, formatMoney } from '@/utils/format';
import type { InvoiceListItem, OrderListItem, PaymentMode, ReturnListItem, SupplierPayment } from '@/types/purchase';

function useListState() {
  const [q, setQ] = useState('');
  const [status, setStatus] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  return { q, setQ, status, setStatus, page, setPage, size, setSize };
}

function StatusFilter({ value, onChange, statuses }: { value: string; onChange: (v: string) => void; statuses: string[] }) {
  return (
    <TextField select size="small" label="Status" value={value} sx={{ minWidth: 170 }} onChange={(e) => onChange(e.target.value)}>
      <MenuItem value="">All statuses</MenuItem>
      {statuses.map((s) => <MenuItem key={s} value={s}>{PURCHASE_STATUS_LABEL[s] ?? s}</MenuItem>)}
    </TextField>
  );
}

/** Purchase invoices (the default purchases screen). */
export function PurchaseInvoicesPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const s = useListState();
  const [outstanding, setOutstanding] = useState(false);
  const query = { q: s.q || undefined, status: s.status || undefined, outstanding, page: s.page, size: s.size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['purchase-invoices', ctx.contextKey, query],
    queryFn: () => purchaseInvoiceApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const atStore = ctx.level === 'STORE';
  return (
    <>
      <PageHeader title="Purchases" subtitle="Supplier invoices bring stock in and record what you owe"
        actions={atStore && can('PURCHASE_INVOICE_MANAGE') && (
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => navigate('/purchases/invoices/new')}>Enter invoice</Button>
        )} />
      <PurchaseTabs />
      {!atStore && can('PURCHASE_INVOICE_MANAGE') && <StoreRequiredHint action="enter purchase invoices" />}
      <ServerDataTable<InvoiceListItem>
        data={data} loading={isFetching} error={error}
        page={s.page} pageSize={s.size} onPageChange={s.setPage} onPageSizeChange={(v) => { s.setSize(v); s.setPage(0); }}
        search={s.q} onSearchChange={(t) => { s.setQ(t); s.setPage(0); }} searchPlaceholder="Search number, bill number or supplier"
        rowKey={(r) => r.id} onRowClick={(r) => navigate(`/purchases/invoices/${r.id}`)}
        emptyMessage="No purchase invoices"
        toolbar={
          <Stack direction="row" spacing={2} alignItems="center">
            <StatusFilter value={s.status} onChange={(v) => { s.setStatus(v); s.setPage(0); }}
              statuses={['DRAFT', 'PENDING_APPROVAL', 'POSTED', 'REJECTED', 'CANCELLED']} />
            <FormControlLabel control={<Checkbox checked={outstanding} onChange={(e) => { setOutstanding(e.target.checked); s.setPage(0); }} />}
              label="Unpaid only" />
          </Stack>
        }
        columns={[
          { key: 'no', header: 'Number', render: (r) => <Typography variant="body2" fontWeight={600}>{r.docNo}</Typography> },
          { key: 'bill', header: 'Supplier bill', render: (r) => `${r.supplierInvoiceNo} · ${formatDate(r.supplierInvoiceDate)}` },
          { key: 'supplier', header: 'Supplier', render: (r) => r.supplierName },
          ...(atStore ? [] : [{ key: 'store', header: 'Store', render: (r: InvoiceListItem) => r.storeName }]),
          { key: 'net', header: 'Amount', align: 'right', render: (r) => formatMoney(r.netAmount) },
          { key: 'due', header: 'Outstanding', align: 'right', render: (r) => (r.status === 'POSTED' ? formatMoney(r.outstanding) : '-') },
          { key: 'dueDate', header: 'Due', render: (r) => formatDate(r.dueDate) },
          { key: 'status', header: 'Status', render: (r) => <PurchaseStatusChip status={r.status} /> },
        ]}
      />
    </>
  );
}

export function PurchaseOrdersPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const s = useListState();
  const query = { q: s.q || undefined, status: s.status || undefined, page: s.page, size: s.size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['purchase-orders', ctx.contextKey, query],
    queryFn: () => purchaseOrderApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const atStore = ctx.level === 'STORE';
  return (
    <>
      <PageHeader title="Purchases" subtitle="Purchase orders are optional; invoices can refer to them"
        actions={atStore && can('PURCHASE_ORDER_MANAGE') && (
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => navigate('/purchases/orders/new')}>New order</Button>
        )} />
      <PurchaseTabs />
      <ServerDataTable<OrderListItem>
        data={data} loading={isFetching} error={error}
        page={s.page} pageSize={s.size} onPageChange={s.setPage} onPageSizeChange={(v) => { s.setSize(v); s.setPage(0); }}
        search={s.q} onSearchChange={(t) => { s.setQ(t); s.setPage(0); }} searchPlaceholder="Search number or supplier"
        rowKey={(r) => r.id} onRowClick={(r) => navigate(`/purchases/orders/${r.id}`)}
        emptyMessage="No purchase orders"
        toolbar={<StatusFilter value={s.status} onChange={(v) => { s.setStatus(v); s.setPage(0); }}
          statuses={['DRAFT', 'ORDERED', 'PARTIALLY_RECEIVED', 'RECEIVED', 'CLOSED', 'CANCELLED']} />}
        columns={[
          { key: 'no', header: 'Number', render: (r) => <Typography variant="body2" fontWeight={600}>{r.poNo}</Typography> },
          { key: 'date', header: 'Date', render: (r) => formatDate(r.poDate) },
          { key: 'supplier', header: 'Supplier', render: (r) => r.supplierName },
          ...(atStore ? [] : [{ key: 'store', header: 'Store', render: (r: OrderListItem) => r.storeName }]),
          { key: 'expected', header: 'Expected', render: (r) => formatDate(r.expectedDate) },
          { key: 'lines', header: 'Lines', align: 'right', render: (r) => r.lineCount },
          { key: 'total', header: 'Estimate', align: 'right', render: (r) => formatMoney(r.estimatedTotal) },
          { key: 'status', header: 'Status', render: (r) => <PurchaseStatusChip status={r.status} /> },
        ]}
      />
    </>
  );
}

export function PurchaseReturnsPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const s = useListState();
  const query = { q: s.q || undefined, status: s.status || undefined, page: s.page, size: s.size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['purchase-returns', ctx.contextKey, query],
    queryFn: () => purchaseReturnApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const atStore = ctx.level === 'STORE';
  return (
    <>
      <PageHeader title="Purchases" subtitle="Goods returned to suppliers (debit notes). Start a return from a posted invoice." />
      <PurchaseTabs />
      <ServerDataTable<ReturnListItem>
        data={data} loading={isFetching} error={error}
        page={s.page} pageSize={s.size} onPageChange={s.setPage} onPageSizeChange={(v) => { s.setSize(v); s.setPage(0); }}
        search={s.q} onSearchChange={(t) => { s.setQ(t); s.setPage(0); }} searchPlaceholder="Search number, supplier or bill"
        rowKey={(r) => r.id} onRowClick={(r) => navigate(`/purchases/returns/${r.id}`)}
        emptyMessage="No purchase returns"
        toolbar={<StatusFilter value={s.status} onChange={(v) => { s.setStatus(v); s.setPage(0); }} statuses={['DRAFT', 'POSTED', 'CANCELLED']} />}
        columns={[
          { key: 'no', header: 'Number', render: (r) => <Typography variant="body2" fontWeight={600}>{r.docNo}</Typography> },
          { key: 'date', header: 'Date', render: (r) => formatDate(r.returnDate) },
          { key: 'supplier', header: 'Supplier', render: (r) => r.supplierName },
          ...(atStore ? [] : [{ key: 'store', header: 'Store', render: (r: ReturnListItem) => r.storeName }]),
          { key: 'invoice', header: 'Against', render: (r) => `${r.invoiceDocNo} (bill ${r.supplierInvoiceNo})` },
          { key: 'net', header: 'Amount', align: 'right', render: (r) => formatMoney(r.netAmount) },
          { key: 'status', header: 'Status', render: (r) => <PurchaseStatusChip status={r.status} /> },
        ]}
      />
    </>
  );
}

export function SupplierPaymentsPage() {
  const ctx = useBusinessContext();
  const { can } = usePermissions();
  const s = useListState();
  const [recording, setRecording] = useState(false);
  const [viewing, setViewing] = useState<SupplierPayment | null>(null);
  const query = { q: s.q || undefined, status: s.status || undefined, page: s.page, size: s.size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['supplier-payments', ctx.contextKey, query],
    queryFn: () => supplierPaymentApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const atStore = ctx.level === 'STORE';
  return (
    <>
      <PageHeader title="Purchases" subtitle="Payments to suppliers"
        actions={atStore && can('SUPPLIER_PAYMENT_MANAGE') && (
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => setRecording(true)}>Record payment</Button>
        )} />
      <PurchaseTabs />
      {!atStore && can('SUPPLIER_PAYMENT_MANAGE') && <StoreRequiredHint action="record payments" />}
      <ServerDataTable<SupplierPayment>
        data={data} loading={isFetching} error={error}
        page={s.page} pageSize={s.size} onPageChange={s.setPage} onPageSizeChange={(v) => { s.setSize(v); s.setPage(0); }}
        search={s.q} onSearchChange={(t) => { s.setQ(t); s.setPage(0); }} searchPlaceholder="Search number, supplier or reference"
        rowKey={(r) => r.id} onRowClick={setViewing}
        emptyMessage="No payments"
        toolbar={<StatusFilter value={s.status} onChange={(v) => { s.setStatus(v); s.setPage(0); }} statuses={['POSTED', 'CANCELLED']} />}
        columns={[
          { key: 'no', header: 'Number', render: (r) => <Typography variant="body2" fontWeight={600}>{r.paymentNo}</Typography> },
          { key: 'date', header: 'Date', render: (r) => formatDate(r.paymentDate) },
          { key: 'supplier', header: 'Supplier', render: (r) => r.supplierName },
          ...(atStore ? [] : [{ key: 'store', header: 'Store', render: (r: SupplierPayment) => r.storeName }]),
          { key: 'mode', header: 'Mode', render: (r) => `${PAYMENT_MODES.find((m) => m.value === r.mode)?.label}${r.reference ? ` · ${r.reference}` : ''}` },
          { key: 'amount', header: 'Amount', align: 'right', render: (r) => formatMoney(r.amount) },
          { key: 'advance', header: 'Unallocated', align: 'right', render: (r) => (r.unallocatedAmount > 0 ? formatMoney(r.unallocatedAmount) : '-') },
          { key: 'status', header: 'Status', render: (r) => <PurchaseStatusChip status={r.status} /> },
        ]}
      />
      {recording && <PaymentDialog onClose={() => setRecording(false)} />}
      {viewing && <PaymentDetailDialog payment={viewing} onClose={() => setViewing(null)} />}
    </>
  );
}

/** Records a payment to a supplier and allocates it to outstanding invoices (oldest due first by default). */
export function PaymentDialog({ supplier: fixed, onClose }: { supplier?: { id: string; name: string }; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [supplier, setSupplier] = useState<{ id: string; name: string } | null>(fixed ?? null);
  const [mode, setMode] = useState<PaymentMode>('BANK_TRANSFER');
  const [reference, setReference] = useState('');
  const [amount, setAmount] = useState('');
  const [date, setDate] = useState(dayjs().format('YYYY-MM-DD'));
  const [remarks, setRemarks] = useState('');
  const [alloc, setAlloc] = useState<Record<string, string>>({});
  const [errors, setErrors] = useState<Record<string, string>>({});
  const ledger = useQuery({
    queryKey: ['supplier-ledger', supplier?.id, 'payment'],
    queryFn: () => supplierPaymentApi.ledger(supplier!.id),
    enabled: !!supplier,
  });
  const invoices = ledger.data?.outstandingInvoices ?? [];
  const allocated = Object.values(alloc).reduce((a, v) => a + (Number(v) || 0), 0);
  const save = useMutation({
    mutationFn: () => supplierPaymentApi.create({
      supplierId: supplier!.id, paymentDate: date, mode, reference: reference.trim() || undefined, amount: Number(amount),
      remarks: remarks.trim() || undefined,
      allocations: Object.entries(alloc).filter(([, v]) => Number(v) > 0).map(([invoiceId, v]) => ({ invoiceId, amount: Number(v) })),
    }),
    onSuccess: (p) => {
      enqueueSnackbar(`Payment ${p.paymentNo} of ${formatMoney(p.amount)} recorded`, { variant: 'success' });
      ['supplier-payments', 'purchase-invoices', 'supplier-ledger', 'purchase-invoice'].forEach((k) => queryClient.invalidateQueries({ queryKey: [k] }));
      onClose();
    },
    onError: (e) => {
      if (e instanceof ApiError) setErrors(Object.fromEntries(e.fieldErrors.map((f) => [fieldKey(f.field), f.message])));
    },
  });
  const submit = () => {
    const e: Record<string, string> = {};
    if (!supplier) e.supplierId = 'Choose the supplier';
    if (!/^\d+(\.\d{1,2})?$/.test(amount.trim()) || Number(amount) <= 0) e.amount = 'Enter the amount';
    if (mode !== 'CASH' && !reference.trim()) e.reference = 'Enter the cheque, UTR or transaction number';
    if (allocated > Number(amount) + 0.001) e.amount = `Allocations add up to ${allocated.toFixed(2)}`;
    invoices.forEach((inv) => { if (Number(alloc[inv.id] || 0) > inv.outstanding) e[`alloc.${inv.id}`] = `Max ${inv.outstanding}`; });
    setErrors(e);
    if (Object.keys(e).length === 0) save.mutate();
  };
  return (
    <Dialog open onClose={save.isPending ? undefined : onClose} maxWidth="md" fullWidth>
      <DialogTitle>Record payment{fixed ? ` to ${fixed.name}` : ''}</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          {save.error && Object.keys(errors).length === 0 && <Alert severity="error">{errorMessage(save.error)}</Alert>}
          <Grid container spacing={2}>
            {!fixed && (
              <Grid size={{ xs: 12, sm: 6 }}>
                <SupplierSelect value={supplier} onChange={(s) => { setSupplier(s ? { id: s.id, name: s.name } : null); setAlloc({}); }}
                  error={!!errors.supplierId} helperText={errors.supplierId} />
              </Grid>
            )}
            <Grid size={{ xs: 6, sm: 3 }}>
              <TextField fullWidth size="small" label="Amount" required value={amount} error={!!errors.amount} helperText={errors.amount}
                onChange={(e) => setAmount(e.target.value.replace(/[^0-9.]/g, ''))} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            </Grid>
            <Grid size={{ xs: 6, sm: 3 }}>
              <TextField fullWidth size="small" type="date" label="Date" value={date} onChange={(e) => setDate(e.target.value)}
                error={!!errors.paymentDate} helperText={errors.paymentDate} slotProps={{ inputLabel: { shrink: true } }} />
            </Grid>
            <Grid size={{ xs: 6, sm: 3 }}>
              <TextField select fullWidth size="small" label="Mode" value={mode} onChange={(e) => setMode(e.target.value as PaymentMode)}>
                {PAYMENT_MODES.map((m) => <MenuItem key={m.value} value={m.value}>{m.label}</MenuItem>)}
              </TextField>
            </Grid>
            <Grid size={{ xs: 6, sm: 3 }}>
              <TextField fullWidth size="small" label="Reference" value={reference} required={mode !== 'CASH'}
                error={!!errors.reference} helperText={errors.reference} onChange={(e) => setReference(e.target.value)} />
            </Grid>
            <Grid size={{ xs: 12, sm: 6 }}>
              <TextField fullWidth size="small" label="Remarks" value={remarks} onChange={(e) => setRemarks(e.target.value)} />
            </Grid>
          </Grid>
          {supplier && (
            <Stack spacing={1}>
              <Stack direction="row" justifyContent="space-between" alignItems="center">
                <Typography variant="subtitle2">Allocate to invoices</Typography>
                <Button size="small" disabled={!Number(amount) || invoices.length === 0}
                  onClick={() => setAlloc(Object.fromEntries(Object.entries(autoAllocate(invoices, Number(amount))).map(([k, v]) => [k, String(v)])))}>
                  Allocate oldest first
                </Button>
              </Stack>
              {invoices.length === 0 ? (
                <Typography variant="body2" color="text.secondary">No outstanding invoices. The payment is recorded as an advance.</Typography>
              ) : (
                <TableContainer component={Paper} variant="outlined">
                  <Table size="small" aria-label="Outstanding invoices">
                    <TableHead>
                      <TableRow>
                        <TableCell>Invoice</TableCell><TableCell>Bill</TableCell><TableCell>Due</TableCell>
                        <TableCell align="right">Outstanding</TableCell><TableCell sx={{ width: 140 }}>Pay</TableCell>
                      </TableRow>
                    </TableHead>
                    <TableBody>
                      {invoices.map((inv) => (
                        <TableRow key={inv.id}>
                          <TableCell>{inv.docNo}</TableCell>
                          <TableCell>{inv.supplierInvoiceNo}</TableCell>
                          <TableCell><Typography variant="body2" color={inv.overdue ? 'error.main' : undefined}>{formatDate(inv.dueDate)}{inv.overdue ? ' · overdue' : ''}</Typography></TableCell>
                          <TableCell align="right">{formatMoney(inv.outstanding)}</TableCell>
                          <TableCell>
                            <TextField size="small" value={alloc[inv.id] ?? ''} error={!!errors[`alloc.${inv.id}`]} helperText={errors[`alloc.${inv.id}`]}
                              onChange={(e) => setAlloc((a) => ({ ...a, [inv.id]: e.target.value.replace(/[^0-9.]/g, '') }))}
                              slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Pay ${inv.docNo}` } }} />
                          </TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                </TableContainer>
              )}
              <Typography variant="caption" color="text.secondary">
                Allocated {formatMoney(allocated)}{Number(amount) > allocated ? ` · ${formatMoney(Number(amount) - allocated)} stays as an advance` : ''}
              </Typography>
            </Stack>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={save.isPending}>Cancel</Button>
        <Button variant="contained" onClick={submit} disabled={save.isPending}>Record payment</Button>
      </DialogActions>
    </Dialog>
  );
}

function PaymentDetailDialog({ payment, onClose }: { payment: SupplierPayment; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [reason, setReason] = useState('');
  const [cancelling, setCancelling] = useState(false);
  const cancel = useMutation({
    mutationFn: () => supplierPaymentApi.cancel(payment.id, payment.version, reason.trim()),
    onSuccess: (p) => {
      enqueueSnackbar(`Payment ${p.paymentNo} cancelled`, { variant: 'success' });
      ['supplier-payments', 'purchase-invoices', 'supplier-ledger', 'purchase-invoice'].forEach((k) => queryClient.invalidateQueries({ queryKey: [k] }));
      onClose();
    },
  });
  return (
    <Dialog open onClose={cancel.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Payment {payment.paymentNo}</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={1}>
          {cancel.error && <Alert severity="error">{errorMessage(cancel.error)}</Alert>}
          <Typography variant="body2">{payment.supplierName} · {formatDate(payment.paymentDate)} · {PAYMENT_MODES.find((m) => m.value === payment.mode)?.label}{payment.reference ? ` ${payment.reference}` : ''}</Typography>
          <Typography variant="h6">{formatMoney(payment.amount)}</Typography>
          {payment.status === 'CANCELLED' && <Alert severity="warning">Cancelled: {payment.cancelReason}</Alert>}
          {payment.allocations.map((a) => (
            <Stack key={a.invoiceId} direction="row" justifyContent="space-between">
              <RouterLink to={`/purchases/invoices/${a.invoiceId}`}>{a.docNo} (bill {a.supplierInvoiceNo})</RouterLink>
              <Typography variant="body2">{formatMoney(a.amount)}</Typography>
            </Stack>
          ))}
          {payment.unallocatedAmount > 0 && <Typography variant="body2" color="text.secondary">Advance (unallocated): {formatMoney(payment.unallocatedAmount)}</Typography>}
          {cancelling && (
            <TextField autoFocus label="Reason for cancelling" required value={reason} onChange={(e) => setReason(e.target.value)} sx={{ mt: 1 }} />
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={cancel.isPending}>Close</Button>
        {payment.canCancel && !cancelling && <Button color="error" onClick={() => setCancelling(true)}>Cancel payment</Button>}
        {cancelling && <Button color="error" variant="contained" disabled={!reason.trim() || cancel.isPending} onClick={() => cancel.mutate()}>Confirm cancel</Button>}
      </DialogActions>
    </Dialog>
  );
}
