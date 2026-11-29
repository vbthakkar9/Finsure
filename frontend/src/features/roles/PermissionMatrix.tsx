import { Box, Checkbox, FormControlLabel, Paper, Stack, Tooltip, Typography } from '@mui/material';
import { useMemo } from 'react';
import type { Permission, ScopeType } from '@/types/api';

/** Mirrors the backend scope rule (RoleGrantPolicy.grantableAt). */
export function grantableAt(permissionScope: ScopeType, roleScope: ScopeType): boolean {
  if (roleScope === 'ORGANIZATION') return true;
  if (roleScope === 'COMPANY') return permissionScope !== 'ORGANIZATION';
  return permissionScope === 'STORE';
}

const CATEGORY_LABELS: Record<string, string> = {
  ORGANIZATION: 'Organization', COMPANY: 'Companies', STORE: 'Stores', USER: 'Users', ROLE: 'Roles',
  CONFIGURATION: 'Configuration', DASHBOARD: 'Dashboards', AUDIT: 'Audit', SUBSCRIPTION: 'Subscription',
};

/**
 * Permission checkboxes grouped by category. Permissions that cannot be granted at the role's
 * level are hidden; permissions the current user does not hold are disabled (escalation guard).
 */
export function PermissionMatrix({ permissions, roleScope, selected, onChange, held, readOnly }: {
  permissions: Permission[];
  roleScope: ScopeType;
  selected: Set<string>;
  onChange: (next: Set<string>) => void;
  /** Permissions the current user holds; others cannot be added or removed. */
  held: Set<string>;
  readOnly?: boolean;
}) {
  const groups = useMemo(() => {
    const map = new Map<string, Permission[]>();
    permissions.filter((p) => grantableAt(p.scopeLevel, roleScope)).forEach((p) => {
      const key = p.category;
      map.set(key, [...(map.get(key) ?? []), p]);
    });
    return [...map.entries()];
  }, [permissions, roleScope]);

  const toggle = (code: string, checked: boolean) => {
    const next = new Set(selected);
    if (checked) next.add(code);
    else next.delete(code);
    onChange(next);
  };

  return (
    <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', md: 'repeat(2, 1fr)', lg: 'repeat(3, 1fr)' } }}>
      {groups.map(([category, items]) => (
        <Paper key={category} variant="outlined" sx={{ p: 2 }}>
          <Typography variant="subtitle2" sx={{ mb: 1 }}>{CATEGORY_LABELS[category] ?? category}</Typography>
          <Stack>
            {items.map((p) => {
              const notHeld = !held.has(p.code);
              const control = (
                <FormControlLabel
                  key={p.code}
                  control={<Checkbox size="small" checked={selected.has(p.code)} disabled={readOnly || notHeld}
                    onChange={(e) => toggle(p.code, e.target.checked)} />}
                  label={<Box><Typography variant="body2">{p.name}</Typography>
                    {p.description && <Typography variant="caption" color="text.secondary">{p.description}</Typography>}</Box>}
                  sx={{ alignItems: 'flex-start', '& .MuiCheckbox-root': { pt: 0.25 } }}
                />
              );
              return !readOnly && notHeld
                ? <Tooltip key={p.code} title="You do not hold this permission, so you cannot grant or remove it" placement="left"><span>{control}</span></Tooltip>
                : control;
            })}
          </Stack>
        </Paper>
      ))}
    </Box>
  );
}
