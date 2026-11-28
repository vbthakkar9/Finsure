import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Stack, TextField } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useSnackbar } from 'notistack';
import { z } from 'zod';
import { organizationApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { FormTextField, StateSelect } from '@/components/forms/FormFields';
import type { Organization } from '@/types/api';

const orgSchema = z.object({
  name: z.string().trim().min(2, 'Enter a name').max(200),
  displayName: z.string().max(200).optional(),
  email: z.string().trim().email('Enter a valid email').optional().or(z.literal('')),
  phone: z.string().max(20).optional(),
  website: z.string().max(200).optional(),
  addressLine1: z.string().max(200).optional(),
  addressLine2: z.string().max(200).optional(),
  city: z.string().max(100).optional(),
  stateCode: z.string().optional(),
  pincode: z.string().regex(/^$|^[1-9][0-9]{5}$/, 'Enter a 6-digit PIN code').optional(),
});
type OrgForm = z.infer<typeof orgSchema>;

function toForm(o: Organization): OrgForm {
  return {
    name: o.name, displayName: o.displayName ?? '', email: o.email ?? '', phone: o.phone ?? '', website: o.website ?? '',
    addressLine1: o.addressLine1 ?? '', addressLine2: o.addressLine2 ?? '', city: o.city ?? '', stateCode: o.stateCode ?? '', pincode: o.pincode ?? '',
  };
}

export function OrganizationPage() {
  const ctx = useBusinessContext();
  const orgId = ctx.selection?.organizationId ?? '';
  const { can } = usePermissions();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [createOpen, setCreateOpen] = useState(false);
  const org = useQuery({ queryKey: ['organization', orgId], queryFn: () => organizationApi.get(orgId), enabled: !!orgId });
  const modules = useQuery({ queryKey: ['modules', orgId], queryFn: () => organizationApi.modules(orgId), enabled: !!orgId });
  const { control, handleSubmit, reset, formState } = useForm<OrgForm>({ resolver: zodResolver(orgSchema), defaultValues: toForm({} as Organization) });
  useEffect(() => { if (org.data) reset(toForm(org.data)); }, [org.data, reset]);
  const canManage = can('ORG_MANAGE');

  const mutation = useMutation({
    mutationFn: (v: OrgForm) => organizationApi.update(orgId, { ...v, version: org.data!.version }),
    onSuccess: (updated) => {
      queryClient.setQueryData(['organization', orgId], updated);
      queryClient.invalidateQueries({ queryKey: ['onboarding-status'] });
      ctx.refresh();
      enqueueSnackbar('Organization updated', { variant: 'success' });
    },
  });

  if (org.error) return <ErrorState error={org.error} onRetry={org.refetch} />;
  if (org.isPending) return <TableSkeleton />;

  return (
    <>
      <PageHeader title="Organization" subtitle="Profile and enabled modules"
        actions={canManage && <Button startIcon={<AddIcon />} onClick={() => setCreateOpen(true)}>New organization</Button>} />
      <Stack spacing={3}>
        <Card>
          <CardHeader title="Profile" titleTypographyProps={{ variant: 'h6' }} />
          <CardContent>
            <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
              <Stack spacing={2} sx={{ maxWidth: 760 }}>
                {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                  <FormTextField control={control} name="name" label="Organization name" required disabled={!canManage} />
                  <FormTextField control={control} name="displayName" label="Display name" disabled={!canManage} />
                </Stack>
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                  <FormTextField control={control} name="email" label="Email" disabled={!canManage} />
                  <FormTextField control={control} name="phone" label="Phone" disabled={!canManage} />
                  <FormTextField control={control} name="website" label="Website" disabled={!canManage} />
                </Stack>
                <FormTextField control={control} name="addressLine1" label="Address line 1" disabled={!canManage} />
                <FormTextField control={control} name="addressLine2" label="Address line 2" disabled={!canManage} />
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
                  <FormTextField control={control} name="city" label="City" disabled={!canManage} />
                  <StateSelect control={control} name="stateCode" label="State" disabled={!canManage} />
                  <FormTextField control={control} name="pincode" label="PIN code" disabled={!canManage} />
                </Stack>
                {canManage && (
                  <Box><Button type="submit" variant="contained" disabled={!formState.isDirty || mutation.isPending}>Save changes</Button></Box>
                )}
              </Stack>
            </form>
          </CardContent>
        </Card>
        <Card>
          <CardHeader title="Modules" titleTypographyProps={{ variant: 'h6' }} subheader="Modules are enabled by your subscription plan" />
          <CardContent>
            <Stack direction="row" spacing={1} useFlexGap flexWrap="wrap">
              {(modules.data ?? []).map((m) => (
                <Chip key={m.code} label={m.available ? m.name : `${m.name} (planned)`}
                  color={m.enabled ? 'primary' : 'default'} variant={m.enabled ? 'filled' : 'outlined'} />
              ))}
            </Stack>
          </CardContent>
        </Card>
      </Stack>
      {createOpen && <CreateOrganizationDialog onClose={() => setCreateOpen(false)} />}
    </>
  );
}

function CreateOrganizationDialog({ onClose }: { onClose: () => void }) {
  const ctx = useBusinessContext();
  const { enqueueSnackbar } = useSnackbar();
  const [name, setName] = useState('');
  const mutation = useMutation({
    mutationFn: () => organizationApi.create(name.trim()),
    onSuccess: async (org) => {
      enqueueSnackbar(`Organization ${org.name} created`, { variant: 'success' });
      await ctx.refresh();
      ctx.selectOrganization(org.id);
      onClose();
    },
  });
  return (
    <Dialog open onClose={onClose} maxWidth="xs" fullWidth>
      <DialogTitle>New organization</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
          <TextField label="Organization name" value={name} onChange={(e) => setName(e.target.value)} autoFocus
            helperText="A separate business group with its own companies and stores" />
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" disabled={name.trim().length < 2 || mutation.isPending} onClick={() => mutation.mutate()}>Create</Button>
      </DialogActions>
    </Dialog>
  );
}
