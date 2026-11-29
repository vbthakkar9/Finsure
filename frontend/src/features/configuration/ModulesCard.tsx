import {
  Alert, Box, Card, CardContent, CardHeader, Chip, Divider, Stack, Switch, Tooltip, Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useSnackbar } from 'notistack';
import { moduleApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import type { FeatureInfo, ModuleInfo } from '@/types/api';

/** Why a module switch cannot be used, or null when it can. */
export function moduleLockReason(m: ModuleInfo, canManage: boolean): string | null {
  if (m.core) return 'Part of the platform, always on';
  if (!m.available) return 'Planned, not available yet';
  if (!m.inPlan && !m.enabled) return 'Not included in your subscription plan';
  if (!canManage) return 'You do not have permission to change modules';
  return null;
}

export function featureLockReason(f: FeatureInfo, canManage: boolean): string | null {
  if (!f.moduleEnabled) return 'Enable the module first';
  if (!canManage) return 'You do not have permission to change features';
  return null;
}

type Pending = { kind: 'module'; item: ModuleInfo } | { kind: 'feature'; item: FeatureInfo };

/**
 * Module enablement and optional features of an organization. Turning something off keeps all
 * data; staff lose access to it on their next action.
 */
export function ModulesCard({ orgId, canManage }: { orgId: string; canManage: boolean }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [confirm, setConfirm] = useState<Pending | null>(null);
  const modules = useQuery({ queryKey: ['modules', orgId], queryFn: () => moduleApi.list(orgId), enabled: !!orgId, staleTime: 0 });
  const features = useQuery({ queryKey: ['features', orgId], queryFn: () => moduleApi.features(orgId), enabled: !!orgId, staleTime: 0 });

  const toggle = useMutation({
    mutationFn: ({ target, enabled }: { target: Pending; enabled: boolean }): Promise<ModuleInfo | FeatureInfo> => target.kind === 'module'
      ? moduleApi.set(orgId, target.item.code, enabled)
      : moduleApi.setFeature(orgId, target.item.code, enabled),
    onSuccess: (_, { target, enabled }) => {
      setConfirm(null);
      // Permissions, settings and navigation all depend on enabled modules and features.
      queryClient.invalidateQueries();
      enqueueSnackbar(`${target.item.name} turned ${enabled ? 'on' : 'off'}`, { variant: 'success' });
    },
    onError: (e) => { setConfirm(null); enqueueSnackbar(errorMessage(e), { variant: 'error' }); },
  });

  const request = (target: Pending, enabled: boolean) => {
    if (enabled) toggle.mutate({ target, enabled });
    else setConfirm(target);
  };

  if (modules.error) return <ErrorState error={modules.error} onRetry={modules.refetch} />;
  if (features.error) return <ErrorState error={features.error} onRetry={features.refetch} />;
  if (modules.isPending || features.isPending) return <TableSkeleton rows={3} />;

  return (
    <Card>
      <CardHeader title="Modules and features" titleTypographyProps={{ variant: 'h6' }}
        subheader="Modules included in your plan can be turned on or off. Turning something off keeps its data." />
      <CardContent>
        <Stack spacing={2} divider={<Divider flexItem />}>
          {modules.data.map((m) => {
            const lock = moduleLockReason(m, canManage);
            const moduleFeatures = features.data.filter((f) => f.moduleCode === m.code);
            return (
              <Box key={m.code}>
                <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }}>
                  <Box sx={{ flex: 1 }}>
                    <Typography variant="subtitle1" fontWeight={600}>
                      {m.name}
                      {m.core && <Chip size="small" label="Core" sx={{ ml: 1 }} />}
                      {!m.available && <Chip size="small" variant="outlined" label="Planned" sx={{ ml: 1 }} />}
                      {m.available && !m.core && !m.inPlan && <Chip size="small" variant="outlined" color="warning" label="Not in plan" sx={{ ml: 1 }} />}
                    </Typography>
                    {m.description && <Typography variant="body2" color="text.secondary">{m.description}</Typography>}
                  </Box>
                  <Stack direction="row" alignItems="center" spacing={0.5}>
                    <Typography variant="body2" color="text.secondary">{m.enabled ? 'On' : 'Off'}</Typography>
                    <Tooltip title={lock ?? ''} describeChild>
                      <span>
                        <Switch checked={m.enabled} disabled={!!lock || toggle.isPending}
                          slotProps={{ input: { 'aria-label': `${m.name} module` } }}
                          onChange={(e) => request({ kind: 'module', item: m }, e.target.checked)} />
                      </span>
                    </Tooltip>
                  </Stack>
                </Stack>
                {moduleFeatures.length > 0 && (
                  <Stack spacing={1} sx={{ mt: 1.5, pl: { sm: 2 } }}>
                    {moduleFeatures.map((f) => {
                      const flock = featureLockReason(f, canManage);
                      return (
                        <Stack key={f.code} direction="row" spacing={1} alignItems="center">
                          <Box sx={{ flex: 1 }}>
                            <Typography variant="body2" fontWeight={600}>{f.name}</Typography>
                            {f.description && <Typography variant="caption" color="text.secondary">{f.description}</Typography>}
                          </Box>
                          <Tooltip title={flock ?? ''} describeChild>
                            <span>
                              <Switch checked={f.enabled} disabled={!!flock || toggle.isPending}
                                slotProps={{ input: { 'aria-label': `${f.name} feature` } }}
                                onChange={(e) => request({ kind: 'feature', item: f }, e.target.checked)} />
                            </span>
                          </Tooltip>
                        </Stack>
                      );
                    })}
                  </Stack>
                )}
              </Box>
            );
          })}
        </Stack>
        {!canManage && <Alert severity="info" sx={{ mt: 2 }}>Only the owner or an administrator can change modules and features.</Alert>}
      </CardContent>
      <ConfirmDialog open={!!confirm} destructive busy={toggle.isPending}
        title={`Turn off ${confirm?.item.name ?? ''}`}
        message={confirm?.kind === 'module'
          ? `Staff lose access to ${confirm.item.name} and its settings on their next action. Its data is kept and comes back when you turn it on again.`
          : `New ${confirm?.item.name.toLowerCase() ?? ''} can no longer be added or reactivated. Existing records are kept.`}
        confirmLabel="Turn off"
        onConfirm={() => confirm && toggle.mutate({ target: confirm, enabled: false })}
        onClose={() => setConfirm(null)} />
    </Card>
  );
}
