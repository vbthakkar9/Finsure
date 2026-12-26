import {
  Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, Grid, MenuItem, Stack, TextField, Typography,
} from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { supplierApi, type SupplierInput } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { applyServerErrors } from '@/api/formErrors';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { StatusChip } from '@/components/common/StatusChip';
import { ServerDataTable } from '@/components/tables/ServerDataTable';
import { FormSelect, FormTextField } from '@/components/forms/FormFields';
import { PartyFormFields } from '@/features/pharmacy/PartyFormFields';
import { stateName } from '@/utils/indianStates';
import { PARTY_FIELDS, supplierSchema, toNumber, type SupplierForm } from '@/validations/pharmacy';
import type { Supplier } from '@/types/api';

/** Suppliers (distributors, stockists) of the organization. */
export function SuppliersPage() {
  const ctx = useBusinessContext();
  const { can } = usePermissions();
  const [q, setQ] = useState('');
  const [status, setStatus] = useState('ACTIVE');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [editing, setEditing] = useState<Supplier | 'new' | null>(null);
  const query = { q: q || undefined, status: status === 'ALL' ? undefined : status, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['suppliers', ctx.selection?.organizationId, query],
    queryFn: () => supplierApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const canManage = can('SUPPLIER_MANAGE');

  return (
    <>
      <PageHeader title="Suppliers" subtitle="Distributors and stockists of the organization"
        actions={canManage && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Add supplier</Button>} />
      <ServerDataTable<Supplier>
        data={data} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }}
        searchPlaceholder="Search name, code, contact, mobile or GSTIN"
        rowKey={(r) => r.id}
        onRowClick={canManage ? (r) => setEditing(r) : undefined}
        emptyMessage={q ? 'No suppliers match the search' : 'No suppliers yet'}
        toolbar={
          <TextField select size="small" label="Status" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }} sx={{ minWidth: 130 }}>
            <MenuItem value="ACTIVE">Active</MenuItem>
            <MenuItem value="INACTIVE">Inactive</MenuItem>
            <MenuItem value="ALL">All</MenuItem>
          </TextField>
        }
        columns={[
          { key: 'code', header: 'Code', render: (r) => r.code, width: 110 },
          { key: 'name', header: 'Supplier', render: (r) => <Typography variant="body2" fontWeight={600}>{r.name}</Typography> },
          { key: 'contact', header: 'Contact', render: (r) => [r.contactPerson, r.mobile ?? r.phone].filter(Boolean).join(' · ') || '-' },
          { key: 'gstin', header: 'GSTIN', render: (r) => r.gstin ?? '-' },
          { key: 'licence', header: 'Drug licence', render: (r) => r.drugLicenseNo ?? '-' },
          { key: 'city', header: 'City', render: (r) => [r.city, r.stateCode ? stateName(r.stateCode) : null].filter(Boolean).join(', ') || '-' },
          { key: 'credit', header: 'Credit days', align: 'right', render: (r) => r.creditDays },
          { key: 'status', header: 'Status', render: (r) => <StatusChip status={r.status} /> },
          ...(can('SUPPLIER_LEDGER_VIEW') ? [{
            key: 'ledger', header: '', render: (r: Supplier) => (
              <Button size="small" component={RouterLink} to={`/suppliers/${r.id}/ledger`} onClick={(e) => e.stopPropagation()}>Ledger</Button>
            ),
          }] : []),
        ]}
      />
      {editing && <SupplierDialog supplier={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </>
  );
}

const s = (v: string | number | null | undefined) => (v == null ? '' : String(v));

export function SupplierDialog({ supplier, onClose }: { supplier: Supplier | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { control, handleSubmit, setError } = useForm<SupplierForm>({
    resolver: zodResolver(supplierSchema),
    defaultValues: {
      code: s(supplier?.code), name: s(supplier?.name), contactPerson: s(supplier?.contactPerson), mobile: s(supplier?.mobile),
      phone: s(supplier?.phone), email: s(supplier?.email), gstin: s(supplier?.gstin), pan: s(supplier?.pan),
      drugLicenseNo: s(supplier?.drugLicenseNo), addressLine1: s(supplier?.addressLine1), addressLine2: s(supplier?.addressLine2),
      city: s(supplier?.city), stateCode: s(supplier?.stateCode), pincode: s(supplier?.pincode),
      creditDays: supplier ? s(supplier.creditDays) : '', openingBalance: supplier ? s(supplier.openingBalance) : '',
      status: supplier?.status ?? 'ACTIVE',
    },
  });
  const mutation = useMutation({
    mutationFn: (v: SupplierForm) => {
      const input: SupplierInput = {
        code: v.code || undefined, name: v.name, contactPerson: v.contactPerson || undefined, mobile: v.mobile || undefined,
        phone: v.phone || undefined, email: v.email || undefined, gstin: v.gstin || undefined, pan: v.pan || undefined,
        drugLicenseNo: v.drugLicenseNo || undefined, addressLine1: v.addressLine1 || undefined,
        addressLine2: v.addressLine2 || undefined, city: v.city || undefined, stateCode: v.stateCode || undefined,
        pincode: v.pincode || undefined, creditDays: toNumber(v.creditDays), openingBalance: toNumber(v.openingBalance),
        status: v.status,
      };
      return supplier ? supplierApi.update(supplier.id, { ...input, version: supplier.version }) : supplierApi.create(input);
    },
    onSuccess: (saved) => {
      enqueueSnackbar(`Supplier ${saved.name} (${saved.code}) saved`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['suppliers'] });
      onClose();
    },
    onError: (e) => { applyServerErrors(e, setError, PARTY_FIELDS); },
  });

  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="md" fullWidth>
      <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
        <DialogTitle>{supplier ? `Edit ${supplier.name}` : 'Add supplier'}</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <Grid container spacing={2}>
              <Grid size={{ xs: 12, sm: 6 }}><FormTextField control={control} name="name" label="Name" required fullWidth /></Grid>
              <Grid size={{ xs: 12, sm: 3 }}><FormTextField control={control} name="contactPerson" label="Contact person" fullWidth /></Grid>
              <Grid size={{ xs: 12, sm: 3 }}><FormTextField control={control} name="code" label="Code" fullWidth helperText={supplier ? undefined : 'Automatic if empty'} /></Grid>
              <PartyFormFields control={control} gstinRequired />
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="phone" label="Phone" fullWidth /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="pan" label="PAN" fullWidth helperText="Taken from the GSTIN if empty" /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="creditDays" label="Credit days" fullWidth inputMode="numeric" helperText={supplier ? undefined : 'Default from settings if empty'} /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="openingBalance" label="Opening balance (payable)" fullWidth inputMode="decimal" /></Grid>
              {supplier && <Grid size={{ xs: 12, sm: 4 }}><FormSelect control={control} name="status" label="Status" fullWidth
                options={[{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Inactive' }]} /></Grid>}
            </Grid>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Save supplier</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
