import {
  Alert, Box, Button, Card, CardContent, Chip, Dialog, DialogActions, DialogContent, DialogTitle, MenuItem, Stack, TextField,
  Tooltip, Typography,
} from '@mui/material';
import SendOutlinedIcon from '@mui/icons-material/SendOutlined';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { platformApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { PageHeader } from '@/components/common/PageHeader';
import { ErrorState } from '@/components/common/States';
import { ServerDataTable, useDebouncedValue } from '@/components/tables/ServerDataTable';
import type { Column } from '@/components/tables/DataTable';
import { formatDateTime } from '@/utils/format';
import type { EmailRow, EmailStatus } from '@/types/api';

const STATUS_LABEL: Record<EmailStatus, string> = {
  PENDING: 'Waiting', SENDING: 'Sending', SENT: 'Sent', FAILED: 'Failed', CANCELLED: 'Cancelled',
};
const STATUS_COLOR: Record<EmailStatus, 'default' | 'info' | 'success' | 'error'> = {
  PENDING: 'info', SENDING: 'info', SENT: 'success', FAILED: 'error', CANCELLED: 'default',
};

/** Outgoing email: transport, delivery status, resend and cancel, and a test email. */
export function PlatformEmailsPage() {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [params] = useSearchParams();
  const [status, setStatus] = useState(params.get('status') ?? '');
  const [search, setSearch] = useState('');
  const q = useDebouncedValue(search, 300);
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);
  const [testOpen, setTestOpen] = useState(false);

  const info = useQuery({ queryKey: ['platform-email-status'], queryFn: platformApi.emailStatus });
  const list = useQuery({
    queryKey: ['platform-emails', status, q, page, size],
    queryFn: () => platformApi.emails({ status: status || undefined, q: q.trim() || undefined, page, size }),
    placeholderData: keepPreviousData,
    refetchInterval: 15_000,
  });
  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: ['platform-emails'] });
    queryClient.invalidateQueries({ queryKey: ['platform-email-status'] });
  };
  const resend = useMutation({
    mutationFn: platformApi.resendEmail,
    onSuccess: (row) => { enqueueSnackbar(`Email to ${row.recipient} queued again`, { variant: 'success' }); refresh(); },
    onError: (e) => enqueueSnackbar(errorMessage(e), { variant: 'error' }),
  });
  const cancel = useMutation({
    mutationFn: platformApi.cancelEmail,
    onSuccess: () => { enqueueSnackbar('Email cancelled', { variant: 'success' }); refresh(); },
    onError: (e) => enqueueSnackbar(errorMessage(e), { variant: 'error' }),
  });

  const columns: Column<EmailRow>[] = [
    { key: 'created', header: 'Queued', render: (r) => formatDateTime(r.createdAt) },
    { key: 'recipient', header: 'To', render: (r) => r.recipient },
    { key: 'subject', header: 'Subject', render: (r) => r.subject },
    {
      key: 'status', header: 'Status', render: (r) => (
        <Stack spacing={0.5} alignItems="flex-start">
          <Chip size="small" color={STATUS_COLOR[r.status]} label={STATUS_LABEL[r.status]} />
          {r.lastError && (
            <Tooltip title={r.lastError}>
              <Typography variant="caption" color={r.status === 'FAILED' ? 'error' : 'text.secondary'}
                sx={{ maxWidth: 320, display: 'block', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
                {r.lastError}
              </Typography>
            </Tooltip>
          )}
        </Stack>
      ),
    },
    { key: 'attempts', header: 'Attempts', align: 'right', render: (r) => r.attempts },
    {
      key: 'when', header: 'Sent / next try', render: (r) => r.sentAt ? formatDateTime(r.sentAt)
        : r.status === 'PENDING' ? `Next try ${formatDateTime(r.nextAttemptAt)}` : '',
    },
    {
      key: 'actions', header: '', align: 'right', render: (r) => (
        <>
          {(r.status === 'FAILED' || r.status === 'CANCELLED') && (
            <Button size="small" onClick={() => resend.mutate(r.id)} disabled={resend.isPending}>Send again</Button>
          )}
          {r.status === 'PENDING' && (
            <Button size="small" color="inherit" onClick={() => cancel.mutate(r.id)} disabled={cancel.isPending}>Cancel</Button>
          )}
        </>
      ),
    },
  ];

  return (
    <>
      <PageHeader title="Emails" subtitle="Password setup, password reset, invitation and renewal emails"
        actions={<Button variant="contained" startIcon={<SendOutlinedIcon />} onClick={() => setTestOpen(true)}>Send test email</Button>} />
      {info.error ? <ErrorState error={info.error} onRetry={info.refetch} /> : info.data && (
        <Card variant="outlined" sx={{ mb: 2 }}>
          <CardContent>
            {info.data.transport === 'log' ? (
              <Alert severity="warning" sx={{ mb: 2 }}>
                Emails are not delivered: they are written to the server log (development mode). Set
                FINSURE_MAIL_TRANSPORT=smtp and the FINSURE_SMTP_* settings on the server.
              </Alert>
            ) : (
              <Typography variant="body2" sx={{ mb: 1 }}>
                Delivered by SMTP through <b>{info.data.host}</b> from <b>{info.data.from}</b>.
              </Typography>
            )}
            <Box sx={{ display: 'flex', gap: 1, flexWrap: 'wrap' }}>
              {(Object.keys(STATUS_LABEL) as EmailStatus[]).map((s) => (
                <Chip key={s} variant={status === s ? 'filled' : 'outlined'} color={STATUS_COLOR[s]}
                  label={`${STATUS_LABEL[s]}: ${info.data.counts[s] ?? 0}`}
                  onClick={() => { setStatus(status === s ? '' : s); setPage(0); }} />
              ))}
            </Box>
            <Typography variant="caption" color="text.secondary" display="block" sx={{ mt: 1 }}>
              Failed sends are retried up to {info.data.maxAttempts} times. Emails are deleted after {info.data.retentionDays} days.
            </Typography>
          </CardContent>
        </Card>
      )}
      <ServerDataTable<EmailRow>
        data={list.data} loading={list.isPending} error={list.error} columns={columns} rowKey={(r) => r.id}
        page={page} pageSize={size} onPageChange={setPage} onPageSizeChange={(s) => { setSize(s); setPage(0); }}
        search={search} onSearchChange={(t) => { setSearch(t); setPage(0); }} searchPlaceholder="Search recipient or subject"
        toolbar={(
          <TextField select size="small" label="Status" value={status} sx={{ minWidth: 160 }}
            onChange={(e) => { setStatus(e.target.value); setPage(0); }}>
            <MenuItem value="">All</MenuItem>
            {(Object.keys(STATUS_LABEL) as EmailStatus[]).map((s) => <MenuItem key={s} value={s}>{STATUS_LABEL[s]}</MenuItem>)}
          </TextField>
        )}
        emptyMessage="No emails." />
      {testOpen && <TestEmailDialog onClose={() => setTestOpen(false)} />}
    </>
  );
}

function TestEmailDialog({ onClose }: { onClose: () => void }) {
  const [to, setTo] = useState('');
  const send = useMutation({ mutationFn: () => platformApi.testEmail(to.trim()) });
  const valid = /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(to.trim());
  return (
    <Dialog open onClose={onClose} fullWidth maxWidth="xs">
      <DialogTitle>Send test email</DialogTitle>
      <DialogContent>
        <TextField autoFocus fullWidth label="Send to" type="email" value={to} onChange={(e) => setTo(e.target.value)}
          sx={{ mt: 1 }} helperText="Sent now through the configured mail server." />
        {send.data?.sent && <Alert severity="success" sx={{ mt: 2 }}>Test email sent. Check the inbox (and spam folder).</Alert>}
        {send.data && !send.data.sent && <Alert severity="error" sx={{ mt: 2 }}>Sending failed: {send.data.error}</Alert>}
        {send.error && <Alert severity="error" sx={{ mt: 2 }}>{errorMessage(send.error)}</Alert>}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose}>Close</Button>
        <Button variant="contained" disabled={!valid || send.isPending} onClick={() => send.mutate()}>Send</Button>
      </DialogActions>
    </Dialog>
  );
}
