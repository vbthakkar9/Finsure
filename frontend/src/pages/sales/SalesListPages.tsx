import {
  Alert, Box, Button, Card, CardContent, Dialog, DialogActions, DialogContent, DialogTitle, Grid, MenuItem, Paper, Stack,
  Tab, Table, TableBody, TableCell, TableContainer, TableHead, TableRow, Tabs, TextField, Typography,
} from '@mui/material';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import dayjs from 'dayjs';
import { useState } from 'react';
import { Link as RouterLink, useLocation, useNavigate, useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { customerReceiptApi, salesInvoiceApi, salesReturnApi } from '@/api/sales';
import { ApiError, errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { ServerDataTable } from '@/components/tables/ServerDataTable';
import { StoreRequiredHint } from '@/features/inventory/InventoryParts';
import { fieldKey } from '@/features/inventory/documentRules';
import { TENDER_LABEL } from '@/features/sales/posCart';
import { formatDate, formatDateTime, formatMoney } from '@/utils/format';
import type { Customer } from '@/types/api';
import type { CustomerReceipt, ReceiptMode, SalesInvoiceListItem, SalesReturn, Tender } from '@/types/sales';
import { Autocomplete } from '@mui/material';
import { customerApi } from '@/api/endpoints';
import { useDebouncedValue } from '@/components/tables/ServerDataTable';

const TABS = [
  { path: '/sales', label: 'Invoices' },
  { path: '/sales/returns', label: 'Returns' },
  { path: '/sales/receipts', label: 'Receipts' },
];

export function SalesTabs() {
  const { pathname } = useLocation();
  const value = pathname.startsWith('/sales/returns') ? '/sales/returns' : pathname.startsWith('/sales/receipts') ? '/sales/receipts' : '/sales';
  return (
    <Tabs value={value} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
      {TABS.map((t) => <Tab key={t.path} value={t.path} label={t.label} component={RouterLink} to={t.path} />)}
    </Tabs>
  );
}

export const REFUND_LABEL: Record<string, string> = {
  CASH: 'Cash', UPI: 'UPI', CARD: 'Card', BANK_TRANSFER: 'Bank transfer', CREDIT_NOTE: 'Credit note (customer account)',
};

const RECEIPT_MODES: { value: ReceiptMode; label: string }[] = [
  { value: 'CASH', label: 'Cash' }, { value: 'UPI', label: 'UPI' }, { value: 'CARD', label: 'Card' },
  { value: 'BANK_TRANSFER', label: 'Bank transfer' }, { value: 'CHEQUE', label: 'Cheque' },
];

export function SalesInvoicesPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const [q, setQ] = useState('');
  const [from, setFrom] = useState(dayjs().subtract(30, 'day').format('YYYY-MM-DD'));
  const [to, setTo] = useState(dayjs().format('YYYY-MM-DD'));
  const [mode, setMode] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const query = { q: q || undefined, from: from || undefined, to: to || undefined, mode: mode || undefined, credit: mode === 'UNPAID' ? true : undefined, page, size };
  if (mode === 'UNPAID') query.mode = undefined;
  const { data, error, isFetching } = useQuery({
    queryKey: ['sales-invoices', ctx.contextKey, query],
    queryFn: () => salesInvoiceApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const atStore = ctx.level === 'STORE';
  return (
    <>
      <PageHeader title="Sales" subtitle="Bills, returns and payments received"
        actions={atStore && can('SALES_CREATE') && <Button variant="contained" onClick={() => navigate('/pos')}>New bill</Button>} />
      <SalesTabs />
      <ServerDataTable<SalesInvoiceListItem>
        data={data} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(v) => { setSize(v); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }} searchPlaceholder="Search number, customer or mobile"
        rowKey={(r) => r.id} onRowClick={(r) => navigate(`/sales/invoices/${r.id}`)}
        emptyMessage="No bills in this period"
        toolbar={
          <Stack direction="row" spacing={2}>
            <TextField size="small" type="date" label="From" value={from} onChange={(e) => { setFrom(e.target.value); setPage(0); }} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField size="small" type="date" label="To" value={to} onChange={(e) => { setTo(e.target.value); setPage(0); }} slotProps={{ inputLabel: { shrink: true } }} />
            <TextField select size="small" label="Payment" value={mode} sx={{ minWidth: 150 }} onChange={(e) => { setMode(e.target.value); setPage(0); }}>
              <MenuItem value="">All</MenuItem>
              {(Object.keys(TENDER_LABEL) as Tender[]).map((m) => <MenuItem key={m} value={m}>{TENDER_LABEL[m]}</MenuItem>)}
              <MenuItem value="UNPAID">Credit unpaid</MenuItem>
            </TextField>
          </Stack>
        }
        columns={[
          { key: 'no', header: 'Bill', render: (r) => <Typography variant="body2" fontWeight={600}>{r.invoiceNo}</Typography> },
          { key: 'when', header: 'When', render: (r) => formatDateTime(r.createdAt) },
          ...(atStore ? [] : [{ key: 'store', header: 'Store', render: (r: SalesInvoiceListItem) => r.storeName }]),
          { key: 'customer', header: 'Customer', render: (r) => [r.customerName, r.customerMobile].filter(Boolean).join(' · ') || 'Walk-in' },
          { key: 'items', header: 'Lines', align: 'right', render: (r) => r.lineCount },
          { key: 'modes', header: 'Paid by', render: (r) => r.paymentModes ?? '-' },
          { key: 'net', header: 'Amount', align: 'right', render: (r) => formatMoney(r.netAmount) },
          { key: 'due', header: 'Credit due', align: 'right', render: (r) => (r.outstanding > 0 ? formatMoney(r.outstanding) : '-') },
          { key: 'ret', header: 'Returned', align: 'right', render: (r) => (r.returnedAmount > 0 ? formatMoney(r.returnedAmount) : '-') },
        ]}
      />
    </>
  );
}

export function SalesReturnsPage() {
  const ctx = useBusinessContext();
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const navigate = useNavigate();
  const query = { q: q || undefined, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['sales-returns', ctx.contextKey, query],
    queryFn: () => salesReturnApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  return (
    <>
      <PageHeader title="Sales" subtitle="Credit notes. Take goods back from a bill's page." />
      <SalesTabs />
      <ServerDataTable<SalesReturn>
        data={data} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(v) => { setSize(v); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }} searchPlaceholder="Search credit note, bill or customer"
        rowKey={(r) => r.id} onRowClick={(r) => navigate(`/sales/invoices/${r.invoiceId}`)}
        emptyMessage="No returns"
        columns={[
          { key: 'no', header: 'Credit note', render: (r) => <Typography variant="body2" fontWeight={600}>{r.creditNoteNo}</Typography> },
          { key: 'date', header: 'Date', render: (r) => formatDateTime(r.createdAt) },
          { key: 'inv', header: 'Against bill', render: (r) => r.invoiceNo },
          { key: 'customer', header: 'Customer', render: (r) => r.customerName ?? 'Walk-in' },
          { key: 'refund', header: 'Refund', render: (r) => REFUND_LABEL[r.refundMode] },
          { key: 'reason', header: 'Reason', render: (r) => r.reason ?? '-' },
          { key: 'net', header: 'Amount', align: 'right', render: (r) => formatMoney(r.netAmount) },
        ]}
      />
    </>
  );
}

export function CustomerReceiptsPage() {
  const ctx = useBusinessContext();
  const { can } = usePermissions();
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [recording, setRecording] = useState(false);
  const [viewing, setViewing] = useState<CustomerReceipt | null>(null);
  const query = { q: q || undefined, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['customer-receipts', ctx.contextKey, query],
    queryFn: () => customerReceiptApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const atStore = ctx.level === 'STORE';
  return (
    <>
      <PageHeader title="Sales" subtitle="Payments received from customers against credit bills"
        actions={atStore && can('CUSTOMER_RECEIPT_MANAGE') && <Button variant="contained" onClick={() => setRecording(true)}>Receive payment</Button>} />
      <SalesTabs />
      {!atStore && can('CUSTOMER_RECEIPT_MANAGE') && <StoreRequiredHint action="receive payments" />}
      <ServerDataTable<CustomerReceipt>
        data={data} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(v) => { setSize(v); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }} searchPlaceholder="Search receipt, customer or reference"
        rowKey={(r) => r.id} onRowClick={setViewing} emptyMessage="No receipts"
        columns={[
          { key: 'no', header: 'Receipt', render: (r) => <Typography variant="body2" fontWeight={600}>{r.receiptNo}</Typography> },
          { key: 'date', header: 'Date', render: (r) => formatDate(r.receiptDate) },
          { key: 'customer', header: 'Customer', render: (r) => r.customerName },
          { key: 'mode', header: 'Mode', render: (r) => `${RECEIPT_MODES.find((m) => m.value === r.mode)?.label}${r.reference ? ` · ${r.reference}` : ''}` },
          { key: 'amount', header: 'Amount', align: 'right', render: (r) => formatMoney(r.amount) },
          { key: 'adv', header: 'Unallocated', align: 'right', render: (r) => (r.unallocatedAmount > 0 ? formatMoney(r.unallocatedAmount) : '-') },
          { key: 'status', header: 'Status', render: (r) => (r.status === 'CANCELLED' ? 'Cancelled' : 'Posted') },
        ]}
      />
      {recording && <ReceiptDialog onClose={() => setRecording(false)} />}
      {viewing && <ReceiptDetailDialog receipt={viewing} onClose={() => setViewing(null)} />}
    </>
  );
}

function CustomerField({ value, onChange, error }: { value: { id: string; name: string } | null; onChange: (c: Customer | null) => void; error?: string }) {
  const ctx = useBusinessContext();
  const [input, setInput] = useState('');
  const q = useDebouncedValue(input, 250);
  const options = useQuery({
    queryKey: ['customer-search', ctx.selection?.organizationId, q],
    queryFn: () => customerApi.list({ q: q || undefined, status: 'ACTIVE', page: 0, size: 15 }),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const items = options.data?.items ?? [];
  const selected = value ? (items.find((c) => c.id === value.id) ?? ({ id: value.id, name: value.name } as Customer)) : null;
  return (
    <Autocomplete<Customer>
      options={items} value={selected} onChange={(_, c) => onChange(c)} inputValue={input}
      onInputChange={(_, v, reason) => { if (reason !== 'reset') setInput(v); }}
      getOptionLabel={(c) => c.name} isOptionEqualToValue={(a, b) => a.id === b.id} filterOptions={(x) => x}
      renderInput={(params) => <TextField {...params} size="small" label="Customer" required error={!!error} helperText={error} />}
    />
  );
}

/** Receives a customer's payment and allocates it to credit bills (oldest first by default). */
export function ReceiptDialog({ customer: fixed, onClose }: { customer?: { id: string; name: string }; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [customer, setCustomer] = useState<{ id: string; name: string } | null>(fixed ?? null);
  const [mode, setMode] = useState<ReceiptMode>('CASH');
  const [reference, setReference] = useState('');
  const [amount, setAmount] = useState('');
  const [alloc, setAlloc] = useState<Record<string, string>>({});
  const [errors, setErrors] = useState<Record<string, string>>({});
  const ledger = useQuery({ queryKey: ['customer-ledger', customer?.id, 'receipt'], queryFn: () => customerReceiptApi.ledger(customer!.id), enabled: !!customer });
  const invoices = ledger.data?.outstandingInvoices ?? [];
  const allocated = Object.values(alloc).reduce((a, v) => a + (Number(v) || 0), 0);
  const save = useMutation({
    mutationFn: () => customerReceiptApi.create({
      customerId: customer!.id, mode, reference: reference.trim() || undefined, amount: Number(amount),
      allocations: Object.entries(alloc).filter(([, v]) => Number(v) > 0).map(([invoiceId, v]) => ({ invoiceId, amount: Number(v) })),
    }),
    onSuccess: (r) => {
      enqueueSnackbar(`Receipt ${r.receiptNo} of ${formatMoney(r.amount)} recorded`, { variant: 'success' });
      ['customer-receipts', 'sales-invoices', 'customer-ledger', 'sales-invoice', 'customer-account'].forEach((k) => queryClient.invalidateQueries({ queryKey: [k] }));
      onClose();
    },
    onError: (e) => { if (e instanceof ApiError) setErrors(Object.fromEntries(e.fieldErrors.map((f) => [fieldKey(f.field), f.message]))); },
  });
  const allocateOldest = () => {
    let left = Number(amount) || 0;
    const next: Record<string, string> = {};
    for (const inv of invoices) {
      if (left <= 0) break;
      const take = Math.round(Math.min(left, inv.outstanding) * 100) / 100;
      next[inv.id] = String(take);
      left = Math.round((left - take) * 100) / 100;
    }
    setAlloc(next);
  };
  const submit = () => {
    const e: Record<string, string> = {};
    if (!customer) e.customerId = 'Choose the customer';
    if (!/^\d+(\.\d{1,2})?$/.test(amount.trim()) || Number(amount) <= 0) e.amount = 'Enter the amount';
    if (mode !== 'CASH' && !reference.trim()) e.reference = 'Enter the reference';
    if (allocated > Number(amount) + 0.001) e.amount = `Allocations add up to ${allocated.toFixed(2)}`;
    setErrors(e);
    if (Object.keys(e).length === 0) save.mutate();
  };
  return (
    <Dialog open onClose={save.isPending ? undefined : onClose} maxWidth="md" fullWidth>
      <DialogTitle>Receive payment{fixed ? ` from ${fixed.name}` : ''}</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          {save.error && Object.keys(errors).length === 0 && <Alert severity="error">{errorMessage(save.error)}</Alert>}
          <Grid container spacing={2}>
            {!fixed && <Grid size={{ xs: 12, sm: 6 }}><CustomerField value={customer} onChange={(c) => { setCustomer(c ? { id: c.id, name: c.name } : null); setAlloc({}); }} error={errors.customerId} /></Grid>}
            <Grid size={{ xs: 6, sm: 3 }}>
              <TextField fullWidth size="small" label="Amount" required value={amount} error={!!errors.amount} helperText={errors.amount}
                onChange={(e) => setAmount(e.target.value.replace(/[^0-9.]/g, ''))} slotProps={{ htmlInput: { inputMode: 'decimal' } }} />
            </Grid>
            <Grid size={{ xs: 6, sm: 3 }}>
              <TextField select fullWidth size="small" label="Mode" value={mode} onChange={(e) => setMode(e.target.value as ReceiptMode)}>
                {RECEIPT_MODES.map((m) => <MenuItem key={m.value} value={m.value}>{m.label}</MenuItem>)}
              </TextField>
            </Grid>
            {mode !== 'CASH' && (
              <Grid size={{ xs: 12, sm: 6 }}>
                <TextField fullWidth size="small" label="Reference" required value={reference} error={!!errors.reference} helperText={errors.reference}
                  onChange={(e) => setReference(e.target.value)} />
              </Grid>
            )}
          </Grid>
          {customer && (
            <Stack spacing={1}>
              <Stack direction="row" justifyContent="space-between" alignItems="center">
                <Typography variant="subtitle2">Credit bills{ledger.data ? ` · owes ${formatMoney(ledger.data.closingBalance)}` : ''}</Typography>
                <Button size="small" disabled={!Number(amount) || invoices.length === 0} onClick={allocateOldest}>Allocate oldest first</Button>
              </Stack>
              {invoices.length === 0 ? <Typography variant="body2" color="text.secondary">No unpaid credit bills. The amount is kept as an advance.</Typography> : (
                <TableContainer component={Paper} variant="outlined">
                  <Table size="small" aria-label="Credit bills">
                    <TableHead><TableRow><TableCell>Bill</TableCell><TableCell>Date</TableCell><TableCell>Due</TableCell><TableCell align="right">Outstanding</TableCell><TableCell sx={{ width: 140 }}>Receive</TableCell></TableRow></TableHead>
                    <TableBody>
                      {invoices.map((inv) => (
                        <TableRow key={inv.id}>
                          <TableCell>{inv.invoiceNo}</TableCell>
                          <TableCell>{formatDate(inv.invoiceDate)}</TableCell>
                          <TableCell><Typography variant="body2" color={inv.overdue ? 'error.main' : undefined}>{formatDate(inv.dueDate)}{inv.overdue ? ' · overdue' : ''}</Typography></TableCell>
                          <TableCell align="right">{formatMoney(inv.outstanding)}</TableCell>
                          <TableCell>
                            <TextField size="small" value={alloc[inv.id] ?? ''} error={!!errors[`alloc.${inv.id}`]}
                              onChange={(e) => setAlloc((a) => ({ ...a, [inv.id]: e.target.value.replace(/[^0-9.]/g, '') }))}
                              slotProps={{ htmlInput: { inputMode: 'decimal', 'aria-label': `Receive ${inv.invoiceNo}` } }} />
                          </TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                </TableContainer>
              )}
            </Stack>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={save.isPending}>Cancel</Button>
        <Button variant="contained" onClick={submit} disabled={save.isPending}>Record receipt</Button>
      </DialogActions>
    </Dialog>
  );
}

function ReceiptDetailDialog({ receipt, onClose }: { receipt: CustomerReceipt; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [reason, setReason] = useState('');
  const [cancelling, setCancelling] = useState(false);
  const cancel = useMutation({
    mutationFn: () => customerReceiptApi.cancel(receipt.id, receipt.version, reason.trim()),
    onSuccess: () => {
      ['customer-receipts', 'sales-invoices', 'customer-ledger'].forEach((k) => queryClient.invalidateQueries({ queryKey: [k] }));
      onClose();
    },
  });
  return (
    <Dialog open onClose={cancel.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <DialogTitle>Receipt {receipt.receiptNo}</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={1}>
          {cancel.error && <Alert severity="error">{errorMessage(cancel.error)}</Alert>}
          <Typography variant="body2">{receipt.customerName} · {formatDate(receipt.receiptDate)} · {receipt.mode}{receipt.reference ? ` ${receipt.reference}` : ''}</Typography>
          <Typography variant="h6">{formatMoney(receipt.amount)}</Typography>
          {receipt.status === 'CANCELLED' && <Alert severity="warning">Cancelled: {receipt.cancelReason}</Alert>}
          {receipt.allocations.map((a) => (
            <Stack key={a.invoiceId} direction="row" justifyContent="space-between">
              <RouterLink to={`/sales/invoices/${a.invoiceId}`}>{a.invoiceNo}</RouterLink>
              <Typography variant="body2">{formatMoney(a.amount)}</Typography>
            </Stack>
          ))}
          {receipt.unallocatedAmount > 0 && <Typography variant="body2" color="text.secondary">Advance: {formatMoney(receipt.unallocatedAmount)}</Typography>}
          {cancelling && <TextField autoFocus label="Reason for cancelling" required value={reason} onChange={(e) => setReason(e.target.value)} />}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={cancel.isPending}>Close</Button>
        {receipt.canCancel && !cancelling && <Button color="error" onClick={() => setCancelling(true)}>Cancel receipt</Button>}
        {cancelling && <Button color="error" variant="contained" disabled={!reason.trim() || cancel.isPending} onClick={() => cancel.mutate()}>Confirm cancel</Button>}
      </DialogActions>
    </Dialog>
  );
}

const LEDGER_LABEL: Record<string, string> = {
  INVOICE: 'Credit sale', CREDIT_NOTE: 'Credit note', RECEIPT: 'Payment received', RECEIPT_CANCELLED: 'Receipt cancelled',
};

export function CustomerLedgerPage() {
  const { customerId = '' } = useParams();
  const ctx = useBusinessContext();
  const { can } = usePermissions();
  const [from, setFrom] = useState(dayjs().subtract(1, 'year').format('YYYY-MM-DD'));
  const [to, setTo] = useState(dayjs().format('YYYY-MM-DD'));
  const [receiving, setReceiving] = useState(false);
  const { data: l, error, refetch } = useQuery({
    queryKey: ['customer-ledger', customerId, ctx.contextKey, from, to],
    queryFn: () => customerReceiptApi.ledger(customerId, { from, to }),
    enabled: ctx.ready,
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!l) return <TableSkeleton />;
  return (
    <>
      <PageHeader title={`${l.customerName} · ledger`}
        subtitle={`${l.customerCode}${l.mobile ? ` · ${l.mobile}` : ''} · credit limit ${formatMoney(l.creditLimit)}${l.organizationWide ? '' : ' · your stores only'}`}
        actions={ctx.level === 'STORE' && can('CUSTOMER_RECEIPT_MANAGE') && <Button variant="contained" onClick={() => setReceiving(true)}>Receive payment</Button>} />
      <Stack spacing={2}>
        <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr 1fr', md: 'repeat(4, 1fr)' } }}>
          {([['Opening balance', l.openingBalance], ['Credit sales (debit)', l.totalDebit], ['Received and credited', l.totalCredit], ['Balance receivable', l.closingBalance]] as [string, number][]).map(([label, v]) => (
            <Card key={label} variant="outlined"><CardContent><Typography variant="body2" color="text.secondary">{label}</Typography><Typography variant="h6">{formatMoney(v)}</Typography></CardContent></Card>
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
                  <TableCell>{LEDGER_LABEL[e.entryType] ?? e.entryType}</TableCell>
                  <TableCell>{e.referenceType === 'SALES_INVOICE' ? <RouterLink to={`/sales/invoices/${e.referenceId}`}>{e.referenceNo}</RouterLink> : e.referenceNo}</TableCell>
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
        <Typography variant="subtitle1" fontWeight={600}>Unpaid credit bills{l.overdueAmount > 0 ? ` · ${formatMoney(l.overdueAmount)} overdue` : ''}</Typography>
        {l.outstandingInvoices.length === 0 ? <Typography variant="body2" color="text.secondary">Nothing outstanding.</Typography> : (
          <TableContainer component={Paper} variant="outlined">
            <Table size="small" aria-label="Unpaid bills">
              <TableHead><TableRow><TableCell>Bill</TableCell><TableCell>Date</TableCell><TableCell>Due</TableCell><TableCell>Store</TableCell><TableCell align="right">Credit</TableCell><TableCell align="right">Outstanding</TableCell></TableRow></TableHead>
              <TableBody>
                {l.outstandingInvoices.map((i) => (
                  <TableRow key={i.id}>
                    <TableCell><RouterLink to={`/sales/invoices/${i.id}`}>{i.invoiceNo}</RouterLink></TableCell>
                    <TableCell>{formatDate(i.invoiceDate)}</TableCell>
                    <TableCell><Typography variant="body2" color={i.overdue ? 'error.main' : undefined}>{formatDate(i.dueDate)}{i.overdue ? ' · overdue' : ''}</Typography></TableCell>
                    <TableCell>{i.storeName}</TableCell>
                    <TableCell align="right">{formatMoney(i.creditAmount)}</TableCell>
                    <TableCell align="right"><strong>{formatMoney(i.outstanding)}</strong></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </Stack>
      {receiving && <ReceiptDialog customer={{ id: l.customerId, name: l.customerName }} onClose={() => setReceiving(false)} />}
    </>
  );
}
