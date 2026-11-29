import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, Divider, Stack, Typography } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useSnackbar } from 'notistack';
import dayjs from 'dayjs';
import { platformApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { FormSelect, FormTextField, StateSelect } from '@/components/forms/FormFields';
import { createTenantSchema, type CreateTenantForm } from '@/validations/schemas';
import type { TenantDetail } from '@/types/api';
import { PaymentFields, formatMoney, toPayment, todayIso } from './shared';

const blank = (v?: string) => (v && v.trim() ? v.trim() : undefined);

/**
 * New tenant: owner, business (organization with an optional first GSTIN, first store) and the first subscription
 * period. A new owner receives an email link to choose their password.
 */
export function CreateTenantDialog({ onClose, onCreated }: { onClose: () => void; onCreated: (t: TenantDetail) => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const plans = useQuery({ queryKey: ['platform-plans'], queryFn: platformApi.plans });
  const activePlans = (plans.data ?? []).filter((p) => p.active);
  const { control, handleSubmit, watch } = useForm<CreateTenantForm>({
    resolver: zodResolver(createTenantSchema),
    defaultValues: {
      businessName: '', ownerFullName: '', ownerEmail: '', ownerMobile: '', legalName: '', gstin: '', storeName: '', storeCity: '',
      storeStateCode: '', storePincode: '', drugLicenseNumber: '', planId: '', startDate: todayIso(),
      endDate: dayjs().add(1, 'year').subtract(1, 'day').format('YYYY-MM-DD'), notes: '',
      recordPayment: false, amount: '', paidOn: todayIso(), method: 'UPI', reference: '',
    },
  });
  const recordPayment = watch('recordPayment');
  const selectedPlan = activePlans.find((p) => p.id === watch('planId'));

  const mutation = useMutation({
    mutationFn: (v: CreateTenantForm) => platformApi.createTenant({
      businessName: v.businessName.trim(), ownerFullName: v.ownerFullName.trim(), ownerEmail: v.ownerEmail.trim(),
      ownerMobile: blank(v.ownerMobile), legalName: blank(v.legalName), gstin: blank(v.gstin), storeName: blank(v.storeName), storeCity: blank(v.storeCity),
      storeStateCode: blank(v.storeStateCode), storePincode: blank(v.storePincode), planId: v.planId,
      startDate: v.startDate, endDate: v.endDate, notes: blank(v.notes), payment: toPayment(v),
    }),
    onSuccess: (tenant) => {
      queryClient.invalidateQueries({ queryKey: ['platform-tenants'] });
      queryClient.invalidateQueries({ queryKey: ['platform-dashboard'] });
      const owner = tenant.organizations[0]?.owner;
      enqueueSnackbar(owner?.status === 'PENDING'
        ? `${tenant.name} created. ${owner.email} received a link to choose a password.`
        : `${tenant.name} created and linked to the existing account ${owner?.email ?? ''}.`, { variant: 'success' });
      onCreated(tenant);
    },
  });

  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="md" fullWidth>
      <form noValidate onSubmit={handleSubmit((v) => mutation.mutate(v))}>
        <DialogTitle>New tenant</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            {plans.isSuccess && activePlans.length === 0 && (
              <Alert severity="warning">There is no active plan yet. Create one under Plans first.</Alert>
            )}
            <Typography variant="subtitle2">Owner</Typography>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="ownerFullName" label="Owner's name" required fullWidth />
              <FormTextField control={control} name="ownerEmail" label="Owner's email" required fullWidth
                helperText="An existing Finsure account is linked; otherwise a set-password link is emailed" />
              <FormTextField control={control} name="ownerMobile" label="Mobile" fullWidth />
            </Stack>
            <Divider />
            <Typography variant="subtitle2">Business and first store</Typography>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="businessName" label="Business name" required fullWidth />
              <FormTextField control={control} name="legalName" label="Legal name (optional)" fullWidth
                helperText="As registered for GST and PAN" />
              <FormTextField control={control} name="gstin" label="GSTIN (optional)" fullWidth inputProps={{ style: { textTransform: 'uppercase' } }} />
            </Stack>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="storeName" label="First store name" placeholder="Main Store" fullWidth />
              <FormTextField control={control} name="storeCity" label="City" fullWidth />
              <StateSelect control={control} name="storeStateCode" label="State" fullWidth />
              <FormTextField control={control} name="storePincode" label="PIN code" fullWidth />
            </Stack>
            <Divider />
            <Typography variant="subtitle2">Subscription</Typography>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormSelect control={control} name="planId" label="Plan" required fullWidth
                options={activePlans.map((p) => ({ value: p.id, label: `${p.name} · ${formatMoney(p.price, p.currencyCode)} ${p.billingPeriod.toLowerCase()}` }))} />
              <FormTextField control={control} name="startDate" label="First day" type="date" fullWidth slotProps={{ inputLabel: { shrink: true } }} />
              <FormTextField control={control} name="endDate" label="Last day" type="date" fullWidth slotProps={{ inputLabel: { shrink: true } }} />
            </Stack>
            {selectedPlan && (
              <Typography variant="caption" color="text.secondary">
                Includes {selectedPlan.modules.join(', ')} · up to {selectedPlan.maxStores ?? 'unlimited'} stores and {selectedPlan.maxUsers ?? 'unlimited'} users.
                After the last day the tenant becomes read-only until renewed.
              </Typography>
            )}
            <PaymentFields control={control} enabled={recordPayment} />
            <FormTextField control={control} name="notes" label="Notes (optional)" multiline minRows={2} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending || activePlans.length === 0}>Create tenant</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
