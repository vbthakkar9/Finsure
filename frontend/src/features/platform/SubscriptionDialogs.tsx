import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Typography } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo } from 'react';
import { useSnackbar } from 'notistack';
import dayjs from 'dayjs';
import { z } from 'zod';
import { platformApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { FormSelect, FormSwitch, FormTextField } from '@/components/forms/FormFields';
import { paymentFields, refinePayment } from '@/validations/schemas';
import type { SubscriptionPeriod, SubscriptionLimits, TenantDetail } from '@/types/api';
import { PaymentFields, formatMoney, periodLastDay, toPayment, todayIso } from './shared';

function useTenantUpdate(tenantId: string, message: string, onDone: () => void) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  return (updated: TenantDetail) => {
    queryClient.setQueryData(['platform-tenant', tenantId], updated);
    queryClient.invalidateQueries({ queryKey: ['platform-tenants'] });
    queryClient.invalidateQueries({ queryKey: ['platform-dashboard'] });
    enqueueSnackbar(message, { variant: 'success' });
    onDone();
  };
}

// ------------------------------------------------------------------ renew / change plan

const renewSchema = z.object({
  planId: z.string().min(1, 'Choose a plan'),
  followCurrent: z.boolean(),
  startDate: z.string().optional(),
  endDate: z.string().regex(/^\d{4}-\d{2}-\d{2}$/, 'Enter the last day'),
  notes: z.string().max(1000).optional(),
  ...paymentFields,
}).superRefine((d, ctx) => {
  if (!d.followCurrent && !/^\d{4}-\d{2}-\d{2}$/.test(d.startDate ?? '')) {
    ctx.addIssue({ code: 'custom', path: ['startDate'], message: 'Enter the first day' });
  }
  if (!d.followCurrent && d.startDate && d.endDate < d.startDate) {
    ctx.addIssue({ code: 'custom', path: ['endDate'], message: 'The last day must not be before the first day' });
  }
  refinePayment(d, ctx);
});
type RenewForm = z.infer<typeof renewSchema>;

/** Adds a subscription period (renewal or plan change), optionally with the payment received. */
export function RenewDialog({ tenant, onClose }: { tenant: TenantDetail; onClose: () => void }) {
  const plans = useQuery({ queryKey: ['platform-plans'], queryFn: platformApi.plans });
  const activePlans = useMemo(() => (plans.data ?? []).filter((p) => p.active), [plans.data]);
  const latest = tenant.periods.find((p) => p.status !== 'CANCELLED');
  const hasFuture = !!latest?.endsAt && dayjs(latest.endsAt).isAfter(dayjs());
  const defaultEnd = (hasFuture ? dayjs(latest!.endsAt) : dayjs()).add(1, 'year').subtract(1, 'day').format('YYYY-MM-DD');
  const { control, handleSubmit, watch, getValues, setValue } = useForm<RenewForm>({
    resolver: zodResolver(renewSchema),
    defaultValues: {
      planId: '', followCurrent: true, startDate: todayIso(), endDate: defaultEnd, notes: '',
      recordPayment: true, amount: '', paidOn: todayIso(), method: 'BANK_TRANSFER', reference: '',
    },
  });
  // Once plans are loaded, preselect the plan of the most recent period (also a cancelled one), if still active.
  useEffect(() => {
    if (!plans.data || getValues('planId')) return;
    const recent = tenant.periods[0]?.planId;
    const choice = activePlans.find((p) => p.id === recent) ?? activePlans[0];
    if (choice) setValue('planId', choice.id);
  }, [plans.data, activePlans, tenant.periods, getValues, setValue]);
  const followCurrent = watch('followCurrent');
  const plan = activePlans.find((p) => p.id === watch('planId'));
  const onDone = useTenantUpdate(tenant.id, 'Subscription renewed', onClose);
  const mutation = useMutation({
    mutationFn: (v: RenewForm) => platformApi.renew(tenant.id, {
      planId: v.planId, startDate: v.followCurrent ? null : v.startDate, endDate: v.endDate,
      notes: v.notes?.trim() || undefined, payment: toPayment(v),
    }),
    onSuccess: onDone,
  });
  const planChanged = !!plan && !!tenant.periods[0] && plan.id !== tenant.periods[0].planId;

  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <form noValidate onSubmit={handleSubmit((v) => mutation.mutate(v))}>
        <DialogTitle>Renew or change plan</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <FormSelect control={control} name="planId" label="Plan" required
              options={activePlans.map((p) => ({ value: p.id, label: `${p.name} · ${formatMoney(p.price, p.currencyCode)} ${p.billingPeriod.toLowerCase()}` }))} />
            <FormSwitch control={control} name="followCurrent"
              label={hasFuture ? `Start when the current period ends (${periodLastDay(latest!.endsAt)})` : 'Start now'} />
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              {!followCurrent && <FormTextField control={control} name="startDate" label="First day" type="date" fullWidth slotProps={{ inputLabel: { shrink: true } }} />}
              <FormTextField control={control} name="endDate" label="Last day" type="date" fullWidth slotProps={{ inputLabel: { shrink: true } }} />
            </Stack>
            {planChanged && (
              <Typography variant="caption" color="text.secondary">
                Changing the plan switches off modules that the new plan does not include, for all of the tenant's organizations. Their data is kept.
              </Typography>
            )}
            <PaymentFields control={control} enabled={watch('recordPayment')} />
            <FormTextField control={control} name="notes" label="Notes (optional)" multiline minRows={2} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Save period</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}

// ------------------------------------------------------------------ payment

const paymentSchema = z.object({ ...paymentFields }).superRefine((d, ctx) => refinePayment(d, ctx));
type PaymentForm = z.infer<typeof paymentSchema>;

export function PaymentDialog({ tenantId, period, onClose }: { tenantId: string; period: SubscriptionPeriod; onClose: () => void }) {
  const { control, handleSubmit } = useForm<PaymentForm>({
    resolver: zodResolver(paymentSchema),
    defaultValues: { recordPayment: true, amount: '', paidOn: todayIso(), method: 'BANK_TRANSFER', reference: '' },
  });
  const onDone = useTenantUpdate(tenantId, 'Payment recorded', onClose);
  const mutation = useMutation({ mutationFn: (v: PaymentForm) => platformApi.recordPayment(tenantId, period.id, toPayment(v)!), onSuccess: onDone });
  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <form noValidate onSubmit={handleSubmit((v) => mutation.mutate(v))}>
        <DialogTitle>Record payment</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            <Typography variant="body2" color="text.secondary">
              For the {period.planName} period ending {periodLastDay(period.endsAt)}. Recorded payments cannot be edited or deleted.
            </Typography>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <PaymentFields control={control} enabled />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Record payment</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}

// ------------------------------------------------------------------ limits

const limitField = z.string().trim().regex(/^$|^[1-9][0-9]{0,6}$/, 'A whole number from 1, or empty');
const limitsSchema = z.object({
  maxOrganizations: limitField, maxCompanies: limitField, maxStores: limitField, maxUsers: limitField, storageLimitMb: limitField,
});
type LimitsForm = z.infer<typeof limitsSchema>;
const LIMIT_FIELDS: { name: keyof LimitsForm; label: string }[] = [
  { name: 'maxOrganizations', label: 'Organizations' }, { name: 'maxCompanies', label: 'Companies' },
  { name: 'maxStores', label: 'Stores' }, { name: 'maxUsers', label: 'Users' }, { name: 'storageLimitMb', label: 'Storage (MB)' },
];

/** Per-tenant overrides on the current period. Empty = the plan value applies. */
export function LimitsDialog({ tenantId, period, onClose }: { tenantId: string; period: SubscriptionPeriod; onClose: () => void }) {
  const toText = (v: number | null) => (v == null ? '' : String(v));
  const { control, handleSubmit } = useForm<LimitsForm>({
    resolver: zodResolver(limitsSchema),
    defaultValues: {
      maxOrganizations: toText(period.overrides.maxOrganizations), maxCompanies: toText(period.overrides.maxCompanies),
      maxStores: toText(period.overrides.maxStores), maxUsers: toText(period.overrides.maxUsers),
      storageLimitMb: toText(period.overrides.storageLimitMb),
    },
  });
  const onDone = useTenantUpdate(tenantId, 'Limits updated', onClose);
  const mutation = useMutation({
    mutationFn: (v: LimitsForm) => {
      const n = (s: string) => (s.trim() ? Number(s) : null);
      const limits: SubscriptionLimits = {
        maxOrganizations: n(v.maxOrganizations), maxCompanies: n(v.maxCompanies), maxStores: n(v.maxStores),
        maxUsers: n(v.maxUsers), storageLimitMb: n(v.storageLimitMb),
      };
      return platformApi.setLimits(tenantId, limits);
    },
    onSuccess: onDone,
  });
  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <form noValidate onSubmit={handleSubmit((v) => mutation.mutate(v))}>
        <DialogTitle>Limits for this tenant</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            <Typography variant="body2" color="text.secondary">
              Overrides apply to the current {period.planName} period. Leave a field empty to use the plan's value.
            </Typography>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            {LIMIT_FIELDS.map((f) => (
              <FormTextField key={f.name} control={control} name={f.name} label={f.label} inputMode="numeric"
                helperText={period.overrides[f.name] == null ? `Plan: ${period.limits[f.name] ?? 'unlimited'}` : 'Override in use. Empty = plan value'} />
            ))}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Save limits</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
