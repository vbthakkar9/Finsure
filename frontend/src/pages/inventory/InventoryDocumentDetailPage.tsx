import {
  Alert, Button, Card, CardContent, Dialog, DialogActions, DialogContent, DialogTitle, Grid, Paper, Stack, Table,
  TableBody, TableCell, TableContainer, TableHead, TableRow, TextField, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { inventoryDocApi } from '@/api/inventory';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { DocStatusChip, InventoryTabs, LedgerTable } from '@/features/inventory/InventoryParts';
import { DOC_TYPE_LABEL, REASONS, countVariance, formatQty } from '@/features/inventory/documentRules';
import { formatDate, formatDateTime, formatMoney } from '@/utils/format';
import type { InventoryDoc } from '@/types/inventory';

type Action = 'submit' | 'approve' | 'cancel';

const CONFIRM: Record<Action, { title: string; label: string; message: (d: InventoryDoc) => string }> = {
  submit: {
    title: 'Submit document', label: 'Submit',
    message: (d) => (d.actions.needsApproval
      ? `${d.docNo} will be sent for approval. Stock changes when it is approved.`
      : `${d.docNo} will be posted now and stock will change. Posted documents can't be edited.`),
  },
  approve: {
    title: 'Approve and post', label: 'Approve',
    message: (d) => `${d.docNo} will be posted and stock will change. Posted documents can't be edited.`,
  },
  cancel: { title: 'Cancel document', label: 'Cancel document', message: (d) => `${d.docNo} will be cancelled. Stock doesn't change.` },
};

export function InventoryDocumentDetailPage() {
  const { docId = '' } = useParams();
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [confirm, setConfirm] = useState<Action | null>(null);
  const [rejecting, setRejecting] = useState(false);
  const [unsavedCounts, setUnsavedCounts] = useState(false);
  const { data: doc, error, refetch } = useQuery({
    queryKey: ['inventory-doc', docId],
    queryFn: () => inventoryDocApi.get(docId),
    enabled: ctx.ready,
  });
  const done = (saved: InventoryDoc, message: string) => {
    queryClient.setQueryData(['inventory-doc', saved.id], saved);
    queryClient.invalidateQueries({ queryKey: ['inventory-docs'] });
    queryClient.invalidateQueries({ queryKey: ['stock'] });
    queryClient.invalidateQueries({ queryKey: ['batches'] });
    queryClient.invalidateQueries({ queryKey: ['ledger'] });
    enqueueSnackbar(message, { variant: 'success' });
  };
  const action = useMutation({
    mutationFn: (a: Action) => inventoryDocApi[a](docId, doc!.version),
    onSuccess: (saved) => {
      setConfirm(null);
      done(saved, `${saved.docNo}: ${saved.status === 'POSTED' ? 'posted' : saved.status === 'PENDING_APPROVAL' ? 'sent for approval' : saved.status.toLowerCase()}`);
    },
  });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!doc) return <TableSkeleton />;
  const a = doc.actions;
  const isCount = doc.docType === 'COUNT';

  return (
    <>
      <PageHeader title={`${DOC_TYPE_LABEL[doc.docType]} ${doc.docNo}`}
        subtitle={`${doc.storeName}${doc.targetStoreName ? ` → ${doc.targetStoreName}` : ''} · ${formatDate(doc.docDate)}`}
        actions={
          <Stack direction="row" spacing={1} alignItems="center">
            <DocStatusChip status={doc.status} />
            {a.edit && !isCount && <Button variant="outlined" onClick={() => navigate(`/inventory/documents/${doc.id}/edit`)}>Edit</Button>}
            {a.cancel && <Button color="inherit" onClick={() => setConfirm('cancel')}>Cancel document</Button>}
            {a.reject && <Button color="error" variant="outlined" onClick={() => setRejecting(true)}>Reject</Button>}
            {a.approve && <Button variant="contained" onClick={() => setConfirm('approve')}>Approve</Button>}
            {a.submit && <Button variant="contained" disabled={unsavedCounts} onClick={() => setConfirm('submit')}>
              {a.needsApproval ? 'Submit for approval' : 'Submit and post'}</Button>}
          </Stack>
        } />
      <InventoryTabs />
      <Stack spacing={2}>
        {action.error && <Alert severity="error">{errorMessage(action.error)}</Alert>}
        {doc.status === 'PENDING_APPROVAL' && !a.approve && a.reject && (
          <Alert severity="info">You created or submitted this document, so another user must approve it.</Alert>
        )}
        {doc.status === 'REJECTED' && <Alert severity="error">Rejected by {doc.rejectedByName}: {doc.rejectionReason}</Alert>}
        <Summary doc={doc} />
        {isCount && doc.status === 'DRAFT' && a.edit
          ? <CountSheet doc={doc} onDirtyChange={setUnsavedCounts} onSaved={(saved) => done(saved, 'Counts saved')} />
          : <LinesTable doc={doc} />}
        {doc.status === 'POSTED' && (
          <Stack spacing={1}>
            <Typography variant="subtitle1" fontWeight={600}>Stock movements</Typography>
            <LedgerTable referenceId={doc.id} />
          </Stack>
        )}
      </Stack>
      {confirm && (
        <ConfirmDialog open title={CONFIRM[confirm].title} message={CONFIRM[confirm].message(doc)}
          confirmLabel={CONFIRM[confirm].label} destructive={confirm === 'cancel'} busy={action.isPending}
          onConfirm={() => action.mutate(confirm)} onClose={() => setConfirm(null)} />
      )}
      {rejecting && <RejectDialog doc={doc} onClose={() => setRejecting(false)} onDone={(saved) => { setRejecting(false); done(saved, `${saved.docNo} rejected`); }} />}
    </>
  );
}

function Summary({ doc }: { doc: InventoryDoc }) {
  const rows: [string, string][] = [
    ['Created', `${doc.createdByName ?? '-'} · ${formatDateTime(doc.createdAt)}`],
    ...(doc.submittedAt ? [['Submitted', `${doc.submittedByName ?? '-'} · ${formatDateTime(doc.submittedAt)}`] as [string, string]] : []),
    ...(doc.approvedAt ? [['Approved', `${doc.approvedByName ?? '-'} · ${formatDateTime(doc.approvedAt)}`] as [string, string]] : []),
    ...(doc.postedAt ? [['Posted', `${doc.postedByName ?? '-'} · ${formatDateTime(doc.postedAt)}`] as [string, string]] : []),
    ...(doc.cancelledAt ? [['Cancelled', `${doc.cancelledByName ?? '-'} · ${formatDateTime(doc.cancelledAt)}`] as [string, string]] : []),
  ];
  return (
    <Card variant="outlined">
      <CardContent>
        <Grid container spacing={2}>
          <Grid size={{ xs: 12, md: 6 }}>
            <Stack spacing={0.5}>
              <Row label="Reason" value={doc.reason ?? '-'} />
              <Row label="Remarks" value={doc.remarks ?? '-'} />
              {doc.countCategoryName && <Row label="Counted" value={doc.countCategoryName} />}
              {doc.status === 'DRAFT' && <Row label="Approval" value={doc.actions.needsApproval ? 'Required before posting' : 'Not required'} />}
            </Stack>
          </Grid>
          <Grid size={{ xs: 12, md: 6 }}>
            <Stack spacing={0.5}>{rows.map(([l, v]) => <Row key={l} label={l} value={v} />)}</Stack>
          </Grid>
        </Grid>
      </CardContent>
    </Card>
  );
}

function Row({ label, value }: { label: string; value: string }) {
  return (
    <Stack direction="row" spacing={2}>
      <Typography variant="body2" color="text.secondary" sx={{ width: 110, flexShrink: 0 }}>{label}</Typography>
      <Typography variant="body2">{value}</Typography>
    </Stack>
  );
}

function LinesTable({ doc }: { doc: InventoryDoc }) {
  const isCount = doc.docType === 'COUNT';
  const reasonLabel = (code: string | null) => REASONS.find((r) => r.value === code)?.label ?? '-';
  return (
    <TableContainer component={Paper} variant="outlined">
      <Table size="small" aria-label="Lines">
        <TableHead>
          <TableRow>
            <TableCell>#</TableCell>
            <TableCell>Product</TableCell>
            <TableCell>Batch</TableCell>
            <TableCell>Expiry</TableCell>
            {doc.docType === 'OPENING' && <><TableCell align="right">MRP</TableCell><TableCell align="right">Cost</TableCell></>}
            {isCount ? (
              <><TableCell align="right">System</TableCell><TableCell align="right">Counted</TableCell></>
            ) : <TableCell align="right">Quantity</TableCell>}
            {(doc.docType === 'ADJUSTMENT' || doc.docType === 'WRITE_OFF') && <TableCell>Reason</TableCell>}
            <TableCell>Remarks</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {doc.lines.map((l) => (
            <TableRow key={l.id}>
              <TableCell>{l.lineNo}</TableCell>
              <TableCell>{l.productName}{l.strength ? ` ${l.strength}` : ''}</TableCell>
              <TableCell>{l.batchNo}</TableCell>
              <TableCell>{formatDate(l.expiryDate, 'MMM YYYY')}</TableCell>
              {doc.docType === 'OPENING' && <><TableCell align="right">{formatMoney(l.mrp)}</TableCell><TableCell align="right">{formatMoney(l.costPrice)}</TableCell></>}
              {isCount ? (
                <><TableCell align="right">{formatQty(l.systemQuantity)}</TableCell><TableCell align="right">{l.countedQuantity == null ? 'Not counted' : formatQty(l.countedQuantity)}</TableCell></>
              ) : <TableCell align="right">{formatQty(l.quantity)} {l.packUnitCode}</TableCell>}
              {(doc.docType === 'ADJUSTMENT' || doc.docType === 'WRITE_OFF') && <TableCell>{reasonLabel(l.reasonCode)}</TableCell>}
              <TableCell>{l.remarks ?? '-'}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </TableContainer>
  );
}

/** Counted quantities of a draft stock count. Enter moves to the next line. */
export function CountSheet({ doc, onSaved, onDirtyChange }: {
  doc: InventoryDoc; onSaved: (doc: InventoryDoc) => void; onDirtyChange?: (dirty: boolean) => void;
}) {
  const initial = () => Object.fromEntries(doc.lines.map((l) => [l.id, l.countedQuantity == null ? '' : String(l.countedQuantity)]));
  const [counts, setCounts] = useState<Record<string, string>>(initial);
  const [lineErrors, setLineErrors] = useState<Record<string, string>>({});
  useEffect(() => { setCounts(initial()); }, [doc.version]); // eslint-disable-line react-hooks/exhaustive-deps
  const dirty = doc.lines.some((l) => counts[l.id] !== (l.countedQuantity == null ? '' : String(l.countedQuantity)));
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  const save = useMutation({
    mutationFn: () => inventoryDocApi.saveCounts(doc.id, doc.version,
      doc.lines.map((l) => ({ lineId: l.id, countedQuantity: counts[l.id].trim() === '' ? null : Number(counts[l.id]) }))),
    onSuccess: onSaved,
  });
  const submit = () => {
    const errors: Record<string, string> = {};
    doc.lines.forEach((l) => {
      const v = counts[l.id].trim();
      if (v === '') return;
      if (!/^\d+(\.\d{1,3})?$/.test(v)) errors[l.id] = 'Enter a quantity';
      else if (!l.allowLooseSale && !Number.isInteger(Number(v))) errors[l.id] = 'Whole packs';
    });
    setLineErrors(errors);
    if (Object.keys(errors).length === 0) save.mutate();
  };
  const counted = doc.lines.filter((l) => counts[l.id].trim() !== '').length;
  return (
    <Stack spacing={1}>
      {save.error && <Alert severity="error">{errorMessage(save.error)}</Alert>}
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Typography variant="subtitle1" fontWeight={600}>Count sheet · {counted} of {doc.lines.length} counted</Typography>
        <Button variant="outlined" onClick={submit} disabled={!dirty || save.isPending}>Save counts</Button>
      </Stack>
      <TableContainer component={Paper} variant="outlined">
        <Table size="small" aria-label="Count sheet">
          <TableHead>
            <TableRow>
              <TableCell>Product</TableCell>
              <TableCell>Batch</TableCell>
              <TableCell>Expiry</TableCell>
              <TableCell align="right">In system now</TableCell>
              <TableCell sx={{ width: 140 }}>Counted</TableCell>
              <TableCell align="right">Difference</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {doc.lines.map((l, i) => {
              const variance = countVariance(counts[l.id], l.currentQuantity);
              return (
                <TableRow key={l.id}>
                  <TableCell>{l.productName}{l.strength ? ` ${l.strength}` : ''}</TableCell>
                  <TableCell>{l.batchNo}</TableCell>
                  <TableCell>{formatDate(l.expiryDate, 'MMM YYYY')}</TableCell>
                  <TableCell align="right">{formatQty(l.currentQuantity)}</TableCell>
                  <TableCell>
                    <TextField size="small" value={counts[l.id]} error={!!lineErrors[l.id]} helperText={lineErrors[l.id]}
                      onChange={(e) => setCounts((c) => ({ ...c, [l.id]: e.target.value.replace(/[^0-9.]/g, '') }))}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter') {
                          e.preventDefault();
                          document.getElementById(`count-${i + 1}`)?.focus();
                        }
                      }}
                      slotProps={{ htmlInput: { id: `count-${i}`, inputMode: 'decimal', 'aria-label': `Counted ${l.productName} ${l.batchNo}` } }} />
                  </TableCell>
                  <TableCell align="right">
                    {variance == null ? '-' : (
                      <Typography variant="body2" fontWeight={600} color={variance < 0 ? 'error.main' : variance > 0 ? 'success.main' : 'text.secondary'}>
                        {variance > 0 ? '+' : ''}{formatQty(variance)}
                      </Typography>
                    )}
                  </TableCell>
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      </TableContainer>
      <Typography variant="caption" color="text.secondary">
        Leave a line empty to skip it. Differences are posted against the quantity in the system when the count is posted.
        {dirty ? ' Save the counts before submitting the count.' : ''}
      </Typography>
    </Stack>
  );
}

function RejectDialog({ doc, onClose, onDone }: { doc: InventoryDoc; onClose: () => void; onDone: (d: InventoryDoc) => void }) {
  const [reason, setReason] = useState('');
  const reject = useMutation({ mutationFn: () => inventoryDocApi.reject(doc.id, doc.version, reason.trim()), onSuccess: onDone });
  return (
    <Dialog open onClose={reject.isPending ? undefined : onClose} maxWidth="xs" fullWidth>
      <DialogTitle>Reject {doc.docNo}</DialogTitle>
      <DialogContent>
        {reject.error && <Alert severity="error" sx={{ mb: 2 }}>{errorMessage(reject.error)}</Alert>}
        <TextField autoFocus fullWidth multiline minRows={2} label="Reason" required value={reason}
          onChange={(e) => setReason(e.target.value)} slotProps={{ htmlInput: { maxLength: 500 } }} sx={{ mt: 1 }} />
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={reject.isPending}>Cancel</Button>
        <Button color="error" variant="contained" disabled={!reason.trim() || reject.isPending} onClick={() => reject.mutate()}>Reject</Button>
      </DialogActions>
    </Dialog>
  );
}
