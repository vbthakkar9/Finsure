import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Stack, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink, useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { platformApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useAuth } from '@/context/AuthContext';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { DataTable } from '@/components/tables/DataTable';
import { ReasonDialog } from '@/features/platform/shared';
import { formatDateTime, fromNow } from '@/utils/format';
import type { PlatformUserDetail, SessionInfo } from '@/types/api';

type Pending = 'lock' | 'grant' | 'revoke' | 'sessions' | null;

export function PlatformUserDetailPage() {
  const { userId = '' } = useParams();
  const { user: me } = useAuth();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [pending, setPending] = useState<Pending>(null);
  const { data: user, isPending, error, refetch } = useQuery({
    queryKey: ['platform-user', userId], queryFn: () => platformApi.user(userId), staleTime: 0,
  });
  const done = (message: string) => (updated?: PlatformUserDetail | unknown) => {
    setPending(null);
    if (updated && typeof updated === 'object' && 'email' in updated) queryClient.setQueryData(['platform-user', userId], updated);
    else queryClient.invalidateQueries({ queryKey: ['platform-user', userId] });
    queryClient.invalidateQueries({ queryKey: ['platform-users'] });
    enqueueSnackbar(message, { variant: 'success' });
  };
  const failed = (e: unknown) => { setPending(null); enqueueSnackbar(errorMessage(e), { variant: 'error' }); };
  const lock = useMutation({ mutationFn: (reason: string) => platformApi.lockUser(userId, reason || undefined), onSuccess: done('Account locked and signed out'), onError: failed });
  const unlock = useMutation({ mutationFn: () => platformApi.unlockUser(userId), onSuccess: done('Account unlocked'), onError: failed });
  const reset = useMutation({ mutationFn: () => platformApi.sendPasswordReset(userId), onSuccess: done('Password reset link sent'), onError: failed });
  const grant = useMutation({ mutationFn: () => platformApi.grantPlatformAdmin(userId), onSuccess: done('Platform administration granted'), onError: failed });
  const revoke = useMutation({ mutationFn: () => platformApi.revokePlatformAdmin(userId), onSuccess: done('Platform administration removed'), onError: failed });
  const endSessions = useMutation({ mutationFn: () => platformApi.revokeSessions(userId), onSuccess: done('All sessions ended'), onError: failed });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending) return <TableSkeleton />;
  const self = me?.userId === user.id;

  return (
    <>
      <PageHeader title={user.fullName ?? user.email} subtitle={`${user.email}${user.mobile ? ` · ${user.mobile}` : ''}`}
        actions={<Stack direction="row" spacing={1} alignItems="center">
          {user.platformAdmin && <Chip size="small" color="secondary" label="Platform admin" />}
          <StatusChip status={user.status} />
        </Stack>} />
      {user.status === 'PENDING' && (
        <Alert severity="info" sx={{ mb: 2 }}>This person has not chosen a password yet. Resend the set-password link from the tenant page.</Alert>
      )}
      <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', lg: '1fr 2fr' }, mb: 2 }}>
        <Card>
          <CardHeader title="Account" titleTypographyProps={{ variant: 'h6' }}
            subheader={`Created ${formatDateTime(user.createdAt)} · last sign-in ${user.lastLoginAt ? fromNow(user.lastLoginAt) : 'never'}`} />
          <CardContent>
            <Stack spacing={1} alignItems="flex-start">
              {user.status === 'ACTIVE' && <Button onClick={() => reset.mutate()} disabled={reset.isPending}>Send password reset link</Button>}
              {user.status === 'ACTIVE' && !self && <Button color="error" onClick={() => setPending('lock')}>Lock account</Button>}
              {user.status === 'LOCKED' && <Button variant="contained" onClick={() => unlock.mutate()} disabled={unlock.isPending}>Unlock account</Button>}
              {!user.platformAdmin && user.status === 'ACTIVE' && <Button onClick={() => setPending('grant')}>Make platform administrator</Button>}
              {user.platformAdmin && !self && <Button color="warning" onClick={() => setPending('revoke')}>Remove platform administration</Button>}
              {self && <Typography variant="caption" color="text.secondary">You cannot lock yourself or remove your own administration.</Typography>}
            </Stack>
          </CardContent>
        </Card>
        <Box>
          <Typography variant="h6" sx={{ mb: 1 }}>Organizations</Typography>
          <DataTable rows={user.memberships} rowKey={(m) => m.organizationId} emptyMessage="Not a member of any organization"
            columns={[
              {
                key: 'tenant', header: 'Tenant', value: (m) => m.tenantName,
                render: (m) => <Button component={RouterLink} to={`/platform/tenants/${m.tenantId}`} size="small">{m.tenantName}</Button>,
              },
              { key: 'org', header: 'Organization', value: (m) => m.organizationName, render: (m) => <>{m.organizationName} {m.owner && <Chip size="small" label="Owner" sx={{ ml: 0.5 }} />}</> },
              { key: 'status', header: 'Membership', value: (m) => m.status, render: (m) => <StatusChip status={m.status} /> },
            ]} />
        </Box>
      </Box>
      <Stack direction="row" alignItems="center" justifyContent="space-between" sx={{ mb: 1 }}>
        <Typography variant="h6">Active sessions</Typography>
        {user.sessions.length > 0 && <Button color="warning" onClick={() => setPending('sessions')}>Sign out everywhere</Button>}
      </Stack>
      <DataTable<SessionInfo> rows={user.sessions} rowKey={(s) => s.handle} emptyMessage="No active sessions"
        columns={[
          { key: 'agent', header: 'Device', value: (s) => s.userAgent ?? '', render: (s) => <Typography variant="body2" sx={{ maxWidth: 420 }} noWrap title={s.userAgent ?? ''}>{s.userAgent ?? 'Unknown'}</Typography> },
          { key: 'ip', header: 'IP address', value: (s) => s.ipAddress ?? '', render: (s) => s.ipAddress ?? '-' },
          { key: 'seen', header: 'Last active', value: (s) => s.lastAccessedAt, render: (s) => fromNow(s.lastAccessedAt) },
        ]} />

      <ReasonDialog open={pending === 'lock'} title="Lock account" confirmLabel="Lock" busy={lock.isPending}
        message="The person is signed out everywhere and cannot sign in until the account is unlocked."
        onConfirm={(r) => lock.mutate(r)} onClose={() => setPending(null)} />
      <ConfirmDialog open={pending === 'grant'} title="Make platform administrator" confirmLabel="Grant" busy={grant.isPending}
        message={`${user.email} will be able to manage every tenant, plan and user on the platform.`}
        onConfirm={() => grant.mutate()} onClose={() => setPending(null)} />
      <ConfirmDialog open={pending === 'revoke'} title="Remove platform administration" confirmLabel="Remove" destructive busy={revoke.isPending}
        message={`${user.email} loses access to the platform console on the next request.`}
        onConfirm={() => revoke.mutate()} onClose={() => setPending(null)} />
      <ConfirmDialog open={pending === 'sessions'} title="Sign out everywhere" confirmLabel="Sign out" destructive busy={endSessions.isPending}
        message="All sessions of this person end now." onConfirm={() => endSessions.mutate()} onClose={() => setPending(null)} />
    </>
  );
}
