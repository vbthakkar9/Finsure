import {
  Alert, Autocomplete, Box, Button, Card, CardContent, CardHeader, Grid, Stack, TextField, Typography,
} from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { Controller, useForm, useWatch } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { Link as RouterLink, useNavigate, useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { manufacturerApi, productApi, productCategoryApi, taxCategoryApi, unitApi, type ProductInput } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { applyServerErrors } from '@/api/formErrors';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { FormSelect, FormSwitch, FormTextField } from '@/components/forms/FormFields';
import { useDebouncedValue } from '@/components/tables/ServerDataTable';
import {
  DOSAGE_FORMS, PRESCRIPTION_SCHEDULES, PRODUCT_FIELDS, PRODUCT_TYPES, SCHEDULES, productSchema, toNumber, type ProductForm,
} from '@/validations/pharmacy';
import type { Manufacturer, Product } from '@/types/api';

const EMPTY: ProductForm = {
  code: '', name: '', genericName: '', composition: '', manufacturerId: '', categoryId: '', productType: 'MEDICINE',
  dosageForm: '', strength: '', packUnitId: '', baseUnitId: '', unitsPerPack: '1', allowLooseSale: false, hsnCode: '',
  taxCategoryId: '', mrp: '', purchasePrice: '', sellingPrice: '', ptr: '', pts: '', schedule: 'NONE',
  prescriptionRequired: false, barcode: '', status: 'ACTIVE',
};

const str = (v: number | string | null | undefined) => (v == null ? '' : String(v));

function toForm(p: Product): ProductForm {
  return {
    code: p.code, name: p.name, genericName: str(p.genericName), composition: str(p.composition),
    manufacturerId: str(p.manufacturerId), categoryId: str(p.categoryId), productType: p.productType,
    dosageForm: str(p.dosageForm), strength: str(p.strength), packUnitId: p.packUnitId, baseUnitId: p.baseUnitId,
    unitsPerPack: String(p.unitsPerPack), allowLooseSale: p.allowLooseSale, hsnCode: p.hsnCode,
    taxCategoryId: p.taxCategoryId, mrp: str(p.mrp), purchasePrice: str(p.purchasePrice), sellingPrice: str(p.sellingPrice),
    ptr: str(p.ptr), pts: str(p.pts), schedule: p.schedule, prescriptionRequired: p.prescriptionRequired, barcode: '',
    status: p.status,
  };
}

function toInput(v: ProductForm, version?: number): ProductInput {
  return {
    code: v.code || undefined, name: v.name, genericName: v.genericName || undefined, composition: v.composition || undefined,
    manufacturerId: v.manufacturerId || undefined, categoryId: v.categoryId || undefined, productType: v.productType,
    dosageForm: v.dosageForm || undefined, strength: v.strength || undefined, packUnitId: v.packUnitId,
    baseUnitId: v.baseUnitId, unitsPerPack: Number(v.unitsPerPack), allowLooseSale: v.allowLooseSale, hsnCode: v.hsnCode,
    taxCategoryId: v.taxCategoryId, mrp: Number(v.mrp), purchasePrice: toNumber(v.purchasePrice),
    sellingPrice: Number(v.sellingPrice), ptr: toNumber(v.ptr), pts: toNumber(v.pts), schedule: v.schedule,
    prescriptionRequired: v.prescriptionRequired || PRESCRIPTION_SCHEDULES.includes(v.schedule), status: v.status,
    barcode: v.barcode || undefined, version,
  };
}

/** Create (/products/new) or edit (/products/:productId/edit) a catalogue product. */
export function ProductFormPage() {
  const { productId } = useParams();
  const product = useQuery({ queryKey: ['product', productId], queryFn: () => productApi.get(productId!), enabled: !!productId });
  if (productId) {
    if (product.error) return <ErrorState error={product.error} onRetry={product.refetch} />;
    if (!product.data) return <TableSkeleton />;
    return <ProductEditor product={product.data} />;
  }
  return <ProductEditor />;
}

function ProductEditor({ product }: { product?: Product }) {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { can, loading } = usePermissions();
  const orgId = ctx.selection?.organizationId;
  const units = useQuery({ queryKey: ['units', orgId], queryFn: unitApi.list, enabled: ctx.ready });
  const taxes = useQuery({ queryKey: ['tax-categories', orgId], queryFn: taxCategoryApi.list, enabled: ctx.ready });
  const categories = useQuery({ queryKey: ['product-categories', orgId], queryFn: productCategoryApi.list, enabled: ctx.ready });

  const { control, handleSubmit, setError, setValue } = useForm<ProductForm>({
    resolver: zodResolver(productSchema),
    defaultValues: product ? toForm(product) : EMPTY,
  });
  const [schedule, name, unitsPerPack] = useWatch({ control, name: ['schedule', 'name', 'unitsPerPack'] });
  const forcedPrescription = PRESCRIPTION_SCHEDULES.includes(schedule);
  useEffect(() => {
    if (forcedPrescription) setValue('prescriptionRequired', true);
  }, [forcedPrescription, setValue]);

  const debouncedName = useDebouncedValue(name.trim(), 400);
  const similar = useQuery({
    queryKey: ['similar-products', orgId, debouncedName, product?.id],
    queryFn: () => productApi.similar(debouncedName, product?.id),
    enabled: ctx.ready && debouncedName.length >= 3 && debouncedName !== product?.name,
  });

  const mutation = useMutation({
    mutationFn: (v: ProductForm) => product ? productApi.update(product.id, toInput(v, product.version)) : productApi.create(toInput(v)),
    onSuccess: (saved) => {
      enqueueSnackbar(`Product ${saved.name} (${saved.code}) ${product ? 'saved' : 'created'}`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['products'] });
      queryClient.invalidateQueries({ queryKey: ['product', saved.id] });
      navigate(`/products/${saved.id}`);
    },
    onError: (e) => { applyServerErrors(e, setError, PRODUCT_FIELDS); },
  });

  const activeOrCurrent = <T extends { id: string; status: string }>(list: T[] | undefined, current?: string | null) =>
    (list ?? []).filter((x) => x.status === 'ACTIVE' || x.id === current);
  const unitOptions = activeOrCurrent(units.data, null).map((u) => ({ value: u.id, label: `${u.name} (${u.code})` }));
  const taxOptions = activeOrCurrent(taxes.data, product?.taxCategoryId)
    .map((t) => ({ value: t.id, label: `${t.name}${t.taxType === 'TAXABLE' ? ` · CGST ${t.cgstRate}% + SGST ${t.sgstRate}%` : ''}` }));
  const categoryOptions = [{ value: '', label: 'No category' }, ...activeOrCurrent(categories.data, product?.categoryId)
    .map((c) => ({ value: c.id, label: c.parentName ? `${c.parentName} › ${c.name}` : c.name }))];

  if (!loading && !can('PRODUCT_MANAGE')) {
    return <Alert severity="info">You can view products but not change them.</Alert>;
  }

  return (
    <>
      <PageHeader title={product ? `Edit ${product.name}` : 'Add product'}
        subtitle={product ? product.code : 'The product is shared by all stores; stores can set their own price later'} />
      <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
        <Stack spacing={2}>
          {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
          {(similar.data?.length ?? 0) > 0 && (
            <Alert severity="warning">
              Similar products already exist:{' '}
              {similar.data!.map((s, i) => (
                <span key={s.id}>{i > 0 && ', '}
                  <RouterLink to={`/products/${s.id}`}>{s.name}{s.strength ? ` ${s.strength}` : ''}</RouterLink>
                  {s.manufacturerName ? ` (${s.manufacturerName})` : ''}
                </span>
              ))}
            </Alert>
          )}
          <Section title="Identity">
            <Field><FormTextField control={control} name="name" label="Product (brand) name" required fullWidth /></Field>
            <Field><FormTextField control={control} name="code" label="Code" fullWidth helperText={product ? undefined : 'Leave empty to number automatically'} /></Field>
            <Field><FormTextField control={control} name="genericName" label="Generic name" fullWidth /></Field>
            <Field><FormTextField control={control} name="strength" label="Strength" placeholder="500 mg" fullWidth /></Field>
            <Field wide><FormTextField control={control} name="composition" label="Composition" fullWidth multiline minRows={2} /></Field>
          </Section>
          <Section title="Classification">
            <Field><ManufacturerPicker control={control} current={product ? { id: product.manufacturerId, name: product.manufacturerName } : undefined} /></Field>
            <Field><FormSelect control={control} name="categoryId" label="Category" options={categoryOptions} fullWidth /></Field>
            <Field><FormSelect control={control} name="productType" label="Product type" options={PRODUCT_TYPES} fullWidth /></Field>
            <Field><FormSelect control={control} name="dosageForm" label="Dosage form" options={[{ value: '', label: 'Not specified' }, ...DOSAGE_FORMS]} fullWidth /></Field>
          </Section>
          <Section title="Pack and units">
            <Field><FormSelect control={control} name="packUnitId" label="Pack unit" options={unitOptions} required fullWidth helperText="Unit of sale, e.g. Strip" /></Field>
            <Field><FormSelect control={control} name="baseUnitId" label="Base unit" options={unitOptions} required fullWidth helperText="Smallest unit, e.g. Tablet" /></Field>
            <Field><FormTextField control={control} name="unitsPerPack" label="Units per pack" required fullWidth inputMode="numeric" /></Field>
            <Field>{Number(unitsPerPack) > 1 && <FormSwitch control={control} name="allowLooseSale" label="Loose units can be sold" />}</Field>
          </Section>
          <Section title="GST">
            <Field><FormSelect control={control} name="taxCategoryId" label="GST category" options={taxOptions} required fullWidth /></Field>
            <Field><FormTextField control={control} name="hsnCode" label="HSN code" required fullWidth inputMode="numeric" /></Field>
          </Section>
          <Section title="Prices per pack">
            <Field><FormTextField control={control} name="mrp" label="MRP" required fullWidth inputMode="decimal" /></Field>
            <Field><FormTextField control={control} name="sellingPrice" label="Selling price" required fullWidth inputMode="decimal" helperText="At most the MRP" /></Field>
            <Field><FormTextField control={control} name="purchasePrice" label="Purchase price" fullWidth inputMode="decimal" /></Field>
            <Field><FormTextField control={control} name="ptr" label="PTR (price to retailer)" fullWidth inputMode="decimal" /></Field>
            <Field><FormTextField control={control} name="pts" label="PTS (price to stockist)" fullWidth inputMode="decimal" /></Field>
          </Section>
          <Section title="Regulation">
            <Field><FormSelect control={control} name="schedule" label="Schedule" options={SCHEDULES} fullWidth /></Field>
            <Field>
              <Box sx={{ pt: 1 }}>
                <FormSwitch control={control} name="prescriptionRequired" label="Prescription required" />
                {forcedPrescription && <Typography variant="caption" color="text.secondary" display="block">Always required for this schedule</Typography>}
              </Box>
            </Field>
            {product && <Field><FormSelect control={control} name="status" label="Status" options={[{ value: 'ACTIVE', label: 'Active' }, { value: 'INACTIVE', label: 'Inactive' }]} fullWidth /></Field>}
            {!product && <Field><FormTextField control={control} name="barcode" label="Barcode" fullWidth helperText="Optional; add more or generate one later" /></Field>}
          </Section>
          <Stack direction="row" spacing={1} justifyContent="flex-end">
            <Button onClick={() => navigate(product ? `/products/${product.id}` : '/products')} disabled={mutation.isPending}>Cancel</Button>
            <Button type="submit" variant="contained" disabled={mutation.isPending}>{product ? 'Save product' : 'Create product'}</Button>
          </Stack>
        </Stack>
      </form>
    </>
  );
}

function Section({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <Card variant="outlined">
      <CardHeader title={title} titleTypographyProps={{ variant: 'subtitle1', fontWeight: 600 }} sx={{ pb: 0 }} />
      <CardContent><Grid container spacing={2}>{children}</Grid></CardContent>
    </Card>
  );
}

function Field({ children, wide }: { children: React.ReactNode; wide?: boolean }) {
  return <Grid size={{ xs: 12, md: wide ? 12 : 6 }}>{children}</Grid>;
}

/** Searchable manufacturer field (the list can be long, so the server searches). */
function ManufacturerPicker({ control, current }: {
  control: ReturnType<typeof useForm<ProductForm>>['control'];
  current?: { id: string | null; name: string | null };
}) {
  const ctx = useBusinessContext();
  const [input, setInput] = useState('');
  const term = useDebouncedValue(input, 300);
  const options = useQuery({
    queryKey: ['manufacturers', ctx.selection?.organizationId, 'picker', term],
    queryFn: () => manufacturerApi.list({ q: term || undefined, status: 'ACTIVE', size: 20 }),
    enabled: ctx.ready,
  });
  const known = useMemo(() => {
    const list: Pick<Manufacturer, 'id' | 'name'>[] = options.data?.items ?? [];
    return current?.id && !list.some((m) => m.id === current.id) ? [...list, { id: current.id, name: current.name ?? '' }] : list;
  }, [options.data, current]);

  return (
    <Controller
      control={control}
      name="manufacturerId"
      render={({ field, fieldState }) => (
        <Autocomplete
          options={known}
          value={known.find((m) => m.id === field.value) ?? null}
          onChange={(_, m) => field.onChange(m?.id ?? '')}
          inputValue={input}
          onInputChange={(_, v) => setInput(v)}
          getOptionLabel={(m) => m.name}
          isOptionEqualToValue={(a, b) => a.id === b.id}
          filterOptions={(x) => x}
          loading={options.isFetching}
          noOptionsText="No manufacturer found. Add it under Product setup."
          renderInput={(params) => (
            <TextField {...params} label="Manufacturer" error={!!fieldState.error} helperText={fieldState.error?.message} />
          )}
        />
      )}
    />
  );
}
