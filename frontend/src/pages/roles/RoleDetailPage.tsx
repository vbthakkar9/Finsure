import { Alert, Box, Button, Card, CardContent, Dialog, DialogActions, DialogContent, DialogTitle, Stack, TextField, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { roleApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { useOrganizationPermissions, usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog';
import { PermissionMatrix } from '@/features/roles/PermissionMatrix';
import { LEVEL_LABELS } from '@/features/roles/labels';
import type { Role } from '@/types/api';

export function RoleDetailPage() {
  const { roleId = '' } = useParams();
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { can } = usePermissions();
  const { held, loading: heldLoading } = useOrganizationPermissions();
  const role = useQuery({ queryKey: ['role', roleId], queryFn: () => roleApi.get(roleId) });
  const catalogue = useQuery({ queryKey: ['permission-catalogue', ctx.selection?.organizationId], queryFn: roleApi.permissions });

  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [cloneOpen, setCloneOpen] = useState(false);
  const [confirm, setConfirm] = useState<'deactivate' | 'delete' | null>(null);

  useEffect(() => {
    if (role.data) {
      setName(role.data.name);
      setDescription(role.data.description ?? '');
      setSelected(new Set(role.data.permissions));
    }
  }, [role.data]);

  const onSaved = (r: Role) => {
    queryClient.setQueryData(['role', roleId], r);
    queryClient.invalidateQueries({ queryKey: ['roles'] });
  };
  const save = useMutation({
    mutationFn: () => roleApi.update(roleId, { name: name.trim(), description: description.trim() || undefined, permissions: [...selected], version: role.data!.version }),
    onSuccess: (r) => { onSaved(r); enqueueSnackbar('Role saved. Members with this role get the change on their next request.', { variant: 'success' }); },
  });
  const status = useMutation({
    mutationFn: (active: boolean) => (active ? roleApi.activate(roleId) : roleApi.deactivate(roleId)),
    onSuccess: (r) => { setConfirm(null); onSaved(r); enqueueSnackbar(r.status === 'ACTIVE' ? 'Role activated' : 'Role deactivated', { variant: 'success' }); },
    onError: (e) => { setConfirm(null); enqueueSnackbar(errorMessage(e), { variant: 'error' }); },
  });
  const remove = useMutation({
    mutationFn: () => roleApi.remove(roleId),
    onSuccess: () => {
      setConfirm(null);
      queryClient.invalidateQueries({ queryKey: ['roles'] });
      enqueueSnackbar('Role deleted', { variant: 'info' });
      navigate('/roles', { replace: true });
    },
    onError: (e) => { setConfirm(null); enqueueSnackbar(errorMessage(e), { variant: 'error' }); },
  });

  if (role.error) return <ErrorState error={role.error} onRetry={role.refetch} />;
  if (role.isPending) return <TableSkeleton />;
  const r = role.data;
  const editable = !r.system && can('ROLE_MANAGE');
  const dirty = name.trim() !== r.name || (description.trim() || '') !== (r.description ?? '')
    || selected.size !== r.permissions.length || r.permissions.some((p) => !selected.has(p));

  return (
    <>
      <PageHeader
        title={r.name}
        subtitle={<>{r.code} · assigned at {LEVEL_LABELS[r.scopeLevel].toLowerCase()} level · {r.assignedMembers} member(s)</>}
        actions={
          <Stack direction="row" spacing={1} alignItems="center">
            <StatusChip status={r.status} />
            {can('ROLE_MANAGE') && <Button variant="outlined" onClick={() => setCloneOpen(true)}>Clone</Button>}
            {editable && r.status === 'ACTIVE' && <Button color="warning" variant="outlined" onClick={() => setConfirm('deactivate')}>Deactivate</Button>}
            {editable && r.status === 'INACTIVE' && <Button variant="outlined" onClick={() => status.mutate(true)} disabled={status.isPending}>Activate</Button>}
            {editable && r.assignedMembers === 0 && <Button color="error" variant="outlined" onClick={() => setConfirm('delete')}>Delete</Button>}
          </Stack>
        }
      />
      {r.system && <Alert severity="info" sx={{ mb: 2 }}>System roles are maintained by Finsure and cannot be edited. Clone this role to create an editable copy.</Alert>}
      <Card>
        <CardContent>
          <Stack spacing={2}>
            {save.error && <Alert severity="error">{errorMessage(save.error)}</Alert>}
            {editable && (
              <Stack direction={{ xs: 'column', md: 'row' }} spacing={2}>
                <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} required sx={{ flex: 1 }} inputProps={{ maxLength: 100 }} />
                <TextField label="Description" value={description} onChange={(e) => setDescription(e.target.value)} sx={{ flex: 2 }} inputProps={{ maxLength: 500 }} />
              </Stack>
            )}
            {!editable && r.description && <Typography variant="body2" color="text.secondary">{r.description}</Typography>}
            {catalogue.error ? <ErrorState error={catalogue.error} /> : catalogue.isPending || heldLoading ? <TableSkeleton rows={3} /> : (
              <PermissionMatrix permissions={catalogue.data} roleScope={r.scopeLevel} selected={selected} onChange={setSelected}
                held={held} readOnly={!editable} />
            )}
            {editable && (
              <Box>
                <Button variant="contained" onClick={() => save.mutate()} disabled={save.isPending || !dirty || name.trim().length < 2 || selected.size === 0}>
                  Save changes
                </Button>
              </Box>
            )}
          </Stack>
        </CardContent>
      </Card>
      <ConfirmDialog open={confirm === 'deactivate'} title="Deactivate role"
        message={`Members holding ${r.name} lose its permissions on their next request. The assignments are kept and apply again if you reactivate the role.`}
        confirmLabel="Deactivate" destructive busy={status.isPending} onConfirm={() => status.mutate(false)} onClose={() => setConfirm(null)} />
      <ConfirmDialog open={confirm === 'delete'} title="Delete role" message="The role is permanently deleted."
        confirmLabel="Delete" destructive busy={remove.isPending} onConfirm={() => remove.mutate()} onClose={() => setConfirm(null)} />
      {cloneOpen && <CloneDialog role={r} onClose={() => setCloneOpen(false)} onCloned={(c) => navigate(`/roles/${c.id}`)} />}
    </>
  );
}

function CloneDialog({ role, onClose, onCloned }: { role: Role; onClose: () => void; onCloned: (r: Role) => void }) {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [name, setName] = useState(`${role.name} (copy)`);
  const mutation = useMutation({
    mutationFn: () => roleApi.clone(role.id, { name: name.trim() }),
    onSuccess: (r) => {
      queryClient.invalidateQueries({ queryKey: ['roles'] });
      enqueueSnackbar(`Role ${r.name} created`, { variant: 'success' });
      onClose();
      onCloned(r);
    },
  });
  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="xs" fullWidth>
      <form noValidate onSubmit={(e) => { e.preventDefault(); if (name.trim().length >= 2) mutation.mutate(); }}>
        <DialogTitle>Clone role</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <TextField label="Name of the new role" value={name} onChange={(e) => setName(e.target.value)} required autoFocus inputProps={{ maxLength: 100 }} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending || name.trim().length < 2}>Clone</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
