import { MenuItem, Stack, TextField } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { roleApi } from '@/api/endpoints';
import { useBusinessContext } from '@/context/BusinessContext';
import type { ScopeType } from '@/types/api';

export interface RoleScopeValue {
  scopeType: ScopeType;
  scopeId: string;
  roleId: string;
}

export const EMPTY_ROLE_SCOPE: RoleScopeValue = { scopeType: 'STORE', scopeId: '', roleId: '' };

export const SCOPE_LABELS: Record<ScopeType, string> = {
  ORGANIZATION: 'All stores (organization)',
  STORE: 'One store',
};

/** True when the selection is complete enough to submit. */
export function isRoleScopeComplete(v: RoleScopeValue): boolean {
  return !!v.roleId && (v.scopeType === 'ORGANIZATION' || !!v.scopeId);
}

/**
 * Level (organization or one store), the store, and a built-in role of that level.
 * Stores come from the user's own context tree, roles from GET /roles.
 */
export function RoleScopeFields({ value, onChange, disabled }: {
  value: RoleScopeValue;
  onChange: (v: RoleScopeValue) => void;
  disabled?: boolean;
}) {
  const ctx = useBusinessContext();
  const roles = useQuery({ queryKey: ['roles'], queryFn: roleApi.list, staleTime: 5 * 60_000 });
  const stores = (ctx.organization?.stores ?? []).filter((s) => s.status === 'ACTIVE');
  const roleOptions = (roles.data ?? []).filter((r) => r.scopeLevel === value.scopeType);

  return (
    <Stack spacing={2}>
      <TextField select label="Access to" value={value.scopeType} disabled={disabled} required
        onChange={(e) => onChange({ scopeType: e.target.value as ScopeType, scopeId: '', roleId: '' })}>
        {(Object.keys(SCOPE_LABELS) as ScopeType[]).map((s) => <MenuItem key={s} value={s}>{SCOPE_LABELS[s]}</MenuItem>)}
      </TextField>
      {value.scopeType === 'STORE' && (
        <TextField select label="Store" value={value.scopeId} disabled={disabled} required
          onChange={(e) => onChange({ ...value, scopeId: e.target.value })}>
          {stores.map((s) => <MenuItem key={s.id} value={s.id}>{s.name} ({s.code})</MenuItem>)}
        </TextField>
      )}
      <TextField select label="Role" value={value.roleId} disabled={disabled || roles.isPending} required
        onChange={(e) => onChange({ ...value, roleId: e.target.value })}
        helperText={roleOptions.find((r) => r.id === value.roleId)?.description ?? undefined}>
        {roleOptions.map((r) => <MenuItem key={r.id} value={r.id}>{r.name}</MenuItem>)}
      </TextField>
    </Stack>
  );
}
