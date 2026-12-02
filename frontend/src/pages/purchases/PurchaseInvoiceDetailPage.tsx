import {
  Alert, Button, Card, CardContent, Dialog, DialogActions, DialogContent, DialogTitle, Grid, Paper, Stack, Table,
  TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { Link as RouterLink, useNavigate, useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { purchaseInvoiceApi, purchaseReturnApi } from '@/api/purchase';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { formatQty } from '@/features/inventory/documentRules';
import { AmountSummary, PurchaseStatusChip, PurchaseTabs } from '@/features/purchase/PurchaseParts';
import { formatDate, formatDateTime, formatMoney } from '@/utils/format';
import type { PurchaseInvoice } from '@/types/purchase';
import { PaymentDialog } from './PurchaseListPages';

type Action = 'submit' | 'approve' | 'cancel';

export function PurchaseInvoiceDetailPage() {
  const { invoiceId = '' } = useParams();
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { can } = usePermissions();
  const [confirm, setConfirm] = useState<Action | null>(null);
  const [rejecting, setRejecting] = useState(false);
  const [paying, setPaying] = useState(false);
  const { data: inv, error, refetch } = useQuery({
    queryKey: ['purchase-invoice', invoiceId],
    queryFn: () => purchaseInvoiceApi.get(invoiceId),
    enabled: ctx.ready,
  });
  const returns = useQuery({
    queryKey: ['purchase-returns', 'invoice', invoiceId],
    queryFn: () => purchaseReturnApi.list({ invoiceId, size: 50 }),
    enabled: ctx.ready && inv?.status === 'POSTED',
  });
  const done = (saved: PurchaseInvoice, message: string) => {
    queryClient.setQueryData(['purchase-invoice', saved.id], saved);
    ['purchase-invoices', 'purchase-orders', 'stock', 'batches', 'ledger', 'supplier-ledger'].forEach((k) => queryClient.invalidateQueries({ queryKey: [k] }));
    enqueueSnackbar(message, { variant: 'success' });
  };
  const action = useMutation({
    mutationFn: (a: Action) => purchaseInvoiceApi.action(invoiceId, a, inv!.version),
    onSuccess: (saved) => {
      setConfirm(null);
      done(saved, `${saved.docNo}: ${saved.status === 'POSTED' ? 'posted, stock received' : saved.status === 'PENDING_APPROVAL' ? 'sent for approval' : saved.status.toLowerCase()}`);
    },
  });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!inv) return <TableSkeleton />;
  const a = inv.actions;
  const intra = inv.taxMode === 'INTRA';
  const atInvoiceStore = ctx.store?.id === inv.storeId;

  return (
    <>
      <PageHeader title={`Purchase invoice ${inv.docNo}`}
        subtitle={`${inv.supplierName} · bill ${inv.supplierInvoiceNo} of ${formatDate(inv.supplierInvoiceDate)} · ${inv.storeName}`}
        actions={
          <Stack direction="row" spacing={1} alignItems="center">
            <PurchaseStatusChip status={inv.status} />
            {a.edit && <Button variant="outlined" onClick={() => navigate(`/purchases/invoices/${inv.id}/edit`)}>Edit</Button>}
            {a.cancel && <Button color="inherit" onClick={() => setConfirm('cancel')}>Cancel invoice</Button>}
            {a.reject && <Button color="error" variant="outlined" onClick={() => setRejecting(true)}>Reject</Button>}
            {a.approve && <Button variant="contained" onClick={() => setConfirm('approve')}>Approve</Button>}
            {a.submit && <Button variant="contained" onClick={() => setConfirm('submit')}>{a.needsApproval ? 'Submit for approval' : 'Submit and post'}</Button>}
            {inv.returnAllowed && atInvoiceStore && (
              <Button variant="outlined" onClick={() => navigate(`/purchases/returns/new?invoiceId=${inv.id}`)}>Return goods</Button>
            )}
            {inv.status === 'POSTED' && inv.outstanding > 0 && atInvoiceStore && can('SUPPLIER_PAYMENT_MANAGE') && (
              <Button variant="contained" onClick={() => setPaying(true)}>Record payment</Button>
            )}
          </Stack>
        } />
      <PurchaseTabs />
      <Stack spacing={2}>
        {action.error && <Alert severity="error">{errorMessage(action.error)}</Alert>}
        {inv.status === 'PENDING_APPROVAL' && !a.approve && a.reject && (
          <Alert severity="info">You entered or submitted this invoice, so another user must approve it.</Alert>
        )}
        {inv.status === 'REJECTED' && <Alert severity="error">Rejected by {inv.rejectedByName}: {inv.rejectionReason}</Alert>}
        <Card variant="outlined">
          <CardContent>
            <Grid container spacing={2}>
              <Grid size={{ xs: 12, md: 6 }}>
                <Stack spacing={0.5}>
                  <Row label="Supplier" value={<RouterLink to={`/suppliers/${inv.supplierId}/ledger`}>{inv.supplierName}</RouterLink>} />
                  <Row label="GSTIN" value={inv.supplierGstin ?? '-'} />
                  <Row label="GST" value={intra ? 'Within the state (CGST + SGST)' : 'Inter-state (IGST)'} />
                  {inv.poNo && <Row label="Purchase order" value={<RouterLink to={`/purchases/orders/${inv.purchaseOrderId}`}>{inv.poNo}</RouterLink>} />}
                  <Row label="Received" value={formatDate(inv.receivedDate)} />
                  {inv.dueDate && <Row label="Due" value={formatDate(inv.dueDate)} />}
                  {inv.remarks && <Row label="Remarks" value={inv.remarks} />}
                </Stack>
              </Grid>
              <Grid size={{ xs: 12, md: 6 }}>
                <Stack spacing={0.5}>
                  <Row label="Entered" value={`${inv.createdByName ?? '-'} · ${formatDateTime(inv.createdAt)}`} />
                  {inv.submittedAt && <Row label="Submitted" value={`${inv.submittedByName ?? '-'} · ${formatDateTime(inv.submittedAt)}`} />}
                  {inv.approvedAt && <Row label="Approved" value={`${inv.approvedByName ?? '-'} · ${formatDateTime(inv.approvedAt)}`} />}
                  {inv.postedAt && <Row label="Posted" value={`${inv.postedByName ?? '-'} · ${formatDateTime(inv.postedAt)}`} />}
                  {inv.cancelledAt && <Row label="Cancelled" value={`${inv.cancelledByName ?? '-'} · ${formatDateTime(inv.cancelledAt)}`} />}
                  {inv.status === 'POSTED' && (
                    <>
                      <Row label="Paid" value={formatMoney(inv.paidAmount)} />
                      {inv.returnedAmount > 0 && <Row label="Returned" value={formatMoney(inv.returnedAmount)} />}
                      <Row label="Outstanding" value={<strong>{formatMoney(inv.outstanding)}</strong>} />
                    </>
                  )}
                </Stack>
              </Grid>
            </Grid>
          </CardContent>
        </Card>

        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Invoice lines">
            <TableHead>
              <TableRow>
                <TableCell>Product</TableCell><TableCell>Batch</TableCell><TableCell>Expiry</TableCell>
                <TableCell align="right">MRP</TableCell><TableCell align="right">Qty + free</TableCell>
                <TableCell align="right">Rate</TableCell><TableCell align="right">Disc</TableCell>
                <TableCell align="right">Taxable</TableCell>
                <TableCell align="right">{intra ? 'CGST + SGST' : 'IGST'}</TableCell>
                <TableCell align="right">Total</TableCell><TableCell align="right">Cost/pack</TableCell>
                {inv.status === 'POSTED' && <TableCell align="right">Returned</TableCell>}
              </TableRow>
            </TableHead>
            <TableBody>
              {inv.lines.map((l) => (
                <TableRow key={l.id}>
                  <TableCell>{l.productName}{l.strength ? ` ${l.strength}` : ''}<Typography variant="caption" display="block" color="text.secondary">HSN {l.hsnCode} · GST {l.gstRate}%</Typography></TableCell>
                  <TableCell>{l.batchNo}</TableCell>
                  <TableCell>{formatDate(l.expiryDate, 'MMM YYYY')}</TableCell>
                  <TableCell align="right">{formatMoney(l.mrp)}</TableCell>
                  <TableCell align="right">{formatQty(l.quantity)}{l.freeQuantity > 0 ? ` + ${formatQty(l.freeQuantity)}` : ''} {l.packUnitCode}</TableCell>
                  <TableCell align="right">{formatMoney(l.rate)}</TableCell>
                  <TableCell align="right">{l.discountPercent > 0 ? `${l.discountPercent}%` : '-'}</TableCell>
                  <TableCell align="right">{formatMoney(l.taxableAmount)}</TableCell>
                  <TableCell align="right">{formatMoney(intra ? l.cgstAmount + l.sgstAmount : l.igstAmount)}</TableCell>
                  <TableCell align="right">{formatMoney(l.lineTotal)}</TableCell>
                  <TableCell align="right">{formatMoney(l.costPrice)}</TableCell>
                  {inv.status === 'POSTED' && <TableCell align="right">{l.returnedQuantity > 0 ? formatQty(l.returnedQuantity) : '-'}</TableCell>}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>

        <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" spacing={2} alignItems="flex-start">
          <Stack spacing={1} sx={{ flex: 1 }}>
            {(returns.data?.items ?? []).length > 0 && (
              <>
                <Typography variant="subtitle2">Returns against this invoice</Typography>
                {returns.data!.items.map((r) => (
                  <Typography key={r.id} variant="body2">
                    <RouterLink to={`/purchases/returns/${r.id}`}>{r.docNo}</RouterLink> · {formatDate(r.returnDate)} · {formatMoney(r.netAmount)} · {r.status.toLowerCase()}
                  </Typography>
                ))}
              </>
            )}
            {inv.supplierTotal != null && <Typography variant="caption" color="text.secondary">Bill total entered: {formatMoney(inv.supplierTotal)}</Typography>}
          </Stack>
          <AmountSummary rows={[['Gross', inv.grossAmount], ['Discount', -inv.discountAmount], ['Taxable', inv.taxableAmount],
            ['CGST', inv.cgstAmount], ['SGST', inv.sgstAmount], ['IGST', inv.igstAmount], ['Cess', inv.cessAmount],
            ['Round off', inv.roundOff]]} total={inv.netAmount} />
        </Stack>
      </Stack>

      {confirm && (
        <ConfirmDialog open busy={action.isPending} destructive={confirm === 'cancel'}
          title={{ submit: 'Submit invoice', approve: 'Approve and post', cancel: 'Cancel invoice' }[confirm]}
          confirmLabel={{ submit: 'Submit', approve: 'Approve', cancel: 'Cancel invoice' }[confirm]}
          message={confirm === 'cancel' ? `${inv.docNo} will be cancelled. Nothing is posted.`
            : confirm === 'submit' && a.needsApproval ? `${inv.docNo} will be sent for approval.`
              : `${inv.docNo} will be posted: stock is received and ${formatMoney(inv.netAmount)} is added to what you owe ${inv.supplierName}. Posted invoices can't be edited.`}
          onConfirm={() => action.mutate(confirm)} onClose={() => setConfirm(null)} />
      )}
      {rejecting && <RejectDialog invoice={inv} onClose={() => setRejecting(false)} onDone={(s) => { setRejecting(false); done(s, `${s.docNo} rejected`); }} />}
      {paying && <PaymentDialog supplier={{ id: inv.supplierId, name: inv.supplierName }} onClose={() => setPaying(false)} />}
    </>
  );
}

function Row({ label, value }: { label: string; value: ReactNode }) {
  return (
    <Stack direction="row" spacing={2}>
      <Typography variant="body2" color="text.secondary" sx={{ width: 120, flexShrink: 0 }}>{label}</Typography>
      <Typography variant="body2" component="div">{value}</Typography>
    </Stack>
  );
}

function RejectDialog({ invoice, onClose, onDone }: { invoice: PurchaseInvoice; onClose: () => void; onDone: (i: PurchaseInvoice) => void }) {
  const [reason, setReason] = useState('');
  const reject = useMutation({ mutationFn: () => purchaseInvoiceApi.reject(invoice.id, invoice.version, reason.trim()), onSuccess: onDone });
  return (
    <Dialog open onClose={reject.isPending ? undefined : onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Reject {invoice.docNo}</DialogTitle>
      <DialogContent>
        {reject.error && <Alert severity="error" sx={{ mb: 2 }}>{errorMessage(reject.error)}</Alert>}
        <TextField autoFocus fullWidth multiline minRows={2} label="Reason" required value={reason}
          onChange={(e) => setReason(e.target.value)} sx={{ mt: 1 }} slotProps={{ htmlInput: { maxLength: 500 } }} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={reject.isPending}>Cancel</Button>
        <Button color="error" variant="contained" disabled={!reason.trim() || reject.isPending} onClick={() => reject.mutate()}>Reject</Button>
      </DialogActions>
    </Dialog>
  );
}
