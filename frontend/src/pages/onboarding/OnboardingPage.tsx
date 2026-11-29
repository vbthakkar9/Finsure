import { Alert, Box, Button, Card, CardContent, CardHeader, Divider, IconButton, List, ListItem, ListItemIcon, ListItemText, Stack, Tooltip, Typography } from '@mui/material';
import CheckCircleIcon from '@mui/icons-material/CheckCircle';
import RadioButtonUncheckedIcon from '@mui/icons-material/RadioButtonUnchecked';
import AddIcon from '@mui/icons-material/Add';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import { zodResolver } from '@hookform/resolvers/zod';
import { useFieldArray, useForm } from 'react-hook-form';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { z } from 'zod';
import { onboardingApi, organizationApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StoreFormFields, EMPTY_STORE } from '@/features/stores/StoreFormFields';
import { compact, storeDetailsSchema } from '@/validations/schemas';

const STEP_LINKS: Record<string, string> = {
  ORGANIZATION_PROFILE: '/organization',
  GST_REGISTRATION: '/organization',
  STORES: '/onboarding',
  INVOICE_PREFIX: '/settings',
};

const wizardSchema = z.object({ stores: z.array(z.object({ store: storeDetailsSchema })).min(1) });
type WizardForm = z.infer<typeof wizardSchema>;

/** Multi-store onboarding: add several stores in one step. Each store uses the GSTIN of its state. */
export function OnboardingPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const orgId = ctx.selection?.organizationId;
  const status = useQuery({ queryKey: ['onboarding-status', orgId], queryFn: onboardingApi.status, enabled: ctx.ready });
  const gst = useQuery({ queryKey: ['gst', orgId], queryFn: () => organizationApi.gstRegistrations(orgId!), enabled: ctx.ready && !!orgId });

  const { control, handleSubmit, reset } = useForm<WizardForm>({
    resolver: zodResolver(wizardSchema),
    defaultValues: { stores: [{ store: EMPTY_STORE }] },
  });
  const { fields, append, remove } = useFieldArray({ control, name: 'stores' });

  const mutation = useMutation({
    mutationFn: (v: WizardForm) =>
      onboardingApi.addStores(v.stores.map((s) => compact({ ...s.store, gstRegistrationId: s.store.gstRegistrationId || undefined }))),
    onSuccess: async (result) => {
      enqueueSnackbar(`${result.stores.length} store${result.stores.length === 1 ? '' : 's'} added`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['onboarding-status'] });
      queryClient.invalidateQueries({ queryKey: ['stores'] });
      queryClient.invalidateQueries({ queryKey: ['dashboard'] });
      await ctx.refresh();
      reset();
    },
  });

  if (status.error) return <ErrorState error={status.error} onRetry={status.refetch} />;
  if (status.isPending) return <TableSkeleton />;

  return (
    <>
      <PageHeader title="Onboarding" subtitle="Set up your organization and add your stores" />
      <Box sx={{ display: 'grid', gap: 3, gridTemplateColumns: { xs: '1fr', lg: '320px 1fr' }, alignItems: 'start' }}>
        <Card>
          <CardHeader title="Setup checklist" titleTypographyProps={{ variant: 'h6' }}
            subheader={`${status.data!.stores} stores · ${status.data!.gstRegistrations} GSTINs`} />
          <List dense>
            {status.data!.steps.map((step) => (
              <ListItem key={step.key} secondaryAction={!step.done && STEP_LINKS[step.key] !== '/onboarding' &&
                <Button size="small" onClick={() => navigate(STEP_LINKS[step.key])}>Open</Button>}>
                <ListItemIcon sx={{ minWidth: 36 }}>
                  {step.done ? <CheckCircleIcon color="success" fontSize="small" /> : <RadioButtonUncheckedIcon color="disabled" fontSize="small" />}
                </ListItemIcon>
                <ListItemText primary={step.label} />
              </ListItem>
            ))}
          </List>
          {can('USER_MANAGE') && (
            <>
              <Divider />
              <CardContent>
                <Typography variant="subtitle2">Invite your team (optional)</Typography>
                <Typography variant="body2" color="text.secondary" sx={{ mb: 1 }}>
                  Give pharmacists and counter staff access to the stores they work in.
                </Typography>
                <Button size="small" variant="outlined" onClick={() => navigate('/users')}>Invite users</Button>
              </CardContent>
            </>
          )}
        </Card>

        <Card>
          <CardHeader title="Add stores" titleTypographyProps={{ variant: 'h6' }}
            subheader="All stores below are created together. If one fails, none are created." />
          <CardContent>
            <form onSubmit={handleSubmit((v) => mutation.mutate(v))} noValidate>
              <Stack spacing={3}>
                {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
                {fields.map((field, index) => (
                  <Box key={field.id}>
                    <Stack direction="row" alignItems="center" justifyContent="space-between" sx={{ mb: 1.5 }}>
                      <Typography variant="subtitle2">Store {index + 1}</Typography>
                      {fields.length > 1 && (
                        <Tooltip title="Remove">
                          <IconButton size="small" onClick={() => remove(index)} aria-label={`Remove store ${index + 1}`}><DeleteOutlineIcon /></IconButton>
                        </Tooltip>
                      )}
                    </Stack>
                    <StoreFormFields control={control} prefix={`stores.${index}.store`} gstRegistrations={gst.data} />
                    {index < fields.length - 1 && <Divider sx={{ mt: 3 }} />}
                  </Box>
                ))}
                <Stack direction="row" spacing={1}>
                  <Button startIcon={<AddIcon />} disabled={fields.length >= 25}
                    onClick={() => append({ store: EMPTY_STORE })}>
                    Add another store
                  </Button>
                  <Box sx={{ flex: 1 }} />
                  <Button type="submit" variant="contained" disabled={mutation.isPending}>
                    {mutation.isPending ? 'Creating…' : `Create ${fields.length} store${fields.length > 1 ? 's' : ''}`}
                  </Button>
                </Stack>
              </Stack>
            </form>
          </CardContent>
        </Card>
      </Box>
    </>
  );
}

