import {
  Alert, Box, Button, Card, CardContent, Grid, MenuItem, Paper, Stack, Table, TableBody, TableCell, TableContainer,
  TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { salesInvoiceApi, salesReturnApi } from '@/api/sales';
import { ApiError, errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { StoreRequiredHint } from '@/features/inventory/InventoryParts';
import { formatQty } from '@/features/inventory/documentRules';
import { AmountSummary } from '@/features/purchase/PurchaseParts';
import { TENDER_LABEL } from '@/features/sales/posCart';
import { formatDate, formatDateTime, formatMoney } from '@/utils/format';
import type { RefundMode, SalesInvoice } from '@/types/sales';
import { REFUND_LABEL, ReceiptDialog, SalesTabs } from './SalesListPages';

export function SalesInvoiceDetailPage() {
  const { invoiceId = '' } = useParams();
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const [receiving, setReceiving] = useState(false);
  const { data: inv, error, refetch } = useQuery({ queryKey: ['sales-invoice', invoiceId], queryFn: () => salesInvoiceApi.get(invoiceId), enabled: ctx.ready });
  const returns = useQuery({ queryKey: ['sales-returns', 'invoice', invoiceId], queryFn: () => salesReturnApi.list({ invoiceId, size: 50 }), enabled: ctx.ready });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!inv) return <TableSkeleton />;
  const intra = inv.taxMode === 'INTRA';
  const gst = chargesGst(inv.gstScheme);
  const atStore = ctx.store?.id === inv.storeId;
  return (
    <>
      <PageHeader title={`Bill ${inv.invoiceNo}`}
        subtitle={`${formatDateTime(inv.createdAt)} · ${inv.seller.storeName} · ${inv.customerName ?? 'Walk-in'}${inv.customerMobile ? ` · ${inv.customerMobile}` : ''}`}
        actions={
          <Stack direction="row" spacing={1}>
            <Button variant="outlined" onClick={() => window.open(`/sales/invoices/${inv.id}/print`, '_blank', 'noopener')}>Print</Button>
            {inv.returnAllowed && atStore && <Button variant="outlined" onClick={() => navigate(`/sales/returns/new?invoiceId=${inv.id}`)}>Return items</Button>}
            {inv.outstanding > 0 && inv.customerId && atStore && can('CUSTOMER_RECEIPT_MANAGE') && (
              <Button variant="contained" onClick={() => setReceiving(true)}>Receive payment</Button>
            )}
          </Stack>
        } />
      <SalesTabs />
      <Stack spacing={2}>
        <Card variant="outlined"><CardContent>
          <Grid container spacing={2}>
            <Grid size={{ xs: 12, md: 6 }}>
              <Typography variant="body2">Customer: {inv.customerId
                ? <RouterLink to={`/customers/${inv.customerId}/ledger`}>{inv.customerName}</RouterLink> : inv.customerName ?? 'Walk-in'}
                {inv.customerGstin ? ` · GSTIN ${inv.customerGstin}` : ''}</Typography>
              {gst
                ? <Typography variant="body2">GST: {intra ? 'CGST + SGST' : `IGST (place of supply ${inv.placeOfSupply})`} · prices {inv.pricingMode === 'TAX_INCLUSIVE' ? 'include' : 'exclude'} GST</Typography>
                : <Typography variant="body2">{billTitle(inv.gstScheme)}: {inv.gstScheme === 'COMPOSITION' ? 'composition scheme' : 'unregistered store'}, no GST charged</Typography>}
              {inv.prescriptionConfirmed && <Typography variant="body2">Prescription seen for scheduled medicines</Typography>}
              <Typography variant="body2" color="text.secondary">Billed by {inv.createdByName ?? '-'}</Typography>
            </Grid>
            <Grid size={{ xs: 12, md: 6 }}>
              <Typography variant="body2">Paid: {inv.payments.map((p) => `${TENDER_LABEL[p.mode]} ${formatMoney(p.amount)}${p.reference ? ` (${p.reference})` : ''}`).join(' · ')}</Typography>
              {inv.creditAmount > 0 && <Typography variant="body2">Credit {formatMoney(inv.creditAmount)} · received {formatMoney(inv.receivedAmount)} · credited {formatMoney(inv.creditedAmount)} · <strong>due {formatMoney(inv.outstanding)}</strong></Typography>}
              {inv.returnedAmount > 0 && <Typography variant="body2">Returned {formatMoney(inv.returnedAmount)}</Typography>}
            </Grid>
          </Grid>
        </CardContent></Card>
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Bill lines">
            <TableHead><TableRow>
              <TableCell>Item</TableCell><TableCell>Batch</TableCell><TableCell>Expiry</TableCell><TableCell align="right">Qty</TableCell>
              <TableCell align="right">MRP</TableCell><TableCell align="right">Price</TableCell><TableCell align="right">Disc</TableCell>
              {gst && <><TableCell align="right">Taxable</TableCell><TableCell align="right">GST</TableCell></>}<TableCell align="right">Amount</TableCell>
              <TableCell align="right">Returned</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {inv.lines.map((l) => (
                <TableRow key={l.id}>
                  <TableCell>{l.productName}{l.strength ? ` ${l.strength}` : ''}<Typography variant="caption" display="block" color="text.secondary">HSN {l.hsnCode}{gst ? ` · GST ${l.gstRate}%` : ''}{l.manualBatch ? ' · batch chosen by hand' : ''}</Typography></TableCell>
                  <TableCell>{l.batchNo}</TableCell>
                  <TableCell>{formatDate(l.expiryDate, 'MMM YYYY')}</TableCell>
                  <TableCell align="right">{formatQty(l.quantity)} {l.packUnitCode}</TableCell>
                  <TableCell align="right">{formatMoney(l.mrp)}</TableCell>
                  <TableCell align="right">{formatMoney(l.unitPrice)}</TableCell>
                  <TableCell align="right">{l.discountPercent > 0 ? `${l.discountPercent}%` : '-'}</TableCell>
                  {gst && <>
                    <TableCell align="right">{formatMoney(l.taxableAmount)}</TableCell>
                    <TableCell align="right">{formatMoney(l.cgstAmount + l.sgstAmount + l.igstAmount + l.cessAmount)}</TableCell>
                  </>}
                  <TableCell align="right">{formatMoney(l.lineTotal)}</TableCell>
                  <TableCell align="right">{l.returnedQuantity > 0 ? formatQty(l.returnedQuantity) : '-'}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
        <Stack direction={{ xs: 'column', md: 'row' }} justifyContent="space-between" spacing={2} alignItems="flex-start">
          <Stack spacing={0.5}>
            {(returns.data?.items ?? []).map((r) => (
              <Typography key={r.id} variant="body2">Credit note {r.creditNoteNo} · {formatDateTime(r.createdAt)} · {REFUND_LABEL[r.refundMode]} · {formatMoney(r.netAmount)}{r.reason ? ` · ${r.reason}` : ''}</Typography>
            ))}
          </Stack>
          <AmountSummary rows={gst
            ? [['Gross', inv.grossAmount], ['Discount', -inv.discountAmount], ['Taxable', inv.taxableAmount],
              ['CGST', inv.cgstAmount], ['SGST', inv.sgstAmount], ['IGST', inv.igstAmount], ['Cess', inv.cessAmount], ['Round off', inv.roundOff]]
            : [['Gross', inv.grossAmount], ['Discount', -inv.discountAmount], ['Round off', inv.roundOff]]}
            total={inv.netAmount} totalLabel="Bill amount" />
        </Stack>
      </Stack>
      {receiving && inv.customerId && <ReceiptDialog customer={{ id: inv.customerId, name: inv.customerName ?? '' }} onClose={() => setReceiving(false)} />}
    </>
  );
}

/** Take goods back against a bill: quantity per line and how the money goes back. */
export function SalesReturnFormPage() {
  const [params] = useSearchParams();
  const invoiceId = params.get('invoiceId') ?? '';
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [qty, setQty] = useState<Record<string, string>>({});
  const [refundMode, setRefundMode] = useState<RefundMode>('CASH');
  const [reference, setReference] = useState('');
  const [reason, setReason] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [confirming, setConfirming] = useState(false);
  const { data: inv, error, refetch } = useQuery({ queryKey: ['sales-invoice', invoiceId], queryFn: () => salesInvoiceApi.get(invoiceId), enabled: ctx.ready && !!invoiceId });
  const chosen = (inv?.lines ?? []).filter((l) => (qty[l.id] ?? '').trim() !== '' && Number(qty[l.id]) > 0);
  const estimate = chosen.reduce((a, l) => a + (l.lineTotal * Number(qty[l.id])) / l.quantity, 0);
  const save = useMutation({
    mutationFn: () => salesReturnApi.create({ invoiceId, refundMode, refundReference: reference.trim() || undefined, reason: reason.trim() || undefined,
      lines: chosen.map((l) => ({ invoiceLineId: l.id, quantity: Number(qty[l.id]) })) }),
    onSuccess: (r) => {
      enqueueSnackbar(`Credit note ${r.creditNoteNo}: ${REFUND_LABEL[r.refundMode]} ${formatMoney(r.netAmount)}`, { variant: 'success' });
      ['sales-invoice', 'sales-invoices', 'sales-returns', 'stock', 'batches', 'customer-ledger'].forEach((k) => queryClient.invalidateQueries({ queryKey: [k] }));
      navigate(`/sales/invoices/${invoiceId}`, { replace: true });
    },
    onError: (e) => {
      setConfirming(false);
      if (e instanceof ApiError) setErrors(Object.fromEntries(e.fieldErrors.map((f) => {
        const m = /^lines\.(\d+)\./.exec(f.field.replace(/\[(\d+)\]/g, '.$1'));
        return [m ? chosen[Number(m[1])]?.id ?? f.field : f.field, f.message];
      })));
    },
  });
  if (!invoiceId) return <Alert severity="info">Start a return from a bill.</Alert>;
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!inv) return <TableSkeleton />;
  if (ctx.store?.id !== inv.storeId) return <StoreRequiredHint action={`take back goods sold at ${inv.seller.storeName}`} />;
  const check = () => {
    const e: Record<string, string> = {};
    if (chosen.length === 0) e.lines = 'Enter the quantity to take back on at least one line';
    chosen.forEach((l) => {
      const v = Number(qty[l.id]);
      if (!Number.isInteger(v)) e[l.id] = 'Whole packs';
      else if (v > l.returnableQuantity) e[l.id] = `At most ${formatQty(l.returnableQuantity)}`;
    });
    if (refundMode === 'CREDIT_NOTE' && !inv.customerId) e.refundMode = 'A credit note needs a customer on the bill';
    setErrors(e);
    if (Object.keys(e).length === 0) setConfirming(true);
  };
  const modes: RefundMode[] = inv.customerId ? ['CASH', 'UPI', 'CARD', 'BANK_TRANSFER', 'CREDIT_NOTE'] : ['CASH', 'UPI', 'CARD', 'BANK_TRANSFER'];
  return (
    <>
      <PageHeader title={`Return items of ${inv.invoiceNo}`} subtitle={`${inv.customerName ?? 'Walk-in'} · ${formatDateTime(inv.createdAt)}`} />
      <Stack spacing={2}>
        {save.error && Object.keys(errors).length === 0 && <Alert severity="error">{errorMessage(save.error)}</Alert>}
        <TableContainer component={Paper} variant="outlined">
          <Table size="small" aria-label="Returnable items">
            <TableHead><TableRow>
              <TableCell>Item</TableCell><TableCell>Batch</TableCell><TableCell align="right">Sold</TableCell><TableCell align="right">Already returned</TableCell>
              <TableCell align="right">Amount</TableCell><TableCell sx={{ width: 140 }}>Take back</TableCell>
            </TableRow></TableHead>
            <TableBody>
              {inv.lines.map((l) => (
                <TableRow key={l.id}>
                  <TableCell>{l.productName}{l.strength ? ` ${l.strength}` : ''}</TableCell>
                  <TableCell>{l.batchNo}</TableCell>
                  <TableCell align="right">{formatQty(l.quantity)}</TableCell>
                  <TableCell align="right">{l.returnedQuantity ? formatQty(l.returnedQuantity) : '-'}</TableCell>
                  <TableCell align="right">{formatMoney(l.lineTotal)}</TableCell>
                  <TableCell>
                    <TextField size="small" value={qty[l.id] ?? ''} disabled={l.returnableQuantity <= 0} error={!!errors[l.id]} helperText={errors[l.id]}
                      onChange={(e) => setQty((q) => ({ ...q, [l.id]: e.target.value.replace(/\D/g, '') }))}
                      slotProps={{ htmlInput: { inputMode: 'numeric', 'aria-label': `Take back ${l.productName} ${l.batchNo}` } }} />
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
        {errors.lines && <Typography color="error" variant="body2">{errors.lines}</Typography>}
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, sm: 4 }}>
            <TextField select fullWidth size="small" label="Refund as" value={refundMode} error={!!errors.refundMode} helperText={errors.refundMode}
              onChange={(e) => setRefundMode(e.target.value as RefundMode)}>
              {modes.map((m) => <MenuItem key={m} value={m}>{REFUND_LABEL[m]}</MenuItem>)}
            </TextField>
          </Grid>
          {refundMode !== 'CASH' && refundMode !== 'CREDIT_NOTE' && (
            <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth size="small" label="Refund reference" value={reference} onChange={(e) => setReference(e.target.value)} /></Grid>
          )}
          <Grid size={{ xs: 12, sm: 4 }}><TextField fullWidth size="small" label="Reason" value={reason} onChange={(e) => setReason(e.target.value)} /></Grid>
        </Grid>
        <Box><Typography variant="body2">About {formatMoney(estimate)} goes back to the customer (final amount after rounding on the credit note).</Typography></Box>
        <Stack direction="row" spacing={1} justifyContent="flex-end">
          <Button onClick={() => navigate(`/sales/invoices/${inv.id}`)} disabled={save.isPending}>Cancel</Button>
          <Button variant="contained" onClick={check} disabled={save.isPending}>Take back</Button>
        </Stack>
      </Stack>
      {confirming && (
        <ConfirmDialog open busy={save.isPending} title="Take back goods" confirmLabel="Post credit note"
          message={`The items go back into stock and about ${formatMoney(estimate)} is ${refundMode === 'CREDIT_NOTE' ? 'credited to the customer account' : `refunded by ${REFUND_LABEL[refundMode].toLowerCase()}`}. Credit notes can't be undone.`}
          onConfirm={() => save.mutate()} onClose={() => setConfirming(false)} />
      )}
    </>
  );
}

const PRINT_WIDTH: Record<string, string> = { THERMAL_58MM: '58mm', THERMAL_80MM: '80mm', A5: '148mm', A4: '210mm' };

/** Printable bill in the store's format (thermal 58/80 mm, A5 or A4). */
export function SalesInvoicePrintPage() {
  const { invoiceId = '' } = useParams();
  const ctx = useBusinessContext();
  const [format, setFormat] = useState<string | null>(null);
  const { data: inv, error, refetch } = useQuery({ queryKey: ['sales-invoice', invoiceId], queryFn: () => salesInvoiceApi.get(invoiceId), enabled: ctx.ready });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!inv) return <TableSkeleton />;
  const f = format ?? inv.printFormat;
  return (
    <>
      <Stack direction="row" spacing={1} className="no-print" sx={{ mb: 2 }}>
        <TextField select size="small" label="Format" value={f} onChange={(e) => setFormat(e.target.value)} sx={{ minWidth: 160 }}>
          {Object.keys(PRINT_WIDTH).map((k) => <MenuItem key={k} value={k}>{k.replace('_', ' ').replace('MM', ' mm')}</MenuItem>)}
        </TextField>
        <Button variant="contained" onClick={() => window.print()}>Print</Button>
      </Stack>
      <style>{`@media print { body * { visibility: hidden; } .print-area, .print-area * { visibility: visible; }
        .print-area { position: absolute; left: 0; top: 0; } .no-print { display: none; } @page { margin: 4mm; } }`}</style>
      <InvoicePrint invoice={inv} format={f} />
    </>
  );
}

export function InvoicePrint({ invoice: inv, format }: { invoice: SalesInvoice; format: string }) {
  const thermal = format.startsWith('THERMAL');
  const small = format === 'THERMAL_58MM';
  const intra = inv.taxMode === 'INTRA';
  const gst = chargesGst(inv.gstScheme);
  const cell = { padding: thermal ? '1px 2px' : '3px 6px', fontSize: small ? 10 : thermal ? 11 : 12, borderBottom: '1px dashed #999' };
  return (
    <Box className="print-area" data-testid="invoice-print" data-format={format}
      sx={{ width: PRINT_WIDTH[format] ?? '80mm', bgcolor: '#fff', color: '#000', p: thermal ? 1 : 3, fontFamily: thermal ? 'monospace' : 'inherit', border: '1px solid #ddd' }}>
      <Box sx={{ textAlign: 'center' }}>
        <Typography fontWeight={700} fontSize={thermal ? 14 : 18}>{inv.seller.legalName ?? inv.seller.storeName}</Typography>
        <Typography fontSize={cell.fontSize}>{inv.seller.storeName}{inv.seller.address ? `, ${inv.seller.address}` : ''}</Typography>
        {inv.seller.gstin && <Typography fontSize={cell.fontSize}>GSTIN {inv.seller.gstin}</Typography>}
        {inv.seller.drugLicenseNo && <Typography fontSize={cell.fontSize}>DL {inv.seller.drugLicenseNo}</Typography>}
        {inv.seller.phone && <Typography fontSize={cell.fontSize}>Ph {inv.seller.phone}</Typography>}
        <Typography fontWeight={700} fontSize={cell.fontSize} sx={{ mt: 0.5 }}>{billTitle(inv.gstScheme).toUpperCase()}</Typography>
      </Box>
      <Typography fontSize={cell.fontSize}>Bill {inv.invoiceNo} · {formatDateTime(inv.createdAt, 'DD-MM-YYYY HH:mm')}</Typography>
      <Typography fontSize={cell.fontSize}>{inv.customerName ?? 'Walk-in customer'}{inv.customerMobile ? ` · ${inv.customerMobile}` : ''}{inv.customerGstin ? ` · GSTIN ${inv.customerGstin}` : ''}</Typography>
      <table style={{ width: '100%', borderCollapse: 'collapse', marginTop: 4 }}>
        <thead>
          <tr>
            <th style={{ ...cell, textAlign: 'left' }}>Item</th>
            {!thermal && <><th style={{ ...cell, textAlign: 'left' }}>HSN</th><th style={{ ...cell, textAlign: 'left' }}>Batch</th><th style={{ ...cell, textAlign: 'left' }}>Exp</th></>}
            <th style={{ ...cell, textAlign: 'right' }}>Qty</th>
            {!small && <th style={{ ...cell, textAlign: 'right' }}>MRP</th>}
            <th style={{ ...cell, textAlign: 'right' }}>Amt</th>
          </tr>
        </thead>
        <tbody>
          {inv.lines.map((l) => (
            <tr key={l.id}>
              <td style={cell}>{l.productName}{l.strength ? ` ${l.strength}` : ''}{thermal ? <><br />B:{l.batchNo} E:{formatDate(l.expiryDate, 'MM/YY')}</> : ''}{l.discountPercent > 0 ? ` (-${l.discountPercent}%)` : ''}</td>
              {!thermal && <><td style={cell}>{l.hsnCode}</td><td style={cell}>{l.batchNo}</td><td style={cell}>{formatDate(l.expiryDate, 'MM/YY')}</td></>}
              <td style={{ ...cell, textAlign: 'right' }}>{formatQty(l.quantity)}</td>
              {!small && <td style={{ ...cell, textAlign: 'right' }}>{l.mrp.toFixed(2)}</td>}
              <td style={{ ...cell, textAlign: 'right' }}>{l.lineTotal.toFixed(2)}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <Box sx={{ mt: 1 }}>
        {inv.discountAmount > 0 && <PrintRow size={cell.fontSize} label="Discount" value={`-${inv.discountAmount.toFixed(2)}`} />}
        {inv.roundOff !== 0 && <PrintRow size={cell.fontSize} label="Round off" value={inv.roundOff.toFixed(2)} />}
        <PrintRow size={cell.fontSize + 3} label="TOTAL" value={`₹${inv.netAmount.toFixed(2)}`} bold />
        {inv.payments.map((p) => <PrintRow key={p.mode} size={cell.fontSize} label={TENDER_LABEL[p.mode]} value={p.amount.toFixed(2)} />)}
      </Box>
      {inv.gstScheme === 'COMPOSITION' && (
        <Typography fontSize={cell.fontSize} fontWeight={700} sx={{ mt: 1, textAlign: 'center' }}>{COMPOSITION_DECLARATION}</Typography>
      )}
      {gst && <table style={{ width: '100%', borderCollapse: 'collapse', marginTop: 6 }}>
        <thead><tr>
          <th style={{ ...cell, textAlign: 'left' }}>{thermal ? 'GST%' : 'HSN / GST%'}</th>
          <th style={{ ...cell, textAlign: 'right' }}>Taxable</th>
          {intra ? <><th style={{ ...cell, textAlign: 'right' }}>CGST</th><th style={{ ...cell, textAlign: 'right' }}>SGST</th></> : <th style={{ ...cell, textAlign: 'right' }}>IGST</th>}
        </tr></thead>
        <tbody>
          {inv.taxSummary.map((t) => (
            <tr key={`${t.hsnCode}-${t.gstRate}`}>
              <td style={cell}>{thermal ? `${t.gstRate}%` : `${t.hsnCode} / ${t.gstRate}%`}</td>
              <td style={{ ...cell, textAlign: 'right' }}>{t.taxable.toFixed(2)}</td>
              {intra ? <><td style={{ ...cell, textAlign: 'right' }}>{t.cgst.toFixed(2)}</td><td style={{ ...cell, textAlign: 'right' }}>{t.sgst.toFixed(2)}</td></>
                : <td style={{ ...cell, textAlign: 'right' }}>{t.igst.toFixed(2)}</td>}
            </tr>
          ))}
        </tbody>
      </table>}
      <Typography fontSize={cell.fontSize} sx={{ mt: 1, textAlign: 'center' }}>
        {gst && inv.pricingMode === 'TAX_INCLUSIVE' ? 'Prices include GST. ' : ''}Billed by {inv.createdByName ?? '-'}. Thank you, get well soon.
      </Typography>
    </Box>
  );
}

/** Declaration a composition dealer must print on every bill of supply. */
export const COMPOSITION_DECLARATION = 'Composition taxable person, not eligible to collect tax on supplies';

/** Only REGULAR stores charge GST; composition and unregistered stores bill without tax. */
export function chargesGst(scheme: string | null | undefined): boolean {
  return !scheme || scheme === 'REGULAR';
}

/** Document title by the store's GST scheme at the time of billing. */
export function billTitle(scheme: string | null | undefined): string {
  return scheme === 'COMPOSITION' ? 'Bill of supply' : scheme === 'UNREGISTERED' ? 'Cash memo' : 'Tax invoice';
}

function PrintRow({ label, value, size, bold }: { label: string; value: string; size: number; bold?: boolean }) {
  return (
    <Stack direction="row" justifyContent="space-between">
      <Typography fontSize={size} fontWeight={bold ? 700 : 400}>{label}</Typography>
      <Typography fontSize={size} fontWeight={bold ? 700 : 400}>{value}</Typography>
    </Stack>
  );
}
