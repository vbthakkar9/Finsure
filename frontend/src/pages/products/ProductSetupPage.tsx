import { Alert, Button, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Tab, Tabs } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm, useWatch, type DefaultValues, type FieldValues, type Resolver, type UseFormReturn } from 'react-hook-form';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState, type ReactNode } from 'react';
import { useSnackbar } from 'notistack';
import {
  manufacturerApi, productCategoryApi, taxCategoryApi, unitApi,
} from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { applyServerErrors } from '@/api/formErrors';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { DataTable } from '@/components/tables/DataTable';
import { ServerDataTable } from '@/components/tables/ServerDataTable';
import { FormSelect, FormTextField } from '@/components/forms/FormFields';
import {
  TAX_TYPES, categorySchema, manufacturerSchema, taxCategorySchema, unitSchema,
  type CategoryForm, type ManufacturerForm, type TaxCategoryForm, type UnitForm,
} from '@/validations/pharmacy';
import type { Manufacturer, ProductCategory, TaxCategory, Unit } from '@/types/api';

const STATUS_OPTIONS = [{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Inactive' }];

/** Masters used by products: categories, manufacturers, units and GST tax categories. */
export function ProductSetupPage() {
  const [tab, setTab] = useState(0);
  const { can } = usePermissions();
  const canManage = can('PRODUCT_MANAGE');
  return (
    <>
      <PageHeader title="Product setup" subtitle="Shared by all stores of the organization" />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }} variant="scrollable">
        <Tab label="Categories" />
        <Tab label="Manufacturers" />
        <Tab label="Units" />
        <Tab label="GST categories" />
      </Tabs>
      {tab === 0 && <CategoriesTab canManage={canManage} />}
      {tab === 1 && <ManufacturersTab canManage={canManage} />}
      {tab === 2 && <UnitsTab canManage={canManage} />}
      {tab === 3 && <TaxCategoriesTab canManage={canManage} />}
    </>
  );
}

/** Generic add/edit dialog for a master record. */
function MasterDialog<F extends FieldValues>({
  title, resolver, defaults, fields, onSave, onClose, invalidate,
}: {
  title: string;
  resolver: Resolver<F>;
  defaults: DefaultValues<F>;
  fields: (form: UseFormReturn<F>) => ReactNode;
  onSave: (values: F) => Promise<unknown>;
  onClose: () => void;
  invalidate: string;
}) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const form = useForm<F>({ resolver, defaultValues: defaults });
  const mutation = useMutation({
    mutationFn: onSave,
    onSuccess: () => {
      const what = title.replace(/^(Add|Edit) /, '');
      enqueueSnackbar(`${what.charAt(0).toUpperCase()}${what.slice(1)} saved`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: [invalidate] });
      onClose();
    },
    onError: (e) => { applyServerErrors(e, form.setError, ['code', 'name', 'gstRate', 'parentId', 'status']); },
  });
  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <form onSubmit={form.handleSubmit((v) => mutation.mutate(v))} noValidate>
        <DialogTitle>{title}</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            {fields(form)}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Save</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}

function AddButton({ label, onClick }: { label: string; onClick: () => void }) {
  return <Button variant="contained" startIcon={<AddIcon />} onClick={onClick}>{label}</Button>;
}

// ------------------------------------------------------------ categories

function CategoriesTab({ canManage }: { canManage: boolean }) {
  const ctx = useBusinessContext();
  const [editing, setEditing] = useState<ProductCategory | 'new' | null>(null);
  const { data, error, refetch } = useQuery({
    queryKey: ['product-categories', ctx.selection?.organizationId], queryFn: productCategoryApi.list, enabled: ctx.ready,
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return <TableSkeleton />;
  const current = editing === 'new' ? null : editing;
  const parents = data.filter((c) => !c.parentId && c.status === 'ACTIVE' && c.id !== current?.id);

  return (
    <>
      <DataTable<ProductCategory>
        rows={data}
        rowKey={(c) => c.id}
        onRowClick={canManage ? (c) => setEditing(c) : undefined}
        searchPlaceholder="Search categories"
        emptyMessage="No categories yet"
        toolbar={canManage && <AddButton label="Add category" onClick={() => setEditing('new')} />}
        columns={[
          { key: 'name', header: 'Category', value: (c) => (c.parentName ? `${c.parentName} › ${c.name}` : c.name),
            render: (c) => (c.parentName ? `${c.parentName} › ${c.name}` : c.name) },
          { key: 'status', header: 'Status', value: (c) => c.status, render: (c) => <StatusChip status={c.status} /> },
        ]}
      />
      {editing && (
        <MasterDialog<CategoryForm>
          title={current ? 'Edit category' : 'Add category'}
          resolver={zodResolver(categorySchema)}
          defaults={{ name: current?.name ?? '', parentId: current?.parentId ?? '', status: current?.status ?? 'ACTIVE' }}
          invalidate="product-categories"
          onClose={() => setEditing(null)}
          onSave={(v) => {
            const input = { name: v.name, parentId: v.parentId || null, status: v.status };
            return current ? productCategoryApi.update(current.id, { ...input, version: current.version }) : productCategoryApi.create(input);
          }}
          fields={({ control }) => (
            <>
              <FormTextField control={control} name="name" label="Name" required fullWidth />
              <FormSelect control={control} name="parentId" label="Parent category" fullWidth
                options={[{ value: '', label: 'None (top level)' }, ...parents.map((p) => ({ value: p.id, label: p.name }))]} />
              {current && <FormSelect control={control} name="status" label="Status" options={STATUS_OPTIONS} fullWidth />}
            </>
          )}
        />
      )}
    </>
  );
}

// ------------------------------------------------------------ manufacturers

function ManufacturersTab({ canManage }: { canManage: boolean }) {
  const ctx = useBusinessContext();
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [editing, setEditing] = useState<Manufacturer | 'new' | null>(null);
  const query = { q: q || undefined, page, size };
  const { data, error, isFetching } = useQuery({
    queryKey: ['manufacturers', ctx.selection?.organizationId, 'setup', query],
    queryFn: () => manufacturerApi.list(query),
    enabled: ctx.ready,
    placeholderData: keepPreviousData,
  });
  const current = editing === 'new' ? null : editing;

  return (
    <>
      <ServerDataTable<Manufacturer>
        data={data} loading={isFetching} error={error}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        search={q} onSearchChange={(t) => { setQ(t); setPage(0); }}
        searchPlaceholder="Search manufacturers"
        rowKey={(m) => m.id}
        onRowClick={canManage ? (m) => setEditing(m) : undefined}
        emptyMessage="No manufacturers yet"
        toolbar={canManage && <AddButton label="Add manufacturer" onClick={() => setEditing('new')} />}
        columns={[
          { key: 'name', header: 'Manufacturer', render: (m) => m.name },
          { key: 'short', header: 'Short name', render: (m) => m.shortName ?? '-' },
          { key: 'status', header: 'Status', render: (m) => <StatusChip status={m.status} /> },
        ]}
      />
      {editing && (
        <MasterDialog<ManufacturerForm>
          title={current ? 'Edit manufacturer' : 'Add manufacturer'}
          resolver={zodResolver(manufacturerSchema)}
          defaults={{ name: current?.name ?? '', shortName: current?.shortName ?? '', status: current?.status ?? 'ACTIVE' }}
          invalidate="manufacturers"
          onClose={() => setEditing(null)}
          onSave={(v) => {
            const input = { name: v.name, shortName: v.shortName || undefined, status: v.status };
            return current ? manufacturerApi.update(current.id, { ...input, version: current.version }) : manufacturerApi.create(input);
          }}
          fields={({ control }) => (
            <>
              <FormTextField control={control} name="name" label="Name" required fullWidth />
              <FormTextField control={control} name="shortName" label="Short name" fullWidth />
              {current && <FormSelect control={control} name="status" label="Status" options={STATUS_OPTIONS} fullWidth />}
            </>
          )}
        />
      )}
    </>
  );
}

// ------------------------------------------------------------ units

function UnitsTab({ canManage }: { canManage: boolean }) {
  const ctx = useBusinessContext();
  const [editing, setEditing] = useState<Unit | 'new' | null>(null);
  const { data, error, refetch } = useQuery({ queryKey: ['units', ctx.selection?.organizationId], queryFn: unitApi.list, enabled: ctx.ready });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return <TableSkeleton />;
  const current = editing === 'new' ? null : editing;

  return (
    <>
      <DataTable<Unit>
        rows={data}
        rowKey={(u) => u.id}
        onRowClick={canManage ? (u) => setEditing(u) : undefined}
        searchPlaceholder="Search units"
        toolbar={canManage && <AddButton label="Add unit" onClick={() => setEditing('new')} />}
        initialPageSize={25}
        columns={[
          { key: 'code', header: 'Code', value: (u) => u.code, render: (u) => u.code, width: 120 },
          { key: 'name', header: 'Name', value: (u) => u.name, render: (u) => u.name },
          { key: 'status', header: 'Status', value: (u) => u.status, render: (u) => <StatusChip status={u.status} /> },
        ]}
      />
      {editing && (
        <MasterDialog<UnitForm>
          title={current ? 'Edit unit' : 'Add unit'}
          resolver={zodResolver(unitSchema)}
          defaults={{ code: current?.code ?? '', name: current?.name ?? '', status: current?.status ?? 'ACTIVE' }}
          invalidate="units"
          onClose={() => setEditing(null)}
          onSave={(v) => (current ? unitApi.update(current.id, { ...v, version: current.version }) : unitApi.create(v))}
          fields={({ control }) => (
            <>
              <FormTextField control={control} name="code" label="Code" required fullWidth helperText="e.g. STRIP, TAB, BTL" />
              <FormTextField control={control} name="name" label="Name" required fullWidth />
              {current && <FormSelect control={control} name="status" label="Status" options={STATUS_OPTIONS} fullWidth />}
            </>
          )}
        />
      )}
    </>
  );
}

// ------------------------------------------------------------ tax categories

function TaxCategoriesTab({ canManage }: { canManage: boolean }) {
  const ctx = useBusinessContext();
  const [editing, setEditing] = useState<TaxCategory | 'new' | null>(null);
  const { data, error, refetch } = useQuery({
    queryKey: ['tax-categories', ctx.selection?.organizationId], queryFn: taxCategoryApi.list, enabled: ctx.ready,
  });
  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (!data) return <TableSkeleton />;
  const current = editing === 'new' ? null : editing;

  return (
    <>
      <Alert severity="info" sx={{ mb: 2 }}>
        Within a state GST is split equally into CGST and SGST; between states the full rate is charged as IGST.
        A rate change applies to new documents only.
      </Alert>
      <DataTable<TaxCategory>
        rows={data}
        rowKey={(t) => t.id}
        onRowClick={canManage ? (t) => setEditing(t) : undefined}
        searchPlaceholder="Search GST categories"
        toolbar={canManage && <AddButton label="Add GST category" onClick={() => setEditing('new')} />}
        columns={[
          { key: 'code', header: 'Code', value: (t) => t.code, render: (t) => t.code, width: 110 },
          { key: 'name', header: 'Name', value: (t) => t.name, render: (t) => t.name },
          { key: 'type', header: 'Type', value: (t) => t.taxType, render: (t) => TAX_TYPES.find((x) => x.value === t.taxType)?.label ?? t.taxType },
          { key: 'rate', header: 'GST', align: 'right', value: (t) => t.gstRate, render: (t) => `${t.gstRate}%` },
          { key: 'split', header: 'CGST + SGST', align: 'right', render: (t) => `${t.cgstRate}% + ${t.sgstRate}%` },
          { key: 'cess', header: 'Cess', align: 'right', value: (t) => t.cessRate, render: (t) => `${t.cessRate}%` },
          { key: 'status', header: 'Status', value: (t) => t.status, render: (t) => <StatusChip status={t.status} /> },
        ]}
      />
      {editing && (
        <MasterDialog<TaxCategoryForm>
          title={current ? 'Edit GST category' : 'Add GST category'}
          resolver={zodResolver(taxCategorySchema)}
          defaults={{
            code: current?.code ?? '', name: current?.name ?? '', taxType: current?.taxType ?? 'TAXABLE',
            gstRate: current ? String(current.gstRate) : '', cessRate: current ? String(current.cessRate) : '',
            status: current?.status ?? 'ACTIVE',
          }}
          invalidate="tax-categories"
          onClose={() => setEditing(null)}
          onSave={(v) => {
            const input = { code: v.code, name: v.name, taxType: v.taxType, gstRate: Number(v.gstRate), cessRate: v.cessRate ? Number(v.cessRate) : 0, status: v.status };
            return current ? taxCategoryApi.update(current.id, { ...input, version: current.version }) : taxCategoryApi.create(input);
          }}
          fields={(form) => <TaxFields form={form} editing={!!current} />}
        />
      )}
    </>
  );
}

function TaxFields({ form, editing }: { form: UseFormReturn<TaxCategoryForm>; editing: boolean }) {
  const { control, setValue } = form;
  const taxType = useWatch({ control, name: 'taxType' });
  useEffect(() => {
    if (taxType !== 'TAXABLE') { setValue('gstRate', '0'); setValue('cessRate', ''); }
  }, [taxType, setValue]);
  return (
    <>
      <FormTextField control={control} name="code" label="Code" required fullWidth helperText="e.g. GST12" />
      <FormTextField control={control} name="name" label="Name" required fullWidth />
      <FormSelect control={control} name="taxType" label="Type" options={TAX_TYPES} fullWidth />
      <FormTextField control={control} name="gstRate" label="GST rate %" required fullWidth inputMode="decimal" disabled={taxType !== 'TAXABLE'} />
      <FormTextField control={control} name="cessRate" label="Cess %" fullWidth inputMode="decimal" disabled={taxType !== 'TAXABLE'} />
      {editing && <FormSelect control={control} name="status" label="Status" options={STATUS_OPTIONS} fullWidth />}
    </>
  );
}
