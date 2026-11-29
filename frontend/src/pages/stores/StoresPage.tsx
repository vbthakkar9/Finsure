import { Button, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Typography, Alert } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { organizationApi, storeApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { useOrganizationPermissions } from '@/hooks/usePermissions';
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
  // Creating stores is an organization-level action (owner or administrator).
  const { held } = useOrganizationPermissions();
  const [open, setOpen] = useState(false);
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['stores', ctx.selection?.organizationId],
    queryFn: storeApi.list,
    enabled: ctx.ready,
  });

  return (
    <>
      <PageHeader
        title="Stores"
        subtitle="Stores you can access in this organization"
        actions={held.has('STORE_MANAGE') && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setOpen(true)}>Add store</Button>}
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
            { key: 'city', header: 'City', value: (s) => s.city ?? '', render: (s) => s.city ?? '-' },
            { key: 'state', header: 'State', value: (s) => stateName(s.stateCode), render: (s) => stateName(s.stateCode) },
            { key: 'gstin', header: 'GSTIN', value: (s) => s.gstin ?? '', render: (s) => s.gstin ?? '-' },
            { key: 'status', header: 'Status', value: (s) => s.status, render: (s) => <StatusChip status={s.status} /> },
          ]}
        />
      )}
      {open && <CreateStoreDialog onClose={() => setOpen(false)} />}
    </>
  );
}

function CreateStoreDialog({ onClose }: { onClose: () => void }) {
  const queryClient = useQueryClient();
  const ctx = useBusinessContext();
  const { enqueueSnackbar } = useSnackbar();
  const orgId = ctx.selection?.organizationId ?? '';
  const gst = useQuery({ queryKey: ['gst', orgId], queryFn: () => organizationApi.gstRegistrations(orgId), enabled: !!orgId });
  const { control, handleSubmit } = useForm<StoreDetailsForm>({ resolver: zodResolver(storeDetailsSchema), defaultValues: EMPTY_STORE });

  const mutation = useMutation({
    mutationFn: (values: StoreDetailsForm) => storeApi.create(compact({ ...values, gstRegistrationId: values.gstRegistrationId || undefined })),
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
            <StoreFormFields control={control} gstRegistrations={gst.data} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Create store</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
