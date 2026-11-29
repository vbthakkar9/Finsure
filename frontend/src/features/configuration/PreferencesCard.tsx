import { Alert, Button, Card, CardContent, CardHeader, Chip, Dialog, DialogActions, DialogContent, DialogTitle, Stack, Table, TableBody, TableCell, TableRow, Typography } from '@mui/material';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useSnackbar } from 'notistack';
import { configApi, meApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useAuth } from '@/context/AuthContext';
import { useBusinessContext } from '@/context/BusinessContext';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import type { EffectiveConfig } from '@/types/api';
import { useInvalidateConfig } from './ConfigAdmin';
import { SCOPE_LABEL, ValueEditor, displayConfigValue, initialEditorState, toPayload, type EditorState } from './ConfigValue';

/**
 * Personal display preferences (settings marked user-overridable, e.g. time zone and date format).
 * A preference applies only to the signed-in user and wins over every other level.
 */
export function PreferencesCard() {
  const ctx = useBusinessContext();
  const [editing, setEditing] = useState<EffectiveConfig | null>(null);
  const { data, isPending, error, refetch } = useQuery({
    queryKey: ['me-preferences', ctx.contextKey],
    queryFn: meApi.preferences,
    enabled: ctx.ready && !!ctx.selection,
  });
  if (!ctx.selection) return null;
  const rows = (data ?? []).filter((c) => c.userOverridable);

  return (
    <Card>
      <CardHeader title="Preferences" titleTypographyProps={{ variant: 'h6' }}
        subheader="Your own display settings. They apply only to you and override the organization's choice." />
      <CardContent>
        {error ? <ErrorState error={error} onRetry={refetch} /> : isPending ? <TableSkeleton rows={3} columns={3} /> : (
          <Table size="small">
            <TableBody>
              {rows.map((c) => (
                <TableRow key={c.key}>
                  <TableCell><Typography variant="body2" fontWeight={600}>{c.name}</Typography></TableCell>
                  <TableCell>{displayConfigValue(c.value, c.dataType)}</TableCell>
                  <TableCell>
                    {c.source === 'USER'
                      ? <Chip size="small" color="primary" label="My preference" />
                      : <Chip size="small" variant="outlined" label={c.source ? `From ${SCOPE_LABEL[c.source].toLowerCase()}` : 'Default'} />}
                  </TableCell>
                  <TableCell align="right"><Button size="small" onClick={() => setEditing(c)}>Change</Button></TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
      {editing && <PreferenceDialog config={editing} onClose={() => setEditing(null)} />}
    </Card>
  );
}

function PreferenceDialog({ config, onClose }: { config: EffectiveConfig; onClose: () => void }) {
  const { user } = useAuth();
  const { enqueueSnackbar } = useSnackbar();
  const invalidate = useInvalidateConfig();
  const [state, setState] = useState<EditorState>(initialEditorState(config));
  const [localError, setLocalError] = useState<string | null>(null);
  const done = (message: string) => { invalidate(); enqueueSnackbar(message, { variant: 'success' }); onClose(); };
  const save = useMutation({
    mutationFn: (value: unknown) => configApi.set('USER', user!.userId, config.key, value),
    onSuccess: () => done(`${config.name} saved`),
  });
  const reset = useMutation({
    mutationFn: () => configApi.remove('USER', user!.userId, config.key),
    onSuccess: () => done(`${config.name} follows the organization again`),
  });
  const submit = () => {
    setLocalError(null);
    const payload = toPayload(config, state);
    if ('error' in payload) { setLocalError(payload.error); return; }
    save.mutate(payload.value);
  };
  const busy = save.isPending || reset.isPending;
  return (
    <Dialog open onClose={busy ? undefined : onClose} maxWidth="xs" fullWidth>
      <DialogTitle>{config.name}</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          {(localError || save.error || reset.error) && <Alert severity="error">{localError ?? errorMessage(save.error ?? reset.error)}</Alert>}
          <ValueEditor config={config} state={state} onChange={setState} disabled={busy} />
        </Stack>
      </DialogContent>
      <DialogActions>
        {config.source === 'USER' && <Button color="warning" onClick={() => reset.mutate()} disabled={busy}>Use organization setting</Button>}
        <Button onClick={onClose} disabled={busy}>Cancel</Button>
        <Button variant="contained" onClick={submit} disabled={busy}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}
