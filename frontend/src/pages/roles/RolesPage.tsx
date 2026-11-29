import { Alert, Button, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField, Typography } from '@mui/material';
import AddIcon from '@mui/icons-material/Add';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { roleApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useBusinessContext } from '@/context/BusinessContext';
import { useOrganizationPermissions, usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { StatusChip } from '@/components/common/StatusChip';
import { DataTable } from '@/components/tables/DataTable';
import { PermissionMatrix } from '@/features/roles/PermissionMatrix';
import { SCOPE_LABELS } from '@/features/users/RoleScopeFields';
import { LEVEL_LABELS } from '@/features/roles/labels';
import type { Role, ScopeType } from '@/types/api';


export function RolesPage() {
  const ctx = useBusinessContext();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const [open, setOpen] = useState(false);
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['roles', ctx.selection?.organizationId],
    queryFn: roleApi.list,
    enabled: ctx.ready,
  });

  return (
    <>
      <PageHeader title="Roles" subtitle="System roles are read-only. Create custom roles or clone a system role to adjust it."
        actions={can('ROLE_MANAGE') && <Button variant="contained" startIcon={<AddIcon />} onClick={() => setOpen(true)}>New role</Button>} />
      {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton /> : (
        <DataTable<Role>
          rows={data}
          rowKey={(r) => r.id}
          onRowClick={(r) => navigate(`/roles/${r.id}`)}
          searchPlaceholder="Search roles"
          initialPageSize={25}
          columns={[
            {
              key: 'name', header: 'Role', value: (r) => r.name,
              render: (r) => (
                <Stack>
                  <Typography variant="body2" fontWeight={600}>{r.name} {r.system ? <Chip size="small" label="System" sx={{ ml: 0.5 }} /> : <Chip size="small" color="secondary" variant="outlined" label="Custom" sx={{ ml: 0.5 }} />}</Typography>
                  {r.description && <Typography variant="caption" color="text.secondary">{r.description}</Typography>}
                </Stack>
              ),
            },
            { key: 'level', header: 'Assigned at', value: (r) => r.scopeLevel, render: (r) => LEVEL_LABELS[r.scopeLevel] },
            { key: 'perms', header: 'Permissions', value: (r) => r.permissions.length, render: (r) => r.permissions.length, align: 'right' },
            { key: 'members', header: 'Members', value: (r) => r.assignedMembers, render: (r) => r.assignedMembers, align: 'right' },
            { key: 'status', header: 'Status', value: (r) => r.status, render: (r) => <StatusChip status={r.status} /> },
          ]}
        />
      )}
      {open && <CreateRoleDialog onClose={() => setOpen(false)} onCreated={(r) => navigate(`/roles/${r.id}`)} />}
    </>
  );
}

function CreateRoleDialog({ onClose, onCreated }: { onClose: () => void; onCreated: (r: Role) => void }) {
  const ctx = useBusinessContext();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [scopeLevel, setScopeLevel] = useState<ScopeType>('STORE');
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const catalogue = useQuery({ queryKey: ['permission-catalogue', ctx.selection?.organizationId], queryFn: roleApi.permissions });
  // Escalation guard hint: organization-level permissions of the current user.
  const { held: heldSet, loading: heldLoading } = useOrganizationPermissions();

  const mutation = useMutation({
    mutationFn: () => roleApi.create({ name: name.trim(), description: description.trim() || undefined, scopeLevel, permissions: [...selected] }),
    onSuccess: (role) => {
      enqueueSnackbar(`Role ${role.name} created`, { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['roles'] });
      onCreated(role);
    },
  });
  const valid = name.trim().length >= 2 && selected.size > 0;

  return (
    <Dialog open onClose={mutation.isPending ? undefined : onClose} maxWidth="lg" fullWidth>
      <form noValidate onSubmit={(e) => { e.preventDefault(); if (valid) mutation.mutate(); }}>
        <DialogTitle>New role</DialogTitle>
        <DialogContent dividers>
          <Stack spacing={2}>
            {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
            <Stack direction={{ xs: 'column', md: 'row' }} spacing={2}>
              <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} required autoFocus sx={{ flex: 1 }} inputProps={{ maxLength: 100 }} />
              <TextField select label="Assigned at" value={scopeLevel} sx={{ minWidth: 260 }}
                onChange={(e) => { setScopeLevel(e.target.value as ScopeType); setSelected(new Set()); }}
                helperText={SCOPE_LABELS[scopeLevel]}>
                {(Object.keys(LEVEL_LABELS) as ScopeType[]).map((s) => <MenuItem key={s} value={s}>{LEVEL_LABELS[s]}</MenuItem>)}
              </TextField>
            </Stack>
            <TextField label="Description" value={description} onChange={(e) => setDescription(e.target.value)} inputProps={{ maxLength: 500 }} />
            {catalogue.error ? <ErrorState error={catalogue.error} /> : catalogue.isPending || heldLoading ? <TableSkeleton rows={3} /> : (
              <PermissionMatrix permissions={catalogue.data} roleScope={scopeLevel} selected={selected} onChange={setSelected} held={heldSet} />
            )}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Typography variant="body2" color="text.secondary" sx={{ mr: 'auto', ml: 2 }}>{selected.size} permission(s) selected</Typography>
          <Button onClick={onClose} disabled={mutation.isPending}>Cancel</Button>
          <Button type="submit" variant="contained" disabled={mutation.isPending || !valid}>Create role</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
