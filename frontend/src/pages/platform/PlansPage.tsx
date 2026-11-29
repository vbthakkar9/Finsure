import { Alert, Box, Button, Checkbox, Chip, Dialog, DialogActions, DialogContent, DialogTitle, FormControlLabel, FormGroup, FormLabel, Stack, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { Controller, useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useSnackbar } from 'notistack';
import { z } from 'zod';
import { platformApi, type PlanInput } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { PageHeader } from '@/components/common/PageHeader';
import { EmptyState, ErrorState, TableSkeleton } from '@/components/common/States';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { DataTable } from '@/components/tables/DataTable';
import { FormSelect, FormSwitch, FormTextField } from '@/components/forms/FormFields';
import { formatMoney, limitLabel } from '@/features/platform/shared';
import type { ModuleOption, Plan } from '@/types/api';

export function PlansPage() {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [editing, setEditing] = useState<Plan | 'new' | null>(null);
  const [deleting, setDeleting] = useState<Plan | null>(null);
  const plans = useQuery({ queryKey: ['platform-plans'], queryFn: platformApi.plans, staleTime: 0 });
  const remove = useMutation({
    mutationFn: (p: Plan) => platformApi.deletePlan(p.id),
    onSuccess: () => { setDeleting(null); queryClient.invalidateQueries({ queryKey: ['platform-plans'] }); enqueueSnackbar('Plan deleted', { variant: 'info' }); },
    onError: (e) => { setDeleting(null); enqueueSnackbar(errorMessage(e), { variant: 'error' }); },
  });

  return (
    <>
      <PageHeader title="Plans" subtitle="Subscription plans: limits, price and included modules"
        actions={<Button variant="contained" startIcon={<AddIcon />} onClick={() => setEditing('new')}>New plan</Button>} />
      {plans.error ? <ErrorState error={plans.error} onRetry={plans.refetch} /> : plans.isPending ? <TableSkeleton /> : plans.data.length === 0 ? (
        <EmptyState title="No plans yet" description="Create a plan before creating tenants." action={<Button variant="contained" onClick={() => setEditing('new')}>New plan</Button>} />
      ) : (
        <DataTable<Plan> rows={plans.data} rowKey={(p) => p.id} onRowClick={(p) => setEditing(p)}
          columns={[
            {
              key: 'name', header: 'Plan', value: (p) => `${p.name} ${p.code}`,
              render: (p) => (
                <Box>
                  <Typography variant="body2" fontWeight={600}>{p.name} {!p.active && <Chip size="small" label="Inactive" sx={{ ml: 0.5 }} />}</Typography>
                  <Typography variant="caption" color="text.secondary">{p.code}</Typography>
                </Box>
              ),
            },
            { key: 'price', header: 'Price', align: 'right', value: (p) => p.price, render: (p) => `${formatMoney(p.price, p.currencyCode)} / ${p.billingPeriod.toLowerCase()}` },
            {
              key: 'limits', header: 'Limits', value: () => '',
              render: (p) => <Typography variant="caption">{limitLabel(p.maxStores)} stores · {limitLabel(p.maxUsers)} users · {limitLabel(p.maxCompanies)} companies</Typography>,
            },
            { key: 'modules', header: 'Modules', value: (p) => p.modules.join(' '), render: (p) => p.modules.join(', ') },
            { key: 'tenants', header: 'Tenants', align: 'right', value: (p) => p.tenantsUsing, render: (p) => p.tenantsUsing },
            {
              key: 'actions', header: '', align: 'right',
              render: (p) => p.tenantsUsing === 0 && (
                <Button size="small" color="error" onClick={(e) => { e.stopPropagation(); setDeleting(p); }}>Delete</Button>
              ),
            },
          ]} />
      )}
      {editing && <PlanDialog plan={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      <ConfirmDialog open={!!deleting} title="Delete plan" destructive busy={remove.isPending} confirmLabel="Delete"
        message={`${deleting?.name ?? ''} has never been used and will be deleted.`}
        onConfirm={() => deleting && remove.mutate(deleting)} onClose={() => setDeleting(null)} />
    </>
  );
}

const limit = z.string().trim().regex(/^$|^[1-9][0-9]{0,6}$/, 'A whole number from 1, or empty for unlimited');
const planSchema = z.object({
  code: z.string().trim().regex(/^$|^[A-Za-z][A-Za-z0-9_]{1,49}$/, 'Letters, digits and _ (starting with a letter)'),
  name: z.string().trim().min(2, 'Enter a name').max(100),
  description: z.string().max(500),
  maxOrganizations: limit, maxCompanies: limit, maxStores: limit, maxUsers: limit, storageLimitMb: limit,
  price: z.string().trim().regex(/^\d+(\.\d{1,2})?$/, 'Enter the price'),
  billingPeriod: z.enum(['MONTHLY', 'QUARTERLY', 'YEARLY']),
  modules: z.array(z.string()),
  active: z.boolean(),
});
type PlanForm = z.infer<typeof planSchema>;

const LIMITS: { name: 'maxOrganizations' | 'maxCompanies' | 'maxStores' | 'maxUsers' | 'storageLimitMb'; label: string }[] = [
  { name: 'maxOrganizations', label: 'Organizations' }, { name: 'maxCompanies', label: 'Companies' },
  { name: 'maxStores', label: 'Stores' }, { name: 'maxUsers', label: 'Users' }, { name: 'storageLimitMb', label: 'Storage (MB)' },
];

/** Selectable modules: core modules are always included, planned ones cannot be sold yet. */
export function selectableModules(modules: ModuleOption[]) {
  return modules.map((m) => ({ ...m, locked: m.core || !m.available }));
}

function PlanDialog({ plan, onClose }: { plan: Plan | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const modules = useQuery({ queryKey: ['platform-modules'], queryFn: platformApi.modules });
  const text = (v: number | null | undefined) => (v == null ? '' : String(v));
  const { control, handleSubmit } = useForm<PlanForm>({
    resolver: zodResolver(planSchema),
    defaultValues: {
      code: plan?.code ?? '', name: plan?.name ?? '', description: plan?.description ?? '',
      maxOrganizations: text(plan?.maxOrganizations), maxCompanies: text(plan?.maxCompanies), maxStores: text(plan?.maxStores),
      maxUsers: text(plan?.maxUsers), storageLimitMb: text(plan?.storageLimitMb), price: plan ? String(plan.price) : '',
      billingPeriod: (plan && ['MONTHLY', 'QUARTERLY', 'YEARLY'].includes(plan.billingPeriod) ? plan.billingPeriod : 'YEARLY') as PlanForm['billingPeriod'],
      modules: plan?.modules ?? ['PHARMACY'], active: plan?.active ?? true,
    },
  });
  const save = useMutation({
    mutationFn: (v: PlanForm) => {
      const n = (s: string) => (s.trim() ? Number(s) : null);
      const input: PlanInput = {
        code: v.code.trim() ? v.code.trim().toUpperCase() : undefined, name: v.name.trim(), description: v.description.trim() || undefined,
        maxOrganizations: n(v.maxOrganizations), maxCompanies: n(v.maxCompanies), maxStores: n(v.maxStores),
        maxUsers: n(v.maxUsers), storageLimitMb: n(v.storageLimitMb), price: Number(v.price), billingPeriod: v.billingPeriod,
        modules: v.modules, active: v.active, version: plan?.version,
      };
      return plan ? platformApi.updatePlan(plan.id, input) : platformApi.createPlan(input);
    },
    onSuccess: (saved) => {
      queryClient.invalidateQueries({ queryKey: ['platform-plans'] });
      enqueueSnackbar(`${saved.name} saved`, { variant: 'success' });
      onClose();
    },
  });

  return (
    <Dialog open onClose={save.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <form noValidate onSubmit={handleSubmit((v) => save.mutate(v))}>
        <DialogTitle>{plan ? `Edit ${plan.name}` : 'New plan'}</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {save.error && <Alert severity="error">{errorMessage(save.error)}</Alert>}
            {plan && plan.tenantsUsing > 0 && (
              <Alert severity="info">{plan.tenantsUsing} tenant(s) use this plan. Changed limits and modules apply to them immediately.</Alert>
            )}
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="name" label="Name" required fullWidth />
              <FormTextField control={control} name="code" label="Code" fullWidth disabled={!!plan}
                helperText={plan ? 'Cannot be changed' : 'Generated from the name when empty'} />
            </Stack>
            <FormTextField control={control} name="description" label="Description" />
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <FormTextField control={control} name="price" label="Price (INR)" inputMode="decimal" fullWidth />
              <FormSelect control={control} name="billingPeriod" label="Billing period" fullWidth
                options={[{ value: 'MONTHLY', label: 'Monthly' }, { value: 'QUARTERLY', label: 'Quarterly' }, { value: 'YEARLY', label: 'Yearly' }]} />
            </Stack>
            <Typography variant="subtitle2">Limits <Typography component="span" variant="caption" color="text.secondary">(empty = unlimited)</Typography></Typography>
            <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr 1fr', sm: 'repeat(3, 1fr)' } }}>
              {LIMITS.map((l) => <FormTextField key={l.name} control={control} name={l.name} label={l.label} inputMode="numeric" />)}
            </Box>
            <Controller control={control} name="modules" render={({ field }) => (
              <Box>
                <FormLabel component="legend" sx={{ typography: 'subtitle2', color: 'text.primary' }}>Modules</FormLabel>
                <FormGroup>
                  {selectableModules(modules.data ?? []).map((m) => (
                    <FormControlLabel key={m.code} disabled={m.locked}
                      label={`${m.name}${m.core ? ' (always included)' : !m.available ? ' (planned)' : ''}`}
                      control={<Checkbox checked={m.core || field.value.includes(m.code)}
                        onChange={(e) => field.onChange(e.target.checked ? [...field.value, m.code] : field.value.filter((c) => c !== m.code))} />} />
                  ))}
                </FormGroup>
              </Box>
            )} />
            <FormSwitch control={control} name="active" label="Active (can be chosen for new tenants and renewals)" />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={save.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={save.isPending}>Save plan</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
