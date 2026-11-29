import { Alert, Box, Button, Card, CardContent, CardHeader, MenuItem, Stack, Tab, Tabs, TextField } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { z } from 'zod';
import { organizationApi, profileSettingsApi, storeApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { useStorePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { FormTextField } from '@/components/forms/FormFields';
import { StoreFormFields } from '@/features/stores/StoreFormFields';
import { compact, storeDetailsSchema, type StoreDetailsForm } from '@/validations/schemas';
import type { Store } from '@/types/api';

export function StoreDetailPage() {
  const { storeId = '' } = useParams();
  const [tab, setTab] = useState(0);
  const { data: store, isPending, error, refetch } = useQuery({ queryKey: ['store', storeId], queryFn: () => storeApi.get(storeId) });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending || !store) return <TableSkeleton />;

  return (
    <>
      <PageHeader title={store.name}
        subtitle={<>{store.code}{store.gstin && <> · GSTIN {store.gstin}</>}</>}
        actions={<StatusChip status={store.status} />} />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
        <Tab label="Details" />
        <Tab label="Receipt" />
      </Tabs>
      {tab === 0 && <StoreEditForm store={store} />}
      {tab === 1 && <ReceiptPanel store={store} />}
    </>
  );
}

function toForm(s: Store): StoreDetailsForm {
  return {
    name: s.name, code: s.code, storeType: s.storeType as StoreDetailsForm['storeType'], gstRegistrationId: s.gstRegistrationId ?? '',
    drugLicenseNumber: s.drugLicenseNumber ?? '', phone: s.phone ?? '', email: s.email ?? '', addressLine1: s.addressLine1 ?? '',
    addressLine2: s.addressLine2 ?? '', city: s.city ?? '', district: s.district ?? '', stateCode: s.stateCode ?? '',
    pincode: s.pincode ?? '',
  };
}

function StoreEditForm({ store }: { store: Store }) {
  const queryClient = useQueryClient();
  const ctx = useBusinessContext();
  const { enqueueSnackbar } = useSnackbar();
  const [status, setStatus] = useState(store.status);
  const [confirm, setConfirm] = useState<StoreDetailsForm | null>(null);
  const gst = useQuery({
    queryKey: ['gst', store.organizationId], queryFn: () => organizationApi.gstRegistrations(store.organizationId), retry: false,
  });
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
    // Deactivating a store removes it from billing, so ask first.
    if (store.status === 'ACTIVE' && status === 'INACTIVE') setConfirm(values);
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
      <ConfirmDialog open={!!confirm} title="Deactivate store"
        message="Inactive stores disappear from billing and from the store selector. Continue?"
        confirmLabel="Save" busy={mutation.isPending}
        onConfirm={() => { if (confirm) mutation.mutate(confirm); setConfirm(null); }} onClose={() => setConfirm(null)} />
    </Card>
  );
}

function ReceiptPanel({ store }: { store: Store }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { can } = useStorePermissions(store.id);
  const canManage = can('STORE_MANAGE');
  const { data, isPending, error, refetch } = useQuery({ queryKey: ['store-settings', store.id], queryFn: () => profileSettingsApi.store(store.id) });
  const { control, handleSubmit, reset, formState } = useForm<ReceiptForm>({ resolver: zodResolver(receiptSchema), defaultValues: EMPTY_RECEIPT });
  useEffect(() => {
    if (data) reset({
      receiptHeader: data.receiptHeader ?? '', receiptFooter: data.receiptFooter ?? '',
      pharmacistName: data.pharmacistName ?? '', pharmacistRegistrationNumber: data.pharmacistRegistrationNumber ?? '',
    });
  }, [data, reset]);
  const mutation = useMutation({
    mutationFn: (v: ReceiptForm) => profileSettingsApi.updateStore(store.id, {
      receiptHeader: v.receiptHeader || null, receiptFooter: v.receiptFooter || null,
      pharmacistName: v.pharmacistName || null, pharmacistRegistrationNumber: v.pharmacistRegistrationNumber || null,
      version: data!.version,
    }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['store-settings', store.id], updated);
      enqueueSnackbar('Receipt details saved', { variant: 'success' });
    },
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending) return <TableSkeleton rows={3} />;
  return (
    <Card>
      <CardHeader title="Receipt and pharmacist" titleTypographyProps={{ variant: 'h6' }}
        subheader="Printed on this store's receipts. These details belong to the store and are not inherited." />
      <CardContent>
        <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
          <Stack spacing={2} sx={{ maxWidth: 760 }}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <FormTextField control={control} name="receiptHeader" label="Receipt header" multiline minRows={2} disabled={!canManage} />
            <FormTextField control={control} name="receiptFooter" label="Receipt footer" multiline minRows={2} disabled={!canManage} />
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="pharmacistName" label="Registered pharmacist" disabled={!canManage} />
              <FormTextField control={control} name="pharmacistRegistrationNumber" label="Pharmacist registration no." disabled={!canManage} />
            </Stack>
            {canManage && <Box><Button type="submit" variant="contained" disabled={!formState.isDirty || mutation.isPending}>Save</Button></Box>}
          </Stack>
        </form>
      </CardContent>
    </Card>
  );
}

const receiptSchema = z.object({
  receiptHeader: z.string().max(500),
  receiptFooter: z.string().max(500),
  pharmacistName: z.string().max(150),
  pharmacistRegistrationNumber: z.string().max(100),
});
type ReceiptForm = z.infer<typeof receiptSchema>;
const EMPTY_RECEIPT: ReceiptForm = { receiptHeader: '', receiptFooter: '', pharmacistName: '', pharmacistRegistrationNumber: '' };
