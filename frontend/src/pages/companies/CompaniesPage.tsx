import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { companyApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { useFeatures } from '@/hooks/useFeatures';
import { PageHeader } from '@/components/common/PageHeader';
import { EmptyState, ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { DataTable } from '@/components/tables/DataTable';
import { FormSelect, FormTextField } from '@/components/forms/FormFields';
import { BUSINESS_TYPES, compact, companySchema, type CompanyForm } from '@/validations/schemas';
import { humanize } from '@/utils/format';
import type { Company } from '@/types/api';

export function CompaniesPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const { isOn } = useFeatures();
  const [open, setOpen] = useState(false);
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['companies', ctx.selection?.organizationId],
    queryFn: companyApi.list,
    enabled: ctx.ready,
  });

  // With "Multiple companies" off, only an organization without an active company may add one.
  const multiCompany = isOn('MULTI_COMPANY') || !(data ?? []).some((c) => c.status === 'ACTIVE');

  return (
    <>
      <PageHeader title="Companies" subtitle="Legal entities (PAN holders) with their GST registrations"
        actions={ctx.level === 'ORGANIZATION' && can('COMPANY_MANAGE') && multiCompany &&
          <Button variant="contained" startIcon={<AddIcon />} onClick={() => setOpen(true)}>Add company</Button>} />
      {ctx.level === 'ORGANIZATION' && can('COMPANY_MANAGE') && !multiCompany && (
        <Alert severity="info" sx={{ mb: 2 }}>Multiple companies are turned off for this organization. Turn them on in Organization, Modules and features.</Alert>
      )}
      {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton /> : data!.length === 0 ? (
        <EmptyState title="No companies" description="Companies you manage appear here." />
      ) : (
        <DataTable<Company>
          rows={data!}
          rowKey={(c) => c.id}
          onRowClick={(c) => navigate(`/companies/${c.id}`)}
          columns={[
            { key: 'name', header: 'Company', value: (c) => c.name, render: (c) => <Typography variant="body2" fontWeight={600}>{c.name}</Typography> },
            { key: 'legal', header: 'Legal name', value: (c) => c.legalName ?? '', render: (c) => c.legalName ?? '-' },
            { key: 'pan', header: 'PAN', value: (c) => c.pan ?? '', render: (c) => c.pan ?? '-' },
            { key: 'type', header: 'Type', value: (c) => c.businessType, render: (c) => humanize(c.businessType) },
            { key: 'status', header: 'Status', value: (c) => c.status, render: (c) => <StatusChip status={c.status} /> },
          ]}
        />
      )}
      {open && <CreateCompanyDialog onClose={() => setOpen(false)} />}
    </>
  );
}

function CreateCompanyDialog({ onClose }: { onClose: () => void }) {
  const queryClient = useQueryClient();
  const ctx = useBusinessContext();
  const { enqueueSnackbar } = useSnackbar();
  const { control, handleSubmit } = useForm<CompanyForm>({
    resolver: zodResolver(companySchema),
    defaultValues: { name: '', legalName: '', pan: '', businessType: 'PROPRIETORSHIP', gstin: '' },
  });
  const mutation = useMutation({
    mutationFn: (v: CompanyForm) => companyApi.create(compact(v)),
    onSuccess: (c) => {
      enqueueSnackbar(`Company ${c.name} created`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['companies'] });
      queryClient.invalidateQueries({ queryKey: ['dashboard'] });
      ctx.refresh();
      onClose();
    },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
        <DialogTitle>Add company</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <FormTextField control={control} name="name" label="Company name" required autoFocus />
            <FormTextField control={control} name="legalName" label="Legal name" />
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="pan" label="PAN" inputProps={{ style: { textTransform: 'uppercase' } }} />
              <FormSelect control={control} name="businessType" label="Business type" options={BUSINESS_TYPES} />
            </Stack>
            <FormTextField control={control} name="gstin" label="GSTIN (optional)" helperText="Becomes the primary GST registration"
              inputProps={{ style: { textTransform: 'uppercase' } }} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Create company</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
