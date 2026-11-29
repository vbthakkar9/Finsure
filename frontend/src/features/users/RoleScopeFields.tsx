import { MenuItem, Stack, TextField } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { useMemo } from 'react';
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
  ORGANIZATION: 'Whole organization',
  COMPANY: 'One company and its stores',
  STORE: 'One store',
};

/** True when the selection is complete enough to submit. */
export function isRoleScopeComplete(v: RoleScopeValue): boolean {
  return !!v.roleId && (v.scopeType === 'ORGANIZATION' || !!v.scopeId);
}

/**
 * Scope (organization / company / store), the company or store, and a role of that level.
 * Companies and stores come from the user's own context tree, roles from GET /roles.
 */
export function RoleScopeFields({ value, onChange, disabled }: {
  value: RoleScopeValue;
  onChange: (v: RoleScopeValue) => void;
  disabled?: boolean;
}) {
  const ctx = useBusinessContext();
  const roles = useQuery({ queryKey: ['roles', ctx.selection?.organizationId], queryFn: roleApi.list });
  const companies = ctx.organization?.companies ?? [];
  const stores = useMemo(
    () => companies.flatMap((c) => c.stores.map((s) => ({ ...s, companyName: c.name }))).filter((s) => s.status === 'ACTIVE'),
    [companies],
  );
  const roleOptions = (roles.data ?? []).filter((r) => r.status === 'ACTIVE' && r.scopeLevel === value.scopeType);

  return (
    <Stack spacing={2}>
      <TextField select label="Access to" value={value.scopeType} disabled={disabled} required
        onChange={(e) => onChange({ scopeType: e.target.value as ScopeType, scopeId: '', roleId: '' })}>
        {(Object.keys(SCOPE_LABELS) as ScopeType[]).map((s) => <MenuItem key={s} value={s}>{SCOPE_LABELS[s]}</MenuItem>)}
      </TextField>
      {value.scopeType === 'COMPANY' && (
        <TextField select label="Company" value={value.scopeId} disabled={disabled} required
          onChange={(e) => onChange({ ...value, scopeId: e.target.value })}>
          {companies.filter((c) => c.status === 'ACTIVE').map((c) => <MenuItem key={c.id} value={c.id}>{c.name}</MenuItem>)}
        </TextField>
      )}
      {value.scopeType === 'STORE' && (
        <TextField select label="Store" value={value.scopeId} disabled={disabled} required
          onChange={(e) => onChange({ ...value, scopeId: e.target.value })}>
          {stores.map((s) => <MenuItem key={s.id} value={s.id}>{s.name} ({s.code}) · {s.companyName}</MenuItem>)}
        </TextField>
      )}
      <TextField select label="Role" value={value.roleId} disabled={disabled || roles.isPending} required
        onChange={(e) => onChange({ ...value, roleId: e.target.value })}
        helperText={roles.isSuccess && roleOptions.length === 0 ? 'No active roles at this level' : roleOptions.find((r) => r.id === value.roleId)?.description ?? undefined}>
        {roleOptions.map((r) => (
          <MenuItem key={r.id} value={r.id}>{r.name}{r.system ? '' : ' (custom)'}</MenuItem>
        ))}
      </TextField>
    </Stack>
  );
}
