import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Tabs, TextField } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { z } from 'zod';
import { companyApi, storeApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { DataTable } from '@/components/tables/DataTable';
import { FormTextField, StateSelect } from '@/components/forms/FormFields';
import { StoreFormFields } from '@/features/stores/StoreFormFields';
import { compact, storeDetailsSchema, type StoreDetailsForm } from '@/validations/schemas';
import type { Branch, Store, Warehouse } from '@/types/api';

export function StoreDetailPage() {
  const { storeId = '' } = useParams();
  const [tab, setTab] = useState(0);
  const { data: store, isPending, error, refetch } = useQuery({ queryKey: ['store', storeId], queryFn: () => storeApi.get(storeId) });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending || !store) return <TableSkeleton />;

  return (
    <>
      <PageHeader title={store.name}
        subtitle={<>{store.code} · {store.companyName} {store.gstin && <>· GSTIN {store.gstin}</>}</>}
        actions={<StatusChip status={store.status} />} />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
        <Tab label="Details" />
        <Tab label="Warehouses" />
        <Tab label="Branches" />
      </Tabs>
      {tab === 0 && <StoreEditForm store={store} />}
      {tab === 1 && <WarehousesPanel store={store} />}
      {tab === 2 && <BranchesPanel store={store} />}
    </>
  );
}

function toForm(s: Store): StoreDetailsForm {
  return {
    name: s.name, code: s.code, storeType: s.storeType as StoreDetailsForm['storeType'], gstRegistrationId: s.gstRegistrationId ?? '',
    drugLicenseNumber: s.drugLicenseNumber ?? '', phone: s.phone ?? '', email: s.email ?? '', addressLine1: s.addressLine1 ?? '',
    addressLine2: s.addressLine2 ?? '', city: s.city ?? '', district: s.district ?? '', stateCode: s.stateCode ?? '',
    pincode: s.pincode ?? '', warehouseEnabled: s.warehouseEnabled,
  };
}

function StoreEditForm({ store }: { store: Store }) {
  const queryClient = useQueryClient();
  const ctx = useBusinessContext();
  const { enqueueSnackbar } = useSnackbar();
  const [status, setStatus] = useState(store.status);
  const [confirm, setConfirm] = useState<StoreDetailsForm | null>(null);
  const gst = useQuery({ queryKey: ['gst', store.companyId], queryFn: () => companyApi.gstRegistrations(store.companyId), retry: false });
  const { control, handleSubmit, reset, formState } = useForm<StoreDetailsForm>({ resolver: zodResolver(storeDetailsSchema), defaultValues: toForm(store) });
  useEffect(() => { reset(toForm(store)); setStatus(store.status); }, [store, reset]);

  const mutation = useMutation({
    mutationFn: (values: StoreDetailsForm) =>
      storeApi.update(store.id, compact({ ...values, gstRegistrationId: values.gstRegistrationId || undefined }), status, store.version),
    onSuccess: (updated) => {
      queryClient.setQueryData(['store', store.id], updated);
      queryClient.invalidateQueries({ queryKey: ['stores'] });
      queryClient.invalidateQueries({ queryKey: ['dashboard'] });
      ctx.refresh();
      enqueueSnackbar('Store updated', { variant: 'success' });
    },
  });

  const submit = handleSubmit((values) => {
    // Disabling warehouses or deactivating a store changes how stock is located, so ask first.
    if ((store.warehouseEnabled && !values.warehouseEnabled) || (store.status === 'ACTIVE' && status === 'INACTIVE')) setConfirm(values);
    else mutation.mutate(values);
  });

  return (
    <Card>
      <CardContent>
        <form onSubmit={submit} noValidate>
          <Stack spacing={2} sx={{ maxWidth: 760 }}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <StoreFormFields control={control} gstRegistrations={gst.data} />
            <TextField select label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ maxWidth: 240 }}>
              <MenuItem value="ACTIVE">Active</MenuItem>
              <MenuItem value="INACTIVE">Inactive</MenuItem>
            </TextField>
            <Box>
              <Button type="submit" variant="contained" disabled={mutation.isPending || (!formState.isDirty && status === store.status)}>Save changes</Button>
            </Box>
          </Stack>
        </form>
      </CardContent>
      <ConfirmDialog open={!!confirm} title="Confirm change"
        message="Disabling warehouses makes the store itself the stock location again, and inactive stores disappear from billing. Continue?"
        confirmLabel="Save" busy={mutation.isPending}
        onConfirm={() => { if (confirm) mutation.mutate(confirm); setConfirm(null); }} onClose={() => setConfirm(null)} />
    </Card>
  );
}

const codeNameSchema = z.object({
  code: z.string().trim().regex(/^[A-Za-z0-9_-]{1,30}$/, 'Letters, digits, - and _ (max 30)'),
  name: z.string().trim().min(2, 'Enter a name').max(200),
  addressLine1: z.string().max(200).optional(),
  city: z.string().max(100).optional(),
  stateCode: z.string().optional(),
  pincode: z.string().regex(/^$|^[1-9][0-9]{5}$/, 'Enter a 6-digit PIN code').optional(),
});
type CodeNameForm = z.infer<typeof codeNameSchema>;

function WarehousesPanel({ store }: { store: Store }) {
  const [open, setOpen] = useState(false);
  const { data, isPending, error } = useQuery({ queryKey: ['warehouses', store.id], queryFn: () => storeApi.warehouses(store.id) });
  if (error) return <ErrorState error={error} />;
  return (
    <Card>
      <CardHeader title="Warehouses" titleTypographyProps={{ variant: 'h6' }}
        subheader={store.warehouseEnabled ? 'Stock locations under this store' : 'Warehouse support is off: the store itself holds the stock. Enable it in Details.'}
        action={store.warehouseEnabled && <Button startIcon={<AddIcon />} onClick={() => setOpen(true)}>Add warehouse</Button>} />
      <CardContent>
        {isPending ? <TableSkeleton rows={2} /> : (
          <DataTable<Warehouse> rows={data ?? []} rowKey={(w) => w.id} emptyMessage="No warehouses"
            columns={[
              { key: 'code', header: 'Code', value: (w) => w.code, render: (w) => w.code },
              { key: 'name', header: 'Name', value: (w) => w.name, render: (w) => <>{w.name} {w.defaultWarehouse && <Chip size="small" label="Default" sx={{ ml: 1 }} />}</> },
              { key: 'city', header: 'City', value: (w) => w.city ?? '', render: (w) => w.city ?? '-' },
              { key: 'status', header: 'Status', value: (w) => w.status, render: (w) => <StatusChip status={w.status} /> },
            ]} />
        )}
      </CardContent>
      {open && <CodeNameDialog title="Add warehouse" showState={false} onClose={() => setOpen(false)}
        save={(v) => storeApi.addWarehouse(store.id, compact({ code: v.code, name: v.name, addressLine1: v.addressLine1, city: v.city }))}
        invalidateKey={['warehouses', store.id]} />}
    </Card>
  );
}

function BranchesPanel({ store }: { store: Store }) {
  const [open, setOpen] = useState(false);
  const { data, isPending, error } = useQuery({ queryKey: ['branches', store.id], queryFn: () => storeApi.branches(store.id) });
  if (error) return <ErrorState error={error} />;
  return (
    <Card>
      <CardHeader title="Branches" titleTypographyProps={{ variant: 'h6' }} subheader="Optional counters or satellite outlets of this store"
        action={<Button startIcon={<AddIcon />} onClick={() => setOpen(true)}>Add branch</Button>} />
      <CardContent>
        {isPending ? <TableSkeleton rows={2} /> : (
          <DataTable<Branch> rows={data ?? []} rowKey={(b) => b.id} emptyMessage="No branches. Branches are optional."
            columns={[
              { key: 'code', header: 'Code', value: (b) => b.code, render: (b) => b.code },
              { key: 'name', header: 'Name', value: (b) => b.name, render: (b) => b.name },
              { key: 'city', header: 'City', value: (b) => b.city ?? '', render: (b) => b.city ?? '-' },
              { key: 'status', header: 'Status', value: (b) => b.status, render: (b) => <StatusChip status={b.status} /> },
            ]} />
        )}
      </CardContent>
      {open && <CodeNameDialog title="Add branch" showState onClose={() => setOpen(false)}
        save={(v) => storeApi.addBranch(store.id, compact(v))} invalidateKey={['branches', store.id]} />}
    </Card>
  );
}

function CodeNameDialog({ title, showState, onClose, save, invalidateKey }: {
  title: string; showState: boolean; onClose: () => void; save: (v: CodeNameForm) => Promise<unknown>; invalidateKey: unknown[];
}) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { control, handleSubmit } = useForm<CodeNameForm>({
    resolver: zodResolver(codeNameSchema), defaultValues: { code: '', name: '', addressLine1: '', city: '', stateCode: '', pincode: '' },
  });
  const mutation = useMutation({
    mutationFn: save,
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: invalidateKey });
      queryClient.invalidateQueries({ queryKey: ['dashboard'] });
      enqueueSnackbar(`${title.replace('Add ', '')} added`, { variant: 'success' });
      onClose();
    },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
        <DialogTitle>{title}</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <FormTextField control={control} name="code" label="Code" required autoFocus />
            <FormTextField control={control} name="name" label="Name" required />
            <FormTextField control={control} name="addressLine1" label="Address" />
            <FormTextField control={control} name="city" label="City" />
            {showState && <StateSelect control={control} name="stateCode" label="State" />}
            {showState && <FormTextField control={control} name="pincode" label="PIN code" />}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Save</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
