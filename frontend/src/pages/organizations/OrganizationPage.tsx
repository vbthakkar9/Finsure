import {
  Alert, Box, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Stack,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useSnackbar } from 'notistack';
import { organizationApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { DataTable } from '@/components/tables/DataTable';
import { FormSelect, FormSwitch, FormTextField, StateSelect } from '@/components/forms/FormFields';
import { ModulesCard } from '@/features/configuration/ModulesCard';
import {
  BUSINESS_TYPES, compact, gstRegistrationSchema, organizationSchema, type GstRegistrationForm, type OrganizationForm,
} from '@/validations/schemas';
import { stateName } from '@/utils/indianStates';
import type { GstRegistration, Organization } from '@/types/api';

function toForm(o: Organization): OrganizationForm {
  return {
    name: o.name ?? '', legalName: o.legalName ?? '', pan: o.pan ?? '',
    businessType: (o.businessType ?? 'PROPRIETORSHIP') as OrganizationForm['businessType'],
    email: o.email ?? '', phone: o.phone ?? '', website: o.website ?? '',
    addressLine1: o.addressLine1 ?? '', addressLine2: o.addressLine2 ?? '', city: o.city ?? '', stateCode: o.stateCode ?? '',
    pincode: o.pincode ?? '', invoiceTerms: o.invoiceTerms ?? '',
  };
}

const blank = (v: string | undefined) => (v && v.trim() ? v.trim() : null);

/** The organization is the business: profile, legal identity (PAN), GST registrations, invoice terms and modules. */
export function OrganizationPage() {
  const ctx = useBusinessContext();
  const orgId = ctx.selection?.organizationId ?? '';
  const { can } = usePermissions();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const org = useQuery({ queryKey: ['organization', orgId], queryFn: () => organizationApi.get(orgId), enabled: !!orgId });
  const { control, handleSubmit, reset, formState } = useForm<OrganizationForm>({
    resolver: zodResolver(organizationSchema), defaultValues: toForm({} as Organization),
  });
  useEffect(() => { if (org.data) reset(toForm(org.data)); }, [org.data, reset]);
  const canManage = can('ORG_MANAGE');

  const mutation = useMutation({
    mutationFn: (v: OrganizationForm) => organizationApi.update(orgId, {
      name: v.name.trim(), legalName: blank(v.legalName), pan: blank(v.pan), businessType: v.businessType,
      email: blank(v.email), phone: blank(v.phone), website: blank(v.website),
      addressLine1: blank(v.addressLine1), addressLine2: blank(v.addressLine2), city: blank(v.city),
      stateCode: blank(v.stateCode), pincode: blank(v.pincode), invoiceTerms: blank(v.invoiceTerms),
      version: org.data!.version,
    }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['organization', orgId], updated);
      queryClient.invalidateQueries({ queryKey: ['onboarding-status'] });
      ctx.refresh();
      enqueueSnackbar('Organization updated', { variant: 'success' });
    },
  });

  if (org.error) return <ErrorState error={org.error} onRetry={org.refetch} />;
  if (org.isPending) return <TableSkeleton />;

  return (
    <>
      <PageHeader title="Organization" subtitle="Your business: profile, legal details, GST registrations and modules" />
      <Stack spacing={3}>
        <Card>
          <CardHeader title="Profile and legal details" titleTypographyProps={{ variant: 'h6' }} />
          <CardContent>
            <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
              <Stack spacing={2} sx={{ maxWidth: 760 }}>
                {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                  <FormTextField control={control} name="name" label="Business name" required disabled={!canManage} fullWidth />
                  <FormTextField control={control} name="legalName" label="Legal name" disabled={!canManage} fullWidth
                    helperText="As registered for PAN and GST" />
                </Stack>
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                  <FormTextField control={control} name="pan" label="PAN" disabled={!canManage} fullWidth
                    inputProps={{ style: { textTransform: 'uppercase' } }}
                    helperText="All GST registrations must belong to this PAN" />
                  <FormSelect control={control} name="businessType" label="Business type" options={BUSINESS_TYPES} disabled={!canManage} fullWidth />
                </Stack>
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                  <FormTextField control={control} name="email" label="Email" disabled={!canManage} fullWidth />
                  <FormTextField control={control} name="phone" label="Phone" disabled={!canManage} fullWidth />
                  <FormTextField control={control} name="website" label="Website" disabled={!canManage} fullWidth />
                </Stack>
                <FormTextField control={control} name="addressLine1" label="Registered address line 1" disabled={!canManage} />
                <FormTextField control={control} name="addressLine2" label="Address line 2" disabled={!canManage} />
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                  <FormTextField control={control} name="city" label="City" disabled={!canManage} fullWidth />
                  <StateSelect control={control} name="stateCode" label="State" disabled={!canManage} fullWidth />
                  <FormTextField control={control} name="pincode" label="PIN code" disabled={!canManage} fullWidth />
                </Stack>
                <FormTextField control={control} name="invoiceTerms" label="Invoice terms" multiline minRows={2} disabled={!canManage}
                  helperText="Printed at the bottom of invoices" />
                {canManage && (
                  <Box><Button type="submit" variant="contained" disabled={!formState.isDirty || mutation.isPending}>Save changes</Button></Box>
                )}
              </Stack>
            </form>
          </CardContent>
        </Card>
        <GstRegistrationsCard orgId={orgId} canManage={canManage} />
        <ModulesCard orgId={orgId} canManage={can('MODULE_MANAGE')} />
      </Stack>
    </>
  );
}

/** GSTINs of the organization: one per state, all under the organization's PAN. Each store uses the GSTIN of its state. */
export function GstRegistrationsCard({ orgId, canManage }: { orgId: string; canManage: boolean }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [open, setOpen] = useState(false);
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['gst', orgId], queryFn: () => organizationApi.gstRegistrations(orgId), enabled: !!orgId,
  });
  const makePrimary = useMutation({
    mutationFn: (g: GstRegistration) => organizationApi.makePrimary(orgId, g.id),
    onSuccess: (g) => {
      queryClient.invalidateQueries({ queryKey: ['gst', orgId] });
      enqueueSnackbar(`${g.gstin} is now the primary GSTIN`, { variant: 'success' });
    },
    onError: (e) => enqueueSnackbar(errorMessage(e), { variant: 'error' }),
  });

  return (
    <Card>
      <CardHeader title="GST registrations" titleTypographyProps={{ variant: 'h6' }}
        subheader="One GSTIN per state. A store uses the GSTIN of its state."
        action={canManage && <Button startIcon={<AddIcon />} onClick={() => setOpen(true)}>Add GSTIN</Button>} />
      <CardContent>
        {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton rows={2} /> : (
          <DataTable<GstRegistration> rows={data ?? []} rowKey={(g) => g.id} emptyMessage="No GST registrations yet"
            columns={[
              { key: 'gstin', header: 'GSTIN', value: (g) => g.gstin,
                render: (g) => <>{g.gstin}{g.primary && <Chip size="small" label="Primary" color="secondary" sx={{ ml: 1 }} />}</> },
              { key: 'state', header: 'State', value: (g) => stateName(g.stateCode), render: (g) => stateName(g.stateCode) },
              { key: 'type', header: 'Type', value: (g) => g.registrationType, render: (g) => (g.registrationType === 'COMPOSITION' ? 'Composition' : 'Regular') },
              { key: 'trade', header: 'Trade name', value: (g) => g.tradeName ?? '', render: (g) => g.tradeName ?? '-' },
              { key: 'stores', header: 'Stores', align: 'right', value: (g) => g.storesUsing, render: (g) => g.storesUsing },
              { key: 'status', header: 'Status', value: (g) => g.status, render: (g) => <StatusChip status={g.status} /> },
              {
                key: 'actions', header: '', align: 'right',
                render: (g) => canManage && !g.primary && g.status === 'ACTIVE' && (
                  <Button size="small" disabled={makePrimary.isPending} onClick={() => makePrimary.mutate(g)}>Make primary</Button>
                ),
              },
            ]} />
        )}
      </CardContent>
      {open && <AddGstDialog orgId={orgId} onClose={() => setOpen(false)} />}
    </Card>
  );
}

function AddGstDialog({ orgId, onClose }: { orgId: string; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { control, handleSubmit } = useForm<GstRegistrationForm>({
    resolver: zodResolver(gstRegistrationSchema), defaultValues: { gstin: '', tradeName: '', registrationType: 'REGULAR', primary: false },
  });
  const mutation = useMutation({
    mutationFn: (v: GstRegistrationForm) => organizationApi.addGstRegistration(orgId, { ...compact(v), gstin: v.gstin, primary: v.primary }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['gst', orgId] });
      queryClient.invalidateQueries({ queryKey: ['organization', orgId] });
      queryClient.invalidateQueries({ queryKey: ['dashboard'] });
      queryClient.invalidateQueries({ queryKey: ['onboarding-status'] });
      enqueueSnackbar('GST registration added', { variant: 'success' });
      onClose();
    },
  });
  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="xs" fullWidth>
      <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
        <DialogTitle>Add GST registration</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <FormTextField control={control} name="gstin" label="GSTIN" required autoFocus
              inputProps={{ style: { textTransform: 'uppercase' } }}
              helperText="The state comes from the first two digits" />
            <FormTextField control={control} name="tradeName" label="Trade name" />
            <FormSelect control={control} name="registrationType" label="Registration type"
              options={[{ value: 'REGULAR', label: 'Regular' }, { value: 'COMPOSITION', label: 'Composition' }]} />
            <FormSwitch control={control} name="primary" label="Make primary registration" />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Add</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
