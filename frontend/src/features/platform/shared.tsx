import { Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, Stack, TextField } from '@mui/material';
import dayjs from 'dayjs';
import { useState } from 'react';
import type { Control, FieldValues, Path } from 'react-hook-form';
import { FormSelect, FormSwitch, FormTextField } from '@/components/forms/FormFields';
import { PAYMENT_METHODS } from '@/validations/schemas';
import type { PaymentInput } from '@/types/api';

export const todayIso = () => dayjs().format('YYYY-MM-DD');

export function formatMoney(amount: number | null | undefined, currency = 'INR'): string {
  if (amount == null) return '-';
  return new Intl.NumberFormat('en-IN', { style: 'currency', currency, maximumFractionDigits: 2 }).format(amount);
}

/** A period's last day (periods end at the start of the following day). */
export function periodLastDay(endsAt: string | null): string {
  return endsAt ? dayjs(endsAt).subtract(1, 'second').format('DD MMM YYYY') : 'Open-ended';
}

export function limitLabel(value: number | null | undefined): string {
  return value == null ? 'Unlimited' : String(value);
}

interface PaymentFormValues {
  recordPayment: boolean;
  amount?: string;
  paidOn?: string;
  method?: string;
  reference?: string;
}

/** Converts the optional payment form fields to the API payload. */
export function toPayment(v: PaymentFormValues): PaymentInput | undefined {
  if (!v.recordPayment) return undefined;
  return { amount: Number(v.amount), paidOn: v.paidOn!, method: v.method!, reference: v.reference?.trim() || undefined };
}

/** "Record a payment received" switch plus the payment fields (react-hook-form). */
export function PaymentFields<T extends FieldValues & PaymentFormValues>({ control, enabled }: { control: Control<T>; enabled: boolean }) {
  return (
    <Stack spacing={2}>
      <FormSwitch control={control} name={'recordPayment' as Path<T>} label="Record a payment received" />
      {enabled && (
        <>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <FormTextField control={control} name={'amount' as Path<T>} label="Amount (INR)" inputMode="decimal" fullWidth />
            <FormTextField control={control} name={'paidOn' as Path<T>} label="Paid on" type="date" fullWidth slotProps={{ inputLabel: { shrink: true } }} />
          </Stack>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            <FormSelect control={control} name={'method' as Path<T>} label="Method" options={PAYMENT_METHODS} fullWidth />
            <FormTextField control={control} name={'reference' as Path<T>} label="Reference (UTR, cheque no.)" fullWidth />
          </Stack>
        </>
      )}
    </Stack>
  );
}

/** Confirmation with an optional reason (recorded in the audit log). */
export function ReasonDialog({ open, title, message, confirmLabel, busy, onConfirm, onClose }: {
  open: boolean; title: string; message: string; confirmLabel: string; busy?: boolean;
  onConfirm: (reason: string) => void; onClose: () => void;
}) {
  const [reason, setReason] = useState('');
  return (
    <Dialog open={open} onClose={busy ? undefined : onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{title}</DialogTitle>
      <DialogContent>
        <Stack spacing={2}>
          <DialogContentText>{message}</DialogContentText>
          <TextField label="Reason (optional)" value={reason} onChange={(e) => setReason(e.target.value)} multiline minRows={2}
            inputProps={{ maxLength: 500 }} />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={busy}>Cancel</Button>
        <Button color="error" variant="contained" disabled={busy} onClick={() => onConfirm(reason.trim())}>{confirmLabel}</Button>
      </DialogActions>
    </Dialog>
  );
}
