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
import { customerApi, type CustomerInput } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { applyServerErrors } from '@/api/formErrors';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { StatusChip } from '@/components/common/StatusChip';
import { ServerDataTable } from '@/components/tables/ServerDataTable';
import { FormSelect, FormTextField } from '@/components/forms/FormFields';
import { PartyFormFields } from '@/features/pharmacy/PartyFormFields';
import { formatMoney } from '@/utils/format';
import { stateName } from '@/utils/indianStates';
import { CUSTOMER_TYPES, PARTY_FIELDS, customerSchema, toNumber, type CustomerForm } from '@/validations/pharmacy';
import type { Customer } from '@/types/api';

/** Customers of the organization, shared by all its stores. */
export function CustomersPage() {
  const ctx = useBusinessContext();
  const { can } = usePermissions();
  const [q, setQ] = useState('');
  const [type, setType] = useState('');
  const [status, setStatus] = useState('ACTIVE');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [editing, setEditing] = useState<Customer | 'new' | null>(null);
  const query = { q: q || undefined, type: type || undefined, status: status === 'ALL' ? undefined : status, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['customers', ctx.selection?.organizationId, query],
    queryFn: () => customerApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const canManage = can('CUSTOMER_MANAGE');

  return (
    <>
      <PageHeader title="Customers" subtitle="Shared by all stores"
        actions={canManage && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>Add customer</Button>} />
      <ServerDataTable<Customer>
        data={data} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }}
        searchPlaceholder="Search name, code, mobile or GSTIN"
        rowKey={(c) => c.id}
        onRowClick={canManage ? (c) => setEditing(c) : undefined}
        emptyMessage={q ? 'No customers match the search' : 'No customers yet'}
        toolbar={
          <>
            <TextField select size="small" label="Type" value={type} onChange={(e) => { setType(e.target.value); setPage(0); }} sx={{ minWidth: 150 }}>
              <MenuItem value="">All types</MenuItem>
              {CUSTOMER_TYPES.map((t) => <MenuItem key={t.value} value={t.value}>{t.label}</MenuItem>)}
            </TextField>
            <TextField select size="small" label="Status" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }} sx={{ minWidth: 130 }}>
              <MenuItem value="ACTIVE">Active</MenuItem>
              <MenuItem value="INACTIVE">Inactive</MenuItem>
              <MenuItem value="ALL">All</MenuItem>
            </TextField>
          </>
        }
        columns={[
          { key: 'code', header: 'Code', render: (c) => c.code, width: 110 },
          { key: 'name', header: 'Customer', render: (c) => <Typography variant="body2" fontWeight={600}>{c.name}</Typography> },
          { key: 'type', header: 'Type', render: (c) => CUSTOMER_TYPES.find((t) => t.value === c.customerType)?.label },
          { key: 'mobile', header: 'Mobile', render: (c) => c.mobile ?? '-' },
          { key: 'gstin', header: 'GSTIN', render: (c) => c.gstin ?? '-' },
          { key: 'city', header: 'City', render: (c) => [c.city, c.stateCode ? stateName(c.stateCode) : null].filter(Boolean).join(', ') || '-' },
          { key: 'credit', header: 'Credit limit', align: 'right', render: (c) => (c.creditLimit > 0 ? formatMoney(c.creditLimit) : '-') },
          { key: 'status', header: 'Status', render: (c) => <StatusChip status={c.status} /> },
          ...(can('CUSTOMER_LEDGER_VIEW') ? [{
            key: 'ledger', header: '', render: (c: Customer) => (
              <Button size="small" component={RouterLink} to={`/customers/${c.id}/ledger`} onClick={(e) => e.stopPropagation()}>Ledger</Button>
            ),
          }] : []),
        ]}
      />
      {editing && <CustomerDialog customer={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
    </>
  );
}

const s = (v: string | number | null | undefined) => (v == null ? '' : String(v));

export function CustomerDialog({ customer, onClose }: { customer: Customer | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { control, handleSubmit, setError } = useForm<CustomerForm>({
    resolver: zodResolver(customerSchema),
    defaultValues: {
      code: s(customer?.code), name: s(customer?.name), customerType: customer?.customerType ?? 'RETAIL',
      mobile: s(customer?.mobile), email: s(customer?.email), gstin: s(customer?.gstin), drugLicenseNo: s(customer?.drugLicenseNo),
      addressLine1: s(customer?.addressLine1), addressLine2: s(customer?.addressLine2), city: s(customer?.city),
      stateCode: s(customer?.stateCode), pincode: s(customer?.pincode), creditLimit: customer ? s(customer.creditLimit) : '',
      creditDays: customer ? s(customer.creditDays) : '', openingBalance: customer ? s(customer.openingBalance) : '',
      status: customer?.status ?? 'ACTIVE',
    },
  });
  const mutation = useMutation({
    mutationFn: (v: CustomerForm) => {
      const input: CustomerInput = {
        code: v.code || undefined, name: v.name, customerType: v.customerType as Customer['customerType'],
        mobile: v.mobile || undefined, email: v.email || undefined, gstin: v.gstin || undefined,
        drugLicenseNo: v.drugLicenseNo || undefined, addressLine1: v.addressLine1 || undefined,
        addressLine2: v.addressLine2 || undefined, city: v.city || undefined, stateCode: v.stateCode || undefined,
        pincode: v.pincode || undefined, creditLimit: toNumber(v.creditLimit), creditDays: toNumber(v.creditDays),
        openingBalance: toNumber(v.openingBalance), status: v.status,
      };
      return customer ? customerApi.update(customer.id, { ...input, version: customer.version }) : customerApi.create(input);
    },
    onSuccess: (saved) => {
      enqueueSnackbar(`Customer ${saved.name} (${saved.code}) saved`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['customers'] });
      onClose();
    },
    onError: (e) => { applyServerErrors(e, setError, PARTY_FIELDS); },
  });

  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="md" fullWidth>
      <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
        <DialogTitle>{customer ? `Edit ${customer.name}` : 'Add customer'}</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <Grid container spacing={2}>
              <Grid size={{ xs: 12, sm: 6 }}><FormTextField control={control} name="name" label="Name" required fullWidth /></Grid>
              <Grid size={{ xs: 12, sm: 3 }}><FormSelect control={control} name="customerType" label="Type" options={CUSTOMER_TYPES} fullWidth /></Grid>
              <Grid size={{ xs: 12, sm: 3 }}><FormTextField control={control} name="code" label="Code" fullWidth helperText={customer ? undefined : 'Automatic if empty'} /></Grid>
              <PartyFormFields control={control} />
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="creditLimit" label="Credit limit" fullWidth inputMode="decimal" /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="creditDays" label="Credit days" fullWidth inputMode="numeric" /></Grid>
              <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name="openingBalance" label="Opening balance (receivable)" fullWidth inputMode="decimal" /></Grid>
              {customer && <Grid size={{ xs: 12, sm: 4 }}><FormSelect control={control} name="status" label="Status" fullWidth
                options={[{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Inactive' }]} /></Grid>}
            </Grid>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Save customer</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
