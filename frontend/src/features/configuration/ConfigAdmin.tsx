import {
  Alert, Box, Button, Card, Chip, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, Divider, Drawer,
  IconButton, List, ListItem, ListItemText, Skeleton, Stack, Tab, Table, TableBody, TableCell, TableHead, TableRow, Tabs,
  Tooltip, Typography,
} from '@mui/material';
import CloseIcon from '@mui/icons-material/Close';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { useSnackbar } from 'notistack';
import { configApi } from '@/api/endpoints';
import { ApiError, errorMessage } from '@/api/client';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { formatDateTime, fromNow, humanize } from '@/utils/format';
import type { ConfigAdminItem, ConfigScope } from '@/types/api';
import { SCOPE_LABEL, ValueEditor, displayConfigValue, initialEditorState, toPayload, type EditorState } from './ConfigValue';

export const CONFIG_QUERY_ROOTS = ['config-view', 'config-chain', 'config-history', 'config-effective', 'me-preferences', 'onboarding-status'];

export function useInvalidateConfig() {
  const queryClient = useQueryClient();
  return () => CONFIG_QUERY_ROOTS.forEach((k) => queryClient.invalidateQueries({ queryKey: [k] }));
}

const isConflict = (e: unknown) => e instanceof ApiError && e.code === 'CONFIG_CONFLICT';

function SourceChip({ item, scope }: { item: ConfigAdminItem; scope: ConfigScope }) {
  if (item.overriddenHere) return <Chip size="small" color="primary" label="Set here" />;
  if (!item.source) return <Chip size="small" variant="outlined" label="Default" />;
  return <Chip size="small" variant="outlined" label={`From ${SCOPE_LABEL[item.source].toLowerCase()}`}
    title={scope === item.source ? undefined : `Inherited from the ${SCOPE_LABEL[item.source].toLowerCase()} level`} />;
}

/** Configuration of one explicit level: category tabs, settings table and a details drawer per setting. */
export function ConfigAdmin({ scope, scopeId }: { scope: ConfigScope; scopeId: string | null }) {
  const [tab, setTab] = useState(0);
  const [openKey, setOpenKey] = useState<string | null>(null);
  const view = useQuery({
    queryKey: ['config-view', scope, scopeId],
    queryFn: () => configApi.view(scope, scopeId),
    staleTime: 0,
  });
  const items = useMemo(() => view.data?.items ?? [], [view.data]);
  const categories = useMemo(() => Array.from(new Set(items.map((c) => c.category))), [items]);
  const current = categories[Math.min(tab, Math.max(categories.length - 1, 0))];
  const rows = items.filter((c) => c.category === current);
  const open = items.find((i) => i.key === openKey) ?? null;

  if (view.error) {
    if (view.error instanceof ApiError && view.error.status === 403) {
      return <Alert severity="warning">You do not have permission to view configuration at this level.</Alert>;
    }
    return <ErrorState error={view.error} onRetry={view.refetch} />;
  }
  if (view.isPending) return <TableSkeleton />;

  return (
    <Card>
      <Tabs value={categories.indexOf(current)} onChange={(_, v) => setTab(v)} variant="scrollable"
        sx={{ borderBottom: 1, borderColor: 'divider', px: 1 }}>
        {categories.map((c) => <Tab key={c} label={humanize(c)} />)}
      </Tabs>
      <Box sx={{ overflowX: 'auto' }}>
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>Setting</TableCell>
              <TableCell>Value</TableCell>
              <TableCell>Source</TableCell>
              <TableCell align="right" />
            </TableRow>
          </TableHead>
          <TableBody>
            {rows.map((c) => (
              <TableRow key={c.key} hover sx={{ cursor: 'pointer' }} onClick={() => setOpenKey(c.key)}>
                <TableCell>
                  <Typography variant="body2" fontWeight={600}>
                    {c.name}
                    {c.moduleCode !== 'PLATFORM' && <Chip size="small" variant="outlined" label={humanize(c.moduleCode)} sx={{ ml: 1, height: 20 }} />}
                  </Typography>
                  {c.description && <Typography variant="caption" color="text.secondary">{c.description}</Typography>}
                </TableCell>
                <TableCell><Typography variant="body2">{displayConfigValue(c.value, c.dataType)}</Typography></TableCell>
                <TableCell><SourceChip item={c} scope={scope} /></TableCell>
                <TableCell align="right">
                  <Button size="small" onClick={(e) => { e.stopPropagation(); setOpenKey(c.key); }}>
                    {c.canEdit ? 'Change' : 'Details'}
                  </Button>
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </Box>
      {open && <SettingDrawer item={open} scope={scope} scopeId={scopeId} scopeName={view.data.scopeName} onClose={() => setOpenKey(null)} />}
    </Card>
  );
}

function SettingDrawer({ item, scope, scopeId, scopeName, onClose }: {
  item: ConfigAdminItem; scope: ConfigScope; scopeId: string | null; scopeName: string | null; onClose: () => void;
}) {
  const { enqueueSnackbar } = useSnackbar();
  const invalidate = useInvalidateConfig();
  const [editing, setEditing] = useState(false);
  const [confirmReset, setConfirmReset] = useState(false);
  const chain = useQuery({ queryKey: ['config-chain', scope, scopeId, item.key], queryFn: () => configApi.chain(scope, scopeId, item.key), staleTime: 0 });
  const history = useQuery({ queryKey: ['config-history', scope, scopeId, item.key], queryFn: () => configApi.history(scope, scopeId, item.key), staleTime: 0 });
  const reset = useMutation({
    mutationFn: () => configApi.remove(scope, scopeId, item.key, item.version ?? undefined),
    onSuccess: () => { invalidate(); setConfirmReset(false); enqueueSnackbar(`${item.name} now uses the inherited value`, { variant: 'info' }); },
  });
  const levelName = scope === 'PLATFORM' ? 'platform defaults' : `${SCOPE_LABEL[scope].toLowerCase()} ${scopeName ?? ''}`.trim();

  return (
    <Drawer anchor="right" open onClose={onClose} slotProps={{ paper: { sx: { width: { xs: '100%', sm: 460 } } } }}>
      <Stack spacing={2} sx={{ p: 3 }} role="dialog" aria-label={item.name}>
        <Stack direction="row" alignItems="flex-start" spacing={1}>
          <Box sx={{ flex: 1 }}>
            <Typography variant="h6">{item.name}</Typography>
            {item.description && <Typography variant="body2" color="text.secondary">{item.description}</Typography>}
            <Typography variant="caption" color="text.secondary">{item.key}</Typography>
          </Box>
          <IconButton onClick={onClose} aria-label="Close"><CloseIcon /></IconButton>
        </Stack>

        <Box>
          <Typography variant="overline" color="text.secondary">Value at {levelName}</Typography>
          <Typography variant="h6">{displayConfigValue(item.value, item.dataType)}</Typography>
          <SourceChip item={item} scope={scope} />
        </Box>
        {!item.settableHere && (
          <Alert severity="info">
            This setting cannot be changed at this level. Allowed levels: {item.allowedScopes.map((s) => SCOPE_LABEL[s]).join(', ')}.
          </Alert>
        )}
        {item.settableHere && !item.canEdit && <Alert severity="info">You can view this setting but not change it here.</Alert>}
        {reset.error && <Alert severity="error">{isConflict(reset.error) ? 'This setting was changed by someone else. Close and reopen to see the current value.' : errorMessage(reset.error)}</Alert>}
        {item.canEdit && (
          <Stack direction="row" spacing={1}>
            <Button variant="contained" onClick={() => setEditing(true)}>{item.overriddenHere ? 'Change' : 'Set at this level'}</Button>
            {item.overriddenHere && <Button color="warning" onClick={() => setConfirmReset(true)}>Use inherited value</Button>}
          </Stack>
        )}

        <Divider />
        <Typography variant="subtitle2">Inheritance</Typography>
        <Typography variant="caption" color="text.secondary">The most specific level with a value wins. Without any, the default applies.</Typography>
        {chain.error ? <ErrorState error={chain.error} onRetry={chain.refetch} /> : chain.isPending ? <Skeleton height={120} /> : (
          <List dense disablePadding aria-label="Inheritance chain">
            {chain.data.levels.map((l) => (
              <ListItem key={l.scope} disableGutters
                sx={{ px: 1.5, borderRadius: 1, bgcolor: l.winner ? 'action.selected' : undefined, opacity: l.allowed ? 1 : 0.6 }}
                secondaryAction={l.winner ? <Chip size="small" color="success" label="In effect" /> : undefined}>
                <ListItemText
                  primary={`${SCOPE_LABEL[l.scope]}${l.scopeName ? `: ${l.scopeName}` : ''}`}
                  secondary={!l.allowed ? 'Cannot be set at this level'
                    : l.value === null ? 'Not set'
                      : `${displayConfigValue(l.value, item.dataType)}${l.updatedBy ? ` · ${l.updatedBy}` : ''}${l.updatedAt ? ` · ${fromNow(l.updatedAt)}` : ''}`} />
              </ListItem>
            ))}
            <ListItem disableGutters sx={{ px: 1.5, borderRadius: 1, bgcolor: chain.data.winner === null ? 'action.selected' : undefined }}
              secondaryAction={chain.data.winner === null ? <Chip size="small" color="success" label="In effect" /> : undefined}>
              <ListItemText primary="Default" secondary={displayConfigValue(chain.data.defaultValue, item.dataType)} />
            </ListItem>
          </List>
        )}

        <Divider />
        <Typography variant="subtitle2">History</Typography>
        {history.error ? <ErrorState error={history.error} onRetry={history.refetch} /> : history.isPending ? <Skeleton height={80} /> :
          history.data.length === 0 ? <Typography variant="body2" color="text.secondary">No recorded changes.</Typography> : (
            <List dense disablePadding aria-label="Change history">
              {history.data.map((h) => (
                <ListItem key={h.id} disableGutters>
                  <ListItemText
                    primary={h.action === 'CONFIG_REMOVE'
                      ? `Override removed at ${SCOPE_LABEL[h.scope].toLowerCase()}${h.scopeName ? ` ${h.scopeName}` : ''} (was ${displayConfigValue(h.before, item.dataType)})`
                      : `Set to ${displayConfigValue(h.after, item.dataType)} at ${SCOPE_LABEL[h.scope].toLowerCase()}${h.scopeName ? ` ${h.scopeName}` : ''}${h.before != null ? ` (was ${displayConfigValue(h.before, item.dataType)})` : ''}`}
                    secondary={<Tooltip title={formatDateTime(h.at)}><span>{`${h.actorName ?? 'Unknown'} · ${fromNow(h.at)}`}</span></Tooltip>} />
                </ListItem>
              ))}
            </List>
          )}
      </Stack>
      {editing && <EditSettingDialog item={item} scope={scope} scopeId={scopeId} onClose={() => setEditing(false)} />}
      <Dialog open={confirmReset} onClose={() => setConfirmReset(false)}>
        <DialogTitle>Use inherited value</DialogTitle>
        <DialogContent>
          <DialogContentText>The override at this level is removed. {item.name} then follows the level above.</DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirmReset(false)}>Cancel</Button>
          <Button color="warning" variant="contained" disabled={reset.isPending} onClick={() => reset.mutate()}>Remove override</Button>
        </DialogActions>
      </Dialog>
    </Drawer>
  );
}

export function EditSettingDialog({ item, scope, scopeId, onClose }: {
  item: ConfigAdminItem; scope: ConfigScope; scopeId: string | null; onClose: () => void;
}) {
  const { enqueueSnackbar } = useSnackbar();
  const invalidate = useInvalidateConfig();
  const [state, setState] = useState<EditorState>(initialEditorState(item));
  const [localError, setLocalError] = useState<string | null>(null);
  const save = useMutation({
    mutationFn: (value: unknown) => configApi.set(scope, scopeId, item.key, value, item.version ?? -1),
    onSuccess: () => { invalidate(); enqueueSnackbar(`${item.name} updated`, { variant: 'success' }); onClose(); },
  });
  const submit = () => {
    setLocalError(null);
    const payload = toPayload(item, state);
    if ('error' in payload) { setLocalError(payload.error); return; }
    save.mutate(payload.value);
  };
  const conflict = isConflict(save.error);

  return (
    <Dialog open onClose={save.isPending ? undefined : onClose} maxWidth="sm" fullWidth>
      <DialogTitle>{item.name}</DialogTitle>
      <DialogContent dividers>
        <Stack spacing={2}>
          {conflict ? (
            <Alert severity="warning" action={<Button color="inherit" size="small" onClick={() => { invalidate(); onClose(); }}>Reload</Button>}>
              This setting was changed by someone else while you were editing. Reload to see the current value.
            </Alert>
          ) : (save.error || localError) && <Alert severity="error">{localError ?? errorMessage(save.error)}</Alert>}
          <ValueEditor config={item} state={state} onChange={setState} disabled={save.isPending} />
          <Typography variant="caption" color="text.secondary">
            Default: {displayConfigValue(item.defaultValue, item.dataType)} · Applies to this level and the levels below that do not set their own value.
          </Typography>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={save.isPending}>Cancel</Button>
        <Button variant="contained" onClick={submit} disabled={save.isPending || conflict}>Save</Button>
      </DialogActions>
    </Dialog>
  );
}
