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
import type { ModuleInfo } from '@/types/api';

/** Why a module switch cannot be used, or null when it can. */
export function moduleLockReason(m: ModuleInfo, canManage: boolean): string | null {
  if (m.core) return 'Part of the platform, always on';
  if (!m.available) return 'Planned, not available yet';
  if (!m.inPlan && !m.enabled) return 'Not included in your subscription plan';
  if (!canManage) return 'You do not have permission to change modules';
  return null;
}

/**
 * Module enablement of an organization. Turning a module off keeps all its data; staff lose
 * access to it on their next action.
 */
export function ModulesCard({ orgId, canManage }: { orgId: string; canManage: boolean }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [confirm, setConfirm] = useState<ModuleInfo | null>(null);
  const modules = useQuery({ queryKey: ['modules', orgId], queryFn: () => moduleApi.list(orgId), enabled: !!orgId, staleTime: 0 });

  const toggle = useMutation({
    mutationFn: ({ module, enabled }: { module: ModuleInfo; enabled: boolean }) => moduleApi.set(orgId, module.code, enabled),
    onSuccess: (_, { module, enabled }) => {
      setConfirm(null);
      // Permissions, settings and navigation all depend on enabled modules.
      queryClient.invalidateQueries();
      enqueueSnackbar(`${module.name} turned ${enabled ? 'on' : 'off'}`, { variant: 'success' });
    },
    onError: (e) => { setConfirm(null); enqueueSnackbar(errorMessage(e), { variant: 'error' }); },
  });

  const request = (module: ModuleInfo, enabled: boolean) => {
    if (enabled) toggle.mutate({ module, enabled });
    else setConfirm(module);
  };

  if (modules.error) return <ErrorState error={modules.error} onRetry={modules.refetch} />;
  if (modules.isPending) return <TableSkeleton rows={3} />;

  return (
    <Card>
      <CardHeader title="Modules" titleTypographyProps={{ variant: 'h6' }}
        subheader="Modules included in your plan can be turned on or off. Turning a module off keeps its data." />
      <CardContent>
        <Stack spacing={2} divider={<Divider flexItem />}>
          {modules.data.map((m) => {
            const lock = moduleLockReason(m, canManage);
            return (
              <Stack key={m.code} direction={{ xs: 'column', sm: 'row' }} spacing={1} alignItems={{ sm: 'center' }}>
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
                        onChange={(e) => request(m, e.target.checked)} />
                    </span>
                  </Tooltip>
                </Stack>
              </Stack>
            );
          })}
        </Stack>
        {!canManage && <Alert severity="info" sx={{ mt: 2 }}>Only the owner or an administrator can change modules.</Alert>}
      </CardContent>
      <ConfirmDialog open={!!confirm} destructive busy={toggle.isPending}
        title={`Turn off ${confirm?.name ?? ''}`}
        message={`Staff lose access to ${confirm?.name ?? ''} and its settings on their next action. Its data is kept and comes back when you turn it on again.`}
        confirmLabel="Turn off"
        onConfirm={() => confirm && toggle.mutate({ module: confirm, enabled: false })}
        onClose={() => setConfirm(null)} />
    </Card>
  );
}
