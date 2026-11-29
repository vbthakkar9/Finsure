import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Grid, IconButton, Stack, Tooltip, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import DeleteOutlineIcon from '@mui/icons-material/DeleteOutline';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { memberApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { DataTable } from '@/components/tables/DataTable';
import { EMPTY_ROLE_SCOPE, RoleScopeFields, isRoleScopeComplete, type RoleScopeValue } from '@/features/users/RoleScopeFields';
import { formatDateTime, fromNow } from '@/utils/format';
import type { MemberDetail, RoleAssignment, SessionInfo } from '@/types/api';

type PendingAction = 'suspend' | 'reactivate' | 'remove' | null;

const SCOPE_CHIP: Record<string, string> = { ORGANIZATION: 'Organization', COMPANY: 'Company', STORE: 'Store' };

export function UserDetailPage() {
  const { userId = '' } = useParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { can } = usePermissions();
  const [action, setAction] = useState<PendingAction>(null);
  const [assignOpen, setAssignOpen] = useState(false);
  const [revoking, setRevoking] = useState<RoleAssignment | null>(null);
  const { data, isPending, error, refetch } = useQuery({ queryKey: ['member', userId], queryFn: () => memberApi.get(userId) });

  const onUpdated = (detail: MemberDetail) => {
    queryClient.setQueryData(['member', userId], detail);
    queryClient.invalidateQueries({ queryKey: ['members'] });
  };
  const status = useMutation({
    mutationFn: async (a: Exclude<PendingAction, null>) => {
      if (a === 'suspend') return memberApi.suspend(userId);
      if (a === 'reactivate') return memberApi.reactivate(userId);
      await memberApi.remove(userId);
      return null;
    },
    onSuccess: (detail, a) => {
      setAction(null);
      queryClient.invalidateQueries({ queryKey: ['members'] });
      if (a === 'remove') {
        enqueueSnackbar('Member removed from the organization', { variant: 'info' });
        navigate('/users', { replace: true });
        return;
      }
      if (detail) onUpdated(detail);
      enqueueSnackbar(a === 'suspend' ? 'Member suspended. Their access ends immediately.' : 'Member reactivated', { variant: 'success' });
    },
    onError: (e) => { setAction(null); enqueueSnackbar(errorMessage(e), { variant: 'error' }); },
  });
  const revoke = useMutation({
    mutationFn: (a: RoleAssignment) => memberApi.revokeRole(userId, a),
    onSuccess: (detail) => { setRevoking(null); onUpdated(detail); enqueueSnackbar('Role removed', { variant: 'success' }); },
    onError: (e) => { setRevoking(null); enqueueSnackbar(errorMessage(e), { variant: 'error' }); },
  });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending) return <TableSkeleton />;
  const { member, assignments, manageable } = data;
  const editable = manageable && member.status !== 'REMOVED';

  return (
    <>
      <PageHeader
        title={member.fullName ?? member.email}
        subtitle={<>{member.email}{member.owner && <Chip size="small" color="primary" label="Owner" sx={{ ml: 1 }} />}</>}
        actions={
          <Stack direction="row" spacing={1} alignItems="center">
            <StatusChip status={member.status} />
            {editable && member.status === 'ACTIVE' && <Button color="warning" variant="outlined" onClick={() => setAction('suspend')}>Suspend</Button>}
            {editable && member.status === 'SUSPENDED' && <Button variant="outlined" onClick={() => setAction('reactivate')}>Reactivate</Button>}
            {editable && <Button color="error" variant="outlined" onClick={() => setAction('remove')}>Remove</Button>}
          </Stack>
        }
      />
      {!manageable && can('USER_MANAGE') && (
        <Alert severity="info" sx={{ mb: 2 }}>
          {member.owner ? 'The organization owner cannot be changed by other members.' : 'You cannot change your own access or that of members with permissions you do not hold.'}
        </Alert>
      )}
      <Grid container spacing={2}>
        <Grid size={{ xs: 12, md: 4 }}>
          <Card>
            <CardHeader title="Profile" titleTypographyProps={{ variant: 'h6' }} />
            <CardContent>
              <Stack spacing={1.5}>
                <Field label="Mobile" value={member.mobile ?? '-'} />
                <Field label="Joined" value={member.joinedAt ? formatDateTime(member.joinedAt) : '-'} />
                <Field label="Last sign-in" value={member.lastLoginAt ? fromNow(member.lastLoginAt) : 'Never'} />
              </Stack>
            </CardContent>
          </Card>
        </Grid>
        <Grid size={{ xs: 12, md: 8 }}>
          <Card>
            <CardHeader title="Roles and store access" titleTypographyProps={{ variant: 'h6' }}
              subheader="Organization roles apply to every store; company roles to that company's stores."
              action={editable && <Button startIcon={<AddIcon />} onClick={() => setAssignOpen(true)}>Add role</Button>} />
            <CardContent>
              <DataTable<RoleAssignment>
                rows={assignments}
                rowKey={(a) => `${a.scopeType}-${a.id}`}
                searchPlaceholder="Search roles"
                emptyMessage="No roles. This member cannot access any store."
                columns={[
                  { key: 'scope', header: 'Level', value: (a) => a.scopeType, render: (a) => <Chip size="small" variant="outlined" label={SCOPE_CHIP[a.scopeType]} /> },
                  { key: 'where', header: 'Where', value: (a) => a.scopeName, render: (a) => a.scopeName },
                  {
                    key: 'role', header: 'Role', value: (a) => a.roleName,
                    render: (a) => <>{a.roleName}{!a.roleSystem && <Chip size="small" label="Custom" sx={{ ml: 1 }} />}{a.roleStatus !== 'ACTIVE' && <Chip size="small" color="warning" label="Role inactive" sx={{ ml: 1 }} />}</>,
                  },
                  {
                    key: 'actions', header: '', align: 'right',
                    render: (a) => editable && (
                      <Tooltip title="Remove role">
                        <IconButton size="small" aria-label={`Remove ${a.roleName} at ${a.scopeName}`} onClick={() => setRevoking(a)}><DeleteOutlineIcon fontSize="small" /></IconButton>
                      </Tooltip>
                    ),
                  },
                ]}
              />
            </CardContent>
          </Card>
          {can('USER_SESSION_REVOKE') && member.status !== 'REMOVED' && <SessionsCard userId={userId} />}
        </Grid>
      </Grid>

      <ConfirmDialog open={action === 'suspend'} title="Suspend member"
        message={`${member.fullName ?? member.email} loses access to this organization on their next request. You can reactivate them later.`}
        confirmLabel="Suspend" destructive busy={status.isPending} onConfirm={() => status.mutate('suspend')} onClose={() => setAction(null)} />
      <ConfirmDialog open={action === 'reactivate'} title="Reactivate member"
        message="Their existing roles apply again immediately." confirmLabel="Reactivate" busy={status.isPending}
        onConfirm={() => status.mutate('reactivate')} onClose={() => setAction(null)} />
      <ConfirmDialog open={action === 'remove'} title="Remove member"
        message="All their roles in this organization are deleted. To bring them back, send a new invitation."
        confirmLabel="Remove" destructive busy={status.isPending} onConfirm={() => status.mutate('remove')} onClose={() => setAction(null)} />
      <ConfirmDialog open={!!revoking} title="Remove role"
        message={revoking ? `Remove ${revoking.roleName} at ${revoking.scopeName}? This takes effect on their next request.` : ''}
        confirmLabel="Remove role" destructive busy={revoke.isPending}
        onConfirm={() => revoking && revoke.mutate(revoking)} onClose={() => setRevoking(null)} />
      {assignOpen && <AssignRoleDialog userId={userId} onClose={() => setAssignOpen(false)} onAssigned={onUpdated} />}
    </>
  );
}

function Field({ label, value }: { label: string; value: string }) {
  return (
    <Box>
      <Typography variant="caption" color="text.secondary">{label}</Typography>
      <Typography variant="body2">{value}</Typography>
    </Box>
  );
}

function AssignRoleDialog({ userId, onClose, onAssigned }: { userId: string; onClose: () => void; onAssigned: (d: MemberDetail) => void }) {
  const { enqueueSnackbar } = useSnackbar();
  const [value, setValue] = useState<RoleScopeValue>(EMPTY_ROLE_SCOPE);
  const mutation = useMutation({
    mutationFn: () => memberApi.assignRole(userId, {
      roleId: value.roleId, scopeType: value.scopeType, scopeId: value.scopeType === 'ORGANIZATION' ? null : value.scopeId,
    }),
    onSuccess: (detail) => { onAssigned(detail); enqueueSnackbar('Role added', { variant: 'success' }); onClose(); },
  });
  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <form noValidate onSubmit={(e) => { e.preventDefault(); if (isRoleScopeComplete(value)) mutation.mutate(); }}>
        <DialogTitle>Add role</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <RoleScopeFields value={value} onChange={setValue} disabled={mutation.isPending} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending || !isRoleScopeComplete(value)}>Add role</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}

function SessionsCard({ userId }: { userId: string }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [confirm, setConfirm] = useState(false);
  const { data, isPending, error } = useQuery({ queryKey: ['member-sessions', userId], queryFn: () => memberApi.sessions(userId) });
  const revokeAll = useMutation({
    mutationFn: () => memberApi.revokeSessions(userId),
    onSuccess: (r) => {
      setConfirm(false);
      enqueueSnackbar(`${r.revoked} session(s) ended`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['member-sessions', userId] });
    },
    onError: (e) => { setConfirm(false); enqueueSnackbar(errorMessage(e), { variant: 'error' }); },
  });
  return (
    <Card sx={{ mt: 2 }}>
      <CardHeader title="Active sessions" titleTypographyProps={{ variant: 'h6' }}
        action={(data?.length ?? 0) > 0 && <Button color="error" onClick={() => setConfirm(true)}>Sign out everywhere</Button>} />
      <CardContent>
        {error ? <ErrorState error={error} /> : isPending ? <TableSkeleton rows={2} /> : (
          <DataTable<SessionInfo> rows={data} rowKey={(s) => s.handle} emptyMessage="No active sessions" searchPlaceholder="Search sessions"
            columns={[
              { key: 'last', header: 'Last active', value: (s) => s.lastAccessedAt, render: (s) => fromNow(s.lastAccessedAt) },
              { key: 'started', header: 'Signed in', value: (s) => s.createdAt, render: (s) => formatDateTime(s.createdAt) },
              { key: 'ip', header: 'IP address', value: (s) => s.ipAddress ?? '', render: (s) => s.ipAddress ?? '-' },
              { key: 'agent', header: 'Device', value: (s) => s.userAgent ?? '', render: (s) => <Typography variant="body2" noWrap sx={{ maxWidth: 260 }}>{s.userAgent ?? '-'}</Typography> },
            ]} />
        )}
      </CardContent>
      <ConfirmDialog open={confirm} title="End all sessions" message="The member is signed out on every device and must sign in again."
        confirmLabel="Sign out everywhere" destructive busy={revokeAll.isPending} onConfirm={() => revokeAll.mutate()} onClose={() => setConfirm(false)} />
    </Card>
  );
}
