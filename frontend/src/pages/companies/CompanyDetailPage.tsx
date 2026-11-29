import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, MenuItem, Stack, Switch, TextField } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { z } from 'zod';
import { companyApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { DataTable } from '@/components/tables/DataTable';
import { FormSelect, FormTextField } from '@/components/forms/FormFields';
import { BUSINESS_TYPES, compact, companySchema, gstinField, type CompanyForm } from '@/validations/schemas';
import { stateName } from '@/utils/indianStates';
import { CompanyProfileCard } from '@/features/companies/CompanyProfileCard';
import type { Company, GstRegistration } from '@/types/api';

export function CompanyDetailPage() {
  const { companyId = '' } = useParams();
  const { data, isPending, error, refetch } = useQuery({ queryKey: ['company', companyId], queryFn: () => companyApi.get(companyId) });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending || !data) return <TableSkeleton />;
  return (
    <>
      <PageHeader title={data.name} subtitle={data.pan ? `PAN ${data.pan}` : 'PAN not set'} actions={<StatusChip status={data.status} />} />
      <Stack spacing={3}>
        <CompanyEditCard company={data} />
        <CompanyProfileCard companyId={data.id} />
        <GstRegistrationsCard company={data} />
      </Stack>
    </>
  );
}

function CompanyEditCard({ company }: { company: Company }) {
  const queryClient = useQueryClient();
  const ctx = useBusinessContext();
  const { enqueueSnackbar } = useSnackbar();
  const [status, setStatus] = useState(company.status);
  const defaults = (): CompanyForm => ({
    name: company.name, legalName: company.legalName ?? '', pan: company.pan ?? '',
    businessType: company.businessType as CompanyForm['businessType'], gstin: '',
  });
  const { control, handleSubmit, reset, formState } = useForm<CompanyForm>({ resolver: zodResolver(companySchema), defaultValues: defaults() });
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useEffect(() => { reset(defaults()); setStatus(company.status); }, [company]);

  const mutation = useMutation({
    mutationFn: (v: CompanyForm) => companyApi.update(company.id, {
      name: v.name, legalName: v.legalName || null, pan: v.pan || null, businessType: v.businessType, status, version: company.version,
    }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['company', company.id], updated);
      queryClient.invalidateQueries({ queryKey: ['companies'] });
      ctx.refresh();
      enqueueSnackbar('Company updated', { variant: 'success' });
    },
  });

  return (
    <Card>
      <CardHeader title="Company details" titleTypographyProps={{ variant: 'h6' }} />
      <CardContent>
        <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
          <Stack spacing={2} sx={{ maxWidth: 720 }}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <FormTextField control={control} name="name" label="Company name" required />
            <FormTextField control={control} name="legalName" label="Legal name" />
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="pan" label="PAN" />
              <FormSelect control={control} name="businessType" label="Business type" options={BUSINESS_TYPES} />
              <TextField select label="Status" value={status} onChange={(e) => setStatus(e.target.value)}>
                <MenuItem value="ACTIVE">Active</MenuItem>
                <MenuItem value="INACTIVE">Inactive</MenuItem>
              </TextField>
            </Stack>
            <Box>
              <Button type="submit" variant="contained" disabled={mutation.isPending || (!formState.isDirty && status === company.status)}>Save changes</Button>
            </Box>
          </Stack>
        </form>
      </CardContent>
    </Card>
  );
}

const gstSchema = z.object({
  gstin: gstinField.refine((v) => !!v, 'GSTIN is required'),
  tradeName: z.string().max(200).optional(),
  registrationType: z.enum(['REGULAR', 'COMPOSITION']),
});

function GstRegistrationsCard({ company }: { company: Company }) {
  const [open, setOpen] = useState(false);
  const { data, isPending, error } = useQuery({ queryKey: ['gst', company.id], queryFn: () => companyApi.gstRegistrations(company.id) });
  return (
    <Card>
      <CardHeader title="GST registrations" titleTypographyProps={{ variant: 'h6' }}
        subheader="Each registration is kept independent. Stores are linked to one registration."
        action={<Button startIcon={<AddIcon />} onClick={() => setOpen(true)}>Add GSTIN</Button>} />
      <CardContent>
        {error ? <ErrorState error={error} /> : isPending ? <TableSkeleton rows={2} /> : (
          <DataTable<GstRegistration> rows={data ?? []} rowKey={(g) => g.id} emptyMessage="No GST registrations yet"
            columns={[
              { key: 'gstin', header: 'GSTIN', value: (g) => g.gstin,
                render: (g) => <>{g.gstin}{g.primary && <Chip size="small" label="Primary" color="secondary" sx={{ ml: 1 }} />}</> },
              { key: 'state', header: 'State', value: (g) => stateName(g.stateCode), render: (g) => stateName(g.stateCode) },
              { key: 'type', header: 'Type', value: (g) => g.registrationType, render: (g) => (g.registrationType === 'COMPOSITION' ? 'Composition' : 'Regular') },
              { key: 'trade', header: 'Trade name', value: (g) => g.tradeName ?? '', render: (g) => g.tradeName ?? '-' },
              { key: 'status', header: 'Status', value: (g) => g.status, render: (g) => <StatusChip status={g.status} /> },
            ]} />
        )}
      </CardContent>
      {open && <AddGstDialog companyId={company.id} onClose={() => setOpen(false)} />}
    </Card>
  );
}

function AddGstDialog({ companyId, onClose }: { companyId: string; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [primary, setPrimary] = useState(false);
  const { control, handleSubmit } = useForm<z.infer<typeof gstSchema>>({
    resolver: zodResolver(gstSchema), defaultValues: { gstin: '', tradeName: '', registrationType: 'REGULAR' },
  });
  const mutation = useMutation({
    mutationFn: (v: z.infer<typeof gstSchema>) => companyApi.addGstRegistration(companyId, { ...compact(v), gstin: v.gstin!, primary }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['gst', companyId] });
      queryClient.invalidateQueries({ queryKey: ['dashboard'] });
      queryClient.invalidateQueries({ queryKey: ['onboarding-status'] });
      enqueueSnackbar('GST registration added', { variant: 'success' });
      onClose();
    },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
        <DialogTitle>Add GST registration</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <FormTextField control={control} name="gstin" label="GSTIN" required autoFocus inputProps={{ style: { textTransform: 'uppercase' } }} />
            <FormTextField control={control} name="tradeName" label="Trade name" />
            <FormSelect control={control} name="registrationType" label="Registration type"
              options={[{ value: 'REGULAR', label: 'Regular' }, { value: 'COMPOSITION', label: 'Composition' }]} />
            <FormControlLabel control={<Switch checked={primary} onChange={(e) => setPrimary(e.target.checked)} />} label="Make primary registration" />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Add</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
