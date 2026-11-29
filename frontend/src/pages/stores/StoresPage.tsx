import { Button, Dialog, DialogActions, DialogContent, DialogTitle, Stack, TextField, MenuItem, Typography, Alert } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { companyApi, storeApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { useFeatures } from '@/hooks/useFeatures';
import { PageHeader } from '@/components/common/PageHeader';
import { EmptyState, ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { DataTable } from '@/components/tables/DataTable';
import { StoreFormFields, EMPTY_STORE } from '@/features/stores/StoreFormFields';
import { compact, storeDetailsSchema, type StoreDetailsForm } from '@/validations/schemas';
import { stateName } from '@/utils/indianStates';
import type { Store } from '@/types/api';

export function StoresPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const [open, setOpen] = useState(false);
  const companyFilter = ctx.company?.id;
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['stores', ctx.selection?.organizationId, companyFilter ?? 'all'],
    queryFn: () => storeApi.list(companyFilter),
    enabled: ctx.ready,
  });

  return (
    <>
      <PageHeader
        title="Stores"
        subtitle={ctx.company ? `Stores of ${ctx.company.name}` : 'Stores you can access in this organization'}
        actions={can('STORE_MANAGE') && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setOpen(true)}>Add store</Button>}
      />
      {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton /> : data!.length === 0 ? (
        <EmptyState title="No stores yet" description="Add your first store to start billing and managing stock." />
      ) : (
        <DataTable<Store>
          rows={data!}
          rowKey={(s) => s.id}
          onRowClick={(s) => navigate(`/stores/${s.id}`)}
          searchPlaceholder="Search by name, code or city"
          columns={[
            { key: 'code', header: 'Code', value: (s) => s.code, render: (s) => s.code, width: 100 },
            { key: 'name', header: 'Store', value: (s) => s.name, render: (s) => <Typography variant="body2" fontWeight={600}>{s.name}</Typography> },
            { key: 'company', header: 'Company', value: (s) => s.companyName, render: (s) => s.companyName },
            { key: 'city', header: 'City', value: (s) => s.city ?? '', render: (s) => s.city ?? '-' },
            { key: 'state', header: 'State', value: (s) => stateName(s.stateCode), render: (s) => stateName(s.stateCode) },
            { key: 'gstin', header: 'GSTIN', value: (s) => s.gstin ?? '', render: (s) => s.gstin ?? '-' },
            { key: 'wh', header: 'Warehouses', value: (s) => (s.warehouseEnabled ? 1 : 0), render: (s) => (s.warehouseEnabled ? 'Enabled' : 'Store is stock location') },
            { key: 'status', header: 'Status', value: (s) => s.status, render: (s) => <StatusChip status={s.status} /> },
          ]}
        />
      )}
      {open && <CreateStoreDialog onClose={() => setOpen(false)} defaultCompanyId={companyFilter} />}
    </>
  );
}

function CreateStoreDialog({ onClose, defaultCompanyId }: { onClose: () => void; defaultCompanyId?: string }) {
  const { isOn } = useFeatures();
  const queryClient = useQueryClient();
  const ctx = useBusinessContext();
  const { enqueueSnackbar } = useSnackbar();
  const companies = useQuery({ queryKey: ['companies', ctx.selection?.organizationId], queryFn: companyApi.list });
  const [companyId, setCompanyId] = useState(defaultCompanyId ?? '');
  const selectedCompany = companyId || companies.data?.[0]?.id || '';
  const gst = useQuery({
    queryKey: ['gst', selectedCompany],
    queryFn: () => companyApi.gstRegistrations(selectedCompany),
    enabled: !!selectedCompany,
  });
  const { control, handleSubmit } = useForm<StoreDetailsForm>({ resolver: zodResolver(storeDetailsSchema), defaultValues: EMPTY_STORE });

  const mutation = useMutation({
    mutationFn: (values: StoreDetailsForm) => storeApi.create(selectedCompany, compact({ ...values, gstRegistrationId: values.gstRegistrationId || undefined })),
    onSuccess: (store) => {
      enqueueSnackbar(`Store ${store.name} (${store.code}) created`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['stores'] });
      queryClient.invalidateQueries({ queryKey: ['dashboard'] });
      ctx.refresh();
      onClose();
    },
  });

  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
        <DialogTitle>Add store</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <TextField select label="Company" value={selectedCompany} onChange={(e) => setCompanyId(e.target.value)} required>
              {(companies.data ?? []).map((c) => <MenuItem key={c.id} value={c.id}>{c.name}</MenuItem>)}
            </TextField>
            <StoreFormFields control={control} gstRegistrations={gst.data} showWarehouse={isOn('WAREHOUSES')} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending || !selectedCompany}>Create store</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
