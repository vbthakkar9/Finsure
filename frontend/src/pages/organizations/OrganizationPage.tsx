import { Alert, Box, Button, Card, CardContent, CardHeader, Stack } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
import { useSnackbar } from 'notistack';
import { organizationApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { FormSelect, FormTextField, StateSelect } from '@/components/forms/FormFields';
import { ModulesCard } from '@/features/configuration/ModulesCard';
import { BUSINESS_TYPES, organizationSchema, type OrganizationForm } from '@/validations/schemas';
import type { Organization } from '@/types/api';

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

/** The organization is the business: profile, legal identity (PAN), invoice terms and modules. GSTINs belong to stores. */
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
      <PageHeader title="Organization" subtitle="Your business: profile, legal details and modules. GSTINs are set on each store." />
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
                    helperText="PAN of the organization" />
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
        <ModulesCard orgId={orgId} canManage={can('MODULE_MANAGE')} />
      </Stack>
    </>
  );
}
