import { Alert, Box, Button, Card, CardContent, CardHeader, Stack } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
import { useSnackbar } from 'notistack';
import { z } from 'zod';
import { profileSettingsApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { FormTextField, StateSelect } from '@/components/forms/FormFields';
import type { CompanySettings } from '@/types/api';

const schema = z.object({
  email: z.string().trim().email('Enter a valid email').or(z.literal('')),
  phone: z.string().max(20),
  addressLine1: z.string().max(200),
  addressLine2: z.string().max(200),
  city: z.string().max(100),
  stateCode: z.string(),
  pincode: z.string().regex(/^$|^[1-9][0-9]{5}$/, 'Enter a 6-digit PIN code'),
  invoiceTerms: z.string().max(2000),
});
type ProfileForm = z.infer<typeof schema>;

function toForm(s?: CompanySettings): ProfileForm {
  return {
    email: s?.email ?? '', phone: s?.phone ?? '', addressLine1: s?.addressLine1 ?? '', addressLine2: s?.addressLine2 ?? '',
    city: s?.city ?? '', stateCode: s?.stateCode ?? '', pincode: s?.pincode ?? '', invoiceTerms: s?.invoiceTerms ?? '',
  };
}

const orNull = (v: string) => (v.trim() ? v.trim() : null);

/** Registered address, contact and invoice terms of a company (printed on invoices, not inherited). */
export function CompanyProfileCard({ companyId }: { companyId: string }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['company-settings', companyId], queryFn: () => profileSettingsApi.company(companyId),
  });
  const { control, handleSubmit, reset, formState } = useForm<ProfileForm>({ resolver: zodResolver(schema), defaultValues: toForm() });
  useEffect(() => { if (data) reset(toForm(data)); }, [data, reset]);
  const mutation = useMutation({
    mutationFn: (v: ProfileForm) => profileSettingsApi.updateCompany(companyId, {
      email: orNull(v.email), phone: orNull(v.phone), addressLine1: orNull(v.addressLine1), addressLine2: orNull(v.addressLine2),
      city: orNull(v.city), stateCode: orNull(v.stateCode), pincode: orNull(v.pincode), invoiceTerms: orNull(v.invoiceTerms),
      version: data!.version,
    }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['company-settings', companyId], updated);
      enqueueSnackbar('Company profile saved', { variant: 'success' });
    },
  });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending) return <TableSkeleton rows={3} />;
  return (
    <Card>
      <CardHeader title="Registered address and invoice terms" titleTypographyProps={{ variant: 'h6' }}
        subheader="Printed on this company's invoices. These details belong to the company and are not inherited." />
      <CardContent>
        <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
          <Stack spacing={2} sx={{ maxWidth: 720 }}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="email" label="Email" fullWidth />
              <FormTextField control={control} name="phone" label="Phone" fullWidth />
            </Stack>
            <FormTextField control={control} name="addressLine1" label="Address line 1" />
            <FormTextField control={control} name="addressLine2" label="Address line 2" />
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="city" label="City" />
              <StateSelect control={control} name="stateCode" label="State" />
              <FormTextField control={control} name="pincode" label="PIN code" />
            </Stack>
            <FormTextField control={control} name="invoiceTerms" label="Invoice terms" multiline minRows={3} />
            <Box><Button type="submit" variant="contained" disabled={!formState.isDirty || mutation.isPending}>Save</Button></Box>
          </Stack>
        </form>
      </CardContent>
    </Card>
  );
}
