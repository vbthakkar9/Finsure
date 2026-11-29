import { Alert, Box, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, Tab, Tabs, TextField, Tooltip, Typography } from '@mui/material';
import PersonAddAlt1OutlinedIcon from '@mui/icons-material/PersonAddAlt1Outlined';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { z } from 'zod';
import { invitationApi, memberApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { EmptyState, ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { DataTable } from '@/components/tables/DataTable';
import { EMPTY_ROLE_SCOPE, RoleScopeFields, isRoleScopeComplete, type RoleScopeValue } from '@/features/users/RoleScopeFields';
import { formatDateTime, fromNow } from '@/utils/format';
import type { Invitation, Member } from '@/types/api';

const MEMBER_PAGE_SIZE = 100;

export function UsersPage() {
  const { can } = usePermissions();
  const [tab, setTab] = useState(0);
  const [inviteOpen, setInviteOpen] = useState(false);
  const canManage = can('USER_MANAGE');

  return (
    <>
      <PageHeader title="Users" subtitle="People in this organization and the stores they can access"
        actions={canManage && <Button variant="contained" startIcon={<PersonAddAlt1OutlinedIcon />} onClick={() => setInviteOpen(true)}>Invite user</Button>} />
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 2, borderBottom: 1, borderColor: 'divider' }}>
        <Tab label="Members" />
        {canManage && <Tab label="Invitations" />}
      </Tabs>
      {tab === 0 && <MembersTab />}
      {tab === 1 && canManage && <InvitationsTab onInvite={() => setInviteOpen(true)} />}
      {inviteOpen && <InviteDialog onClose={() => setInviteOpen(false)} onInvited={() => setTab(canManage ? 1 : 0)} />}
    </>
  );
}

function MembersTab() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const [status, setStatus] = useState('');
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['members', ctx.selection?.organizationId, status],
    queryFn: () => memberApi.list({ status: status || undefined, size: MEMBER_PAGE_SIZE }),
    // Other people change this list (accepting invitations), so never show a cached copy on open.
    staleTime: 0,
    enabled: ctx.ready,
  });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending) return <TableSkeleton />;
  return (
    <>
      <DataTable<Member>
        rows={data.items}
        rowKey={(m) => m.userId}
        onRowClick={(m) => navigate(`/users/${m.userId}`)}
        searchPlaceholder="Search by name, email or role"
        emptyMessage="No members match"
        toolbar={
          <TextField select size="small" label="Status" value={status} onChange={(e) => setStatus(e.target.value)} sx={{ minWidth: 160 }}>
            <MenuItem value="">Active and suspended</MenuItem>
            <MenuItem value="ACTIVE">Active</MenuItem>
            <MenuItem value="SUSPENDED">Suspended</MenuItem>
            <MenuItem value="REMOVED">Removed</MenuItem>
          </TextField>
        }
        columns={[
          {
            key: 'name', header: 'Name', value: (m) => m.fullName ?? m.email,
            render: (m) => (
              <Box>
                <Typography variant="body2" fontWeight={600}>{m.fullName ?? m.email} {m.owner && <Chip size="small" label="Owner" color="primary" sx={{ ml: 0.5 }} />}</Typography>
                <Typography variant="caption" color="text.secondary">{m.email}</Typography>
              </Box>
            ),
          },
          {
            key: 'roles', header: 'Roles', value: (m) => m.roles.map((r) => `${r.roleName} ${r.scopeName}`).join(' '),
            render: (m) => m.roles.length === 0 ? <Typography variant="body2" color="text.secondary">No roles</Typography> : (
              <Stack direction="row" spacing={0.5} useFlexGap flexWrap="wrap">
                {m.roles.slice(0, 3).map((r, i) => (
                  <Tooltip key={i} title={r.scopeName}>
                    <Chip size="small" variant="outlined" label={r.scopeType === 'ORGANIZATION' ? r.roleName : `${r.roleName} · ${r.scopeName}`} />
                  </Tooltip>
                ))}
                {m.roles.length > 3 && <Chip size="small" label={`+${m.roles.length - 3}`} />}
              </Stack>
            ),
          },
          { key: 'login', header: 'Last sign-in', value: (m) => m.lastLoginAt ?? '', render: (m) => (m.lastLoginAt ? fromNow(m.lastLoginAt) : 'Never') },
          { key: 'status', header: 'Status', value: (m) => m.status, render: (m) => <StatusChip status={m.status} /> },
        ]}
      />
      {data.totalItems > data.items.length && (
        <Alert severity="info" sx={{ mt: 2 }}>Showing the first {data.items.length} of {data.totalItems} members. Use search or the status filter to narrow down.</Alert>
      )}
    </>
  );
}

function InvitationsTab({ onInvite }: { onInvite: () => void }) {
  const ctx = useBusinessContext();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [cancelling, setCancelling] = useState<Invitation | null>(null);
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['invitations', ctx.selection?.organizationId],
    queryFn: invitationApi.list,
    staleTime: 0,
    enabled: ctx.ready,
  });
  const invalidate = () => queryClient.invalidateQueries({ queryKey: ['invitations'] });
  const resend = useMutation({
    mutationFn: (inv: Invitation) => invitationApi.resend(inv.id),
    onSuccess: (inv) => { enqueueSnackbar(`New invitation link sent to ${inv.email}`, { variant: 'success' }); invalidate(); },
    onError: (e) => enqueueSnackbar(errorMessage(e), { variant: 'error' }),
  });
  const cancel = useMutation({
    mutationFn: (inv: Invitation) => invitationApi.cancel(inv.id),
    onSuccess: () => { enqueueSnackbar('Invitation cancelled', { variant: 'info' }); setCancelling(null); invalidate(); },
    onError: (e) => { enqueueSnackbar(errorMessage(e), { variant: 'error' }); setCancelling(null); },
  });

  if (error) return <ErrorState error={error} onRetry={refetch} />;
  if (isPending) return <TableSkeleton />;
  if (data.length === 0) {
    return <EmptyState title="No invitations yet" description="Invite staff by email. They choose their own password when they accept."
      action={<Button variant="contained" onClick={onInvite}>Invite user</Button>} />;
  }
  return (
    <>
      <DataTable<Invitation>
        rows={data}
        rowKey={(i) => i.id}
        searchPlaceholder="Search by email or role"
        columns={[
          { key: 'email', header: 'Email', value: (i) => i.email, render: (i) => <Typography variant="body2" fontWeight={600}>{i.email}</Typography> },
          { key: 'role', header: 'Role', value: (i) => `${i.roleName} ${i.scopeName}`, render: (i) => `${i.roleName} · ${i.scopeName}` },
          { key: 'by', header: 'Invited by', value: (i) => i.invitedByName, render: (i) => i.invitedByName },
          {
            key: 'expires', header: 'Expires', value: (i) => i.expiresAt,
            render: (i) => (i.status === 'PENDING' ? <Tooltip title={formatDateTime(i.expiresAt)}><span>{fromNow(i.expiresAt)}</span></Tooltip> : '-'),
          },
          { key: 'status', header: 'Status', value: (i) => i.status, render: (i) => <StatusChip status={i.status} /> },
          {
            key: 'actions', header: '', align: 'right',
            render: (i) => (i.status === 'PENDING' || i.status === 'EXPIRED') && (
              <Stack direction="row" spacing={1} justifyContent="flex-end">
                <Button size="small" onClick={() => resend.mutate(i)} disabled={resend.isPending}>Resend</Button>
                {i.status === 'PENDING' && <Button size="small" color="error" onClick={() => setCancelling(i)}>Cancel</Button>}
              </Stack>
            ),
          },
        ]}
      />
      <ConfirmDialog open={!!cancelling} title="Cancel invitation"
        message={`The invitation link sent to ${cancelling?.email ?? ''} will stop working.`}
        confirmLabel="Cancel invitation" destructive busy={cancel.isPending}
        onConfirm={() => cancelling && cancel.mutate(cancelling)} onClose={() => setCancelling(null)} />
    </>
  );
}

const emailSchema = z.string().trim().email();

function InviteDialog({ onClose, onInvited }: { onClose: () => void; onInvited: () => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [email, setEmail] = useState('');
  const [fullName, setFullName] = useState('');
  const [touched, setTouched] = useState(false);
  const [roleScope, setRoleScope] = useState<RoleScopeValue>(EMPTY_ROLE_SCOPE);
  const emailValid = emailSchema.safeParse(email).success;

  const mutation = useMutation({
    mutationFn: () => invitationApi.create({
      email: email.trim(), fullName: fullName.trim() || undefined, roleId: roleScope.roleId,
      scopeType: roleScope.scopeType, scopeId: roleScope.scopeType === 'ORGANIZATION' ? null : roleScope.scopeId,
    }),
    onSuccess: (inv) => {
      enqueueSnackbar(`Invitation sent to ${inv.email}`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['invitations'] });
      onInvited();
      onClose();
    },
  });

  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <form noValidate onSubmit={(e) => { e.preventDefault(); setTouched(true); if (emailValid && isRoleScopeComplete(roleScope)) mutation.mutate(); }}>
        <DialogTitle>Invite user</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <TextField label="Email" type="email" value={email} onChange={(e) => setEmail(e.target.value)} required autoFocus
              error={touched && !emailValid} helperText={touched && !emailValid ? 'Enter a valid email' : 'The invitation link is sent to this address'} />
            <TextField label="Name (optional)" value={fullName} onChange={(e) => setFullName(e.target.value)} inputProps={{ maxLength: 200 }} />
            <RoleScopeFields value={roleScope} onChange={setRoleScope} disabled={mutation.isPending} />
            {touched && !isRoleScopeComplete(roleScope) && <Alert severity="warning">Choose where the person works and their role.</Alert>}
            <Typography variant="caption" color="text.secondary">
              You can only grant roles whose permissions you hold yourself. More roles can be added after they join.
            </Typography>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending}>Send invitation</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
