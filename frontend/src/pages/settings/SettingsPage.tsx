import { Alert, Box, Button, Card, Chip, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, FormControlLabel, MenuItem, Stack, Switch, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs, TextField, Tooltip, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { useSnackbar } from 'notistack';
import { configApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useAuth } from '@/context/AuthContext';
import { useBusinessContext } from '@/context/BusinessContext';
import { usePermissions } from '@/hooks/usePermissions';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { humanize } from '@/utils/format';
import type { ConfigScope, EffectiveConfig } from '@/types/api';

const SCOPE_LABEL: Record<ConfigScope, string> = {
  PLATFORM: 'Platform', ORGANIZATION: 'Organization', COMPANY: 'Company', STORE: 'Store', USER: 'My preference',
};

function display(value: unknown, type: EffectiveConfig['dataType']): string {
  if (type === 'BOOLEAN') return value ? 'Yes' : 'No';
  if (Array.isArray(value)) return value.join(', ');
  if (value !== null && typeof value === 'object') return JSON.stringify(value);
  return String(value ?? '');
}

/**
 * Effective configuration for the selected context with its source. Overrides are written at
 * the chosen scope. The server checks the permission at that scope and the allowed scopes.
 */
export function SettingsPage() {
  const ctx = useBusinessContext();
  const { can } = usePermissions();
  const [tab, setTab] = useState(0);
  const [editing, setEditing] = useState<EffectiveConfig | null>(null);
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['config-effective', ctx.contextKey],
    queryFn: configApi.effective,
    enabled: ctx.ready,
  });
  const categories = useMemo(() => Array.from(new Set((data ?? []).map((c) => c.category))), [data]);
  const current = categories[tab] ?? categories[0];
  const rows = (data ?? []).filter((c) => c.category === current);
  const scopeName = ctx.store ? `store ${ctx.store.name}` : ctx.company ? `company ${ctx.company.name}` : 'the organization';

  return (
    <>
      <PageHeader title="Settings" subtitle={`Effective configuration for ${scopeName}. More specific levels override broader ones.`} />
      {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton /> : (
        <Card>
          <Tabs value={Math.min(tab, categories.length - 1)} onChange={(_, v) => setTab(v)} variant="scrollable" sx={{ borderBottom: 1, borderColor: 'divider', px: 1 }}>
            {categories.map((c) => <Tab key={c} label={humanize(c)} />)}
          </Tabs>
          <Box sx={{ overflowX: 'auto' }}>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>Setting</TableCell>
                  <TableCell>Value</TableCell>
                  <TableCell>Set at</TableCell>
                  <TableCell align="right" />
                </TableRow>
              </TableHead>
              <TableBody>
                {rows.map((c) => (
                  <TableRow key={c.key} hover>
                    <TableCell>
                      <Typography variant="body2" fontWeight={600}>{c.name}</Typography>
                      {c.description && <Typography variant="caption" color="text.secondary">{c.description}</Typography>}
                    </TableCell>
                    <TableCell><Typography variant="body2">{display(c.value, c.dataType)}</Typography></TableCell>
                    <TableCell>
                      <Chip size="small" variant="outlined" label={c.source ? SCOPE_LABEL[c.source] : 'Default'} color={c.source ? 'primary' : 'default'} />
                    </TableCell>
                    <TableCell align="right">
                      {(can('CONFIG_MANAGE') || c.userOverridable) && (
                        <Button size="small" onClick={() => setEditing(c)}>Change</Button>
                      )}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </Box>
        </Card>
      )}
      {editing && <EditConfigDialog config={editing} onClose={() => setEditing(null)} />}
    </>
  );
}

function EditConfigDialog({ config, onClose }: { config: EffectiveConfig; onClose: () => void }) {
  const ctx = useBusinessContext();
  const { user } = useAuth();
  const { can } = usePermissions();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();

  // Scopes available in the current selection and allowed by the definition.
  const targets = useMemo(() => {
    const list: { scope: ConfigScope; id: string; label: string }[] = [];
    const allowed = new Set(config.allowedScopes);
    if (can('CONFIG_MANAGE')) {
      if (allowed.has('STORE') && ctx.store) list.push({ scope: 'STORE', id: ctx.store.id, label: `Store: ${ctx.store.name}` });
      if (allowed.has('COMPANY') && ctx.company) list.push({ scope: 'COMPANY', id: ctx.company.id, label: `Company: ${ctx.company.name}` });
      if (allowed.has('ORGANIZATION') && ctx.organization && ctx.level === 'ORGANIZATION')
        list.push({ scope: 'ORGANIZATION', id: ctx.organization.id, label: `Organization: ${ctx.organization.name}` });
    }
    if (config.userOverridable && user) list.push({ scope: 'USER', id: user.userId, label: 'Only for me' });
    return list;
  }, [config, ctx, user, can]);

  const [target, setTarget] = useState(0);
  const [value, setValue] = useState<unknown>(config.value);
  const [jsonText, setJsonText] = useState(config.dataType === 'JSON' ? JSON.stringify(config.value) : '');
  const [localError, setLocalError] = useState<string | null>(null);
  const chosen = targets[target];
  const invalidate = () => {
    queryClient.invalidateQueries({ queryKey: ['config-effective'] });
    queryClient.invalidateQueries({ queryKey: ['onboarding-status'] });
  };

  const save = useMutation({
    mutationFn: () => {
      let payload = value;
      if (config.dataType === 'INTEGER' || config.dataType === 'DECIMAL') payload = Number(value);
      if (config.dataType === 'JSON') payload = JSON.parse(jsonText);
      return configApi.set(chosen.scope, chosen.id, config.key, payload);
    },
    onSuccess: () => { invalidate(); enqueueSnackbar(`${config.name} updated`, { variant: 'success' }); onClose(); },
  });
  const reset = useMutation({
    mutationFn: () => configApi.remove(chosen.scope, chosen.id, config.key),
    onSuccess: () => { invalidate(); enqueueSnackbar(`${config.name} now inherits from the level above`, { variant: 'info' }); onClose(); },
  });
  const overriddenHere = chosen && config.source === chosen.scope && config.sourceId === chosen.id;

  const submit = () => {
    setLocalError(null);
    if (config.dataType === 'JSON') {
      try { JSON.parse(jsonText); } catch { setLocalError('Enter valid JSON'); return; }
    }
    save.mutate();
  };

  return (
    <Dialog open onClose={onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{config.name}</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          {config.description && <DialogContentText>{config.description}</DialogContentText>}
          {(save.error || reset.error || localError) && <Alert severity="error">{localError ?? errorMessage(save.error ?? reset.error)}</Alert>}
          {targets.length === 0 ? (
            <Alert severity="info">This setting can only be changed at a level you have not selected (allowed: {config.allowedScopes.map((s) => SCOPE_LABEL[s]).join(', ')}).</Alert>
          ) : (
            <>
              <TextField select label="Apply to" value={target} onChange={(e) => setTarget(Number(e.target.value))}>
                {targets.map((t, i) => <MenuItem key={t.scope} value={i}>{t.label}</MenuItem>)}
              </TextField>
              <ValueEditor config={config} value={value} onChange={setValue} jsonText={jsonText} onJsonChange={setJsonText} />
            </>
          )}
          <Typography variant="caption" color="text.secondary">
            Default: {display(config.defaultValue, config.dataType)} · Currently from: {config.source ? SCOPE_LABEL[config.source] : 'Default'}
          </Typography>
        </Stack>
      </DialogContent>
      <DialogActions>
        {overriddenHere && (
          <Tooltip title="Remove the override at this level">
            <Button color="warning" onClick={() => reset.mutate()} disabled={reset.isPending}>Use inherited value</Button>
          </Tooltip>
        )}
        <Box sx={{ flex: 1 }} />
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="contained" onClick={submit} disabled={targets.length === 0 || save.isPending}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}

function ValueEditor({ config, value, onChange, jsonText, onJsonChange }: {
  config: EffectiveConfig; value: unknown; onChange: (v: unknown) => void; jsonText: string; onJsonChange: (v: string) => void;
}) {
  switch (config.dataType) {
    case 'BOOLEAN':
      return <FormControlLabel control={<Switch checked={!!value} onChange={(e) => onChange(e.target.checked)} />} label={value ? 'Yes' : 'No'} />;
    case 'ENUM':
      return (
        <TextField select label="Value" value={String(value ?? '')} onChange={(e) => onChange(e.target.value)}>
          {(config.allowedValues ?? []).map((v) => <MenuItem key={v} value={v}>{humanize(v)}</MenuItem>)}
        </TextField>
      );
    case 'INTEGER':
    case 'DECIMAL':
      return (
        <TextField label="Value" type="number" value={String(value ?? '')} onChange={(e) => onChange(e.target.value)}
          helperText={[config.minValue != null && `min ${config.minValue}`, config.maxValue != null && `max ${config.maxValue}`].filter(Boolean).join(' · ')}
          slotProps={{ htmlInput: { min: config.minValue ?? undefined, max: config.maxValue ?? undefined, step: config.dataType === 'INTEGER' ? 1 : 'any' } }} />
      );
    case 'JSON':
      return <TextField label="Value (JSON)" value={jsonText} onChange={(e) => onJsonChange(e.target.value)} multiline minRows={2} />;
    default:
      return <TextField label="Value" value={String(value ?? '')} onChange={(e) => onChange(e.target.value)} />;
  }
}
