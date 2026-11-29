import { Alert, Box, Button, Card, CardContent, CardHeader, Chip, Grid, IconButton, Stack, TextField, Tooltip, Typography } from '@mui/material';
import LogoutIcon from '@mui/icons-material/Logout';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useSnackbar } from 'notistack';
import { profileApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { useAuth } from '@/context/AuthContext';
import { ErrorState, TableSkeleton } from '@/components/common/States';
import { PageHeader } from '@/components/common/PageHeader';
import { DataTable } from '@/components/tables/DataTable';
import { passwordField } from '@/validations/schemas';
import { formatDateTime, fromNow } from '@/utils/format';
import type { SessionInfo } from '@/types/api';
import { PreferencesCard } from '@/features/configuration/PreferencesCard';

export function ProfilePage() {
  const { user } = useAuth();
  return (
    <>
      <PageHeader title="My profile" subtitle={user?.email} />
      <Grid container spacing={2}>
        <Grid size={{ xs: 12, md: 6 }}><ProfileCard /></Grid>
        <Grid size={{ xs: 12, md: 6 }}><PasswordCard /></Grid>
        <Grid size={12}><PreferencesCard /></Grid>
        <Grid size={12}><SessionsCard /></Grid>
      </Grid>
    </>
  );
}

function ProfileCard() {
  const { user, refresh } = useAuth();
  const { enqueueSnackbar } = useSnackbar();
  const [fullName, setFullName] = useState(user?.fullName ?? '');
  const [mobile, setMobile] = useState(user?.mobile ?? '');
  useEffect(() => { setFullName(user?.fullName ?? ''); setMobile(user?.mobile ?? ''); }, [user]);
  const mutation = useMutation({
    mutationFn: () => profileApi.update({ fullName: fullName.trim(), mobile: mobile.trim() || undefined }),
    onSuccess: async () => { await refresh(); enqueueSnackbar('Profile updated', { variant: 'success' }); },
  });
  const nameValid = fullName.trim().length >= 2;
  const mobileValid = mobile.trim() === '' || /^[+0-9 -]{7,20}$/.test(mobile.trim());
  return (
    <Card>
      <CardHeader title="Details" titleTypographyProps={{ variant: 'h6' }} />
      <CardContent>
        <Stack component="form" spacing={2} noValidate onSubmit={(e) => { e.preventDefault(); if (nameValid && mobileValid) mutation.mutate(); }}>
          {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
          <TextField label="Full name" value={fullName} onChange={(e) => setFullName(e.target.value)} required
            error={!nameValid} helperText={!nameValid ? 'Enter your name' : undefined} inputProps={{ maxLength: 200 }} />
          <TextField label="Mobile" value={mobile} onChange={(e) => setMobile(e.target.value)}
            error={!mobileValid} helperText={!mobileValid ? 'Enter a valid phone number' : undefined} inputProps={{ maxLength: 20 }} />
          <Box><Button type="submit" variant="contained" disabled={mutation.isPending}>Save</Button></Box>
        </Stack>
      </CardContent>
    </Card>
  );
}

function PasswordCard() {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [touched, setTouched] = useState(false);
  const check = passwordField.safeParse(next);
  const errors = {
    current: current ? null : 'Enter your current password',
    next: check.success ? null : check.error.issues[0].message,
    confirm: next === confirm ? null : 'Passwords do not match',
  };
  const mutation = useMutation({
    mutationFn: () => profileApi.changePassword(current, next),
    onSuccess: (r) => {
      setCurrent(''); setNext(''); setConfirm(''); setTouched(false);
      queryClient.invalidateQueries({ queryKey: ['my-sessions'] });
      enqueueSnackbar(r.sessionsEnded > 0 ? `Password changed. ${r.sessionsEnded} other session(s) signed out.` : 'Password changed', { variant: 'success' });
    },
  });
  return (
    <Card>
      <CardHeader title="Change password" titleTypographyProps={{ variant: 'h6' }} subheader="Your other sessions are signed out." />
      <CardContent>
        <Stack component="form" spacing={2} noValidate
          onSubmit={(e) => { e.preventDefault(); setTouched(true); if (!errors.current && !errors.next && !errors.confirm) mutation.mutate(); }}>
          {mutation.error && <Alert severity="error">{errorMessage(mutation.error)}</Alert>}
          <TextField label="Current password" type="password" autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)}
            error={touched && !!errors.current} helperText={touched ? errors.current : undefined} />
          <TextField label="New password" type="password" autoComplete="new-password" value={next} onChange={(e) => setNext(e.target.value)}
            error={touched && !!errors.next} helperText={touched && errors.next ? errors.next : 'At least 8 characters with letters and digits'} />
          <TextField label="Confirm new password" type="password" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)}
            error={touched && !!errors.confirm} helperText={touched ? errors.confirm : undefined} />
          <Box><Button type="submit" variant="contained" disabled={mutation.isPending}>Change password</Button></Box>
        </Stack>
      </CardContent>
    </Card>
  );
}

function SessionsCard() {
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const { data, isPending, error } = useQuery({ queryKey: ['my-sessions'], queryFn: profileApi.sessions });
  const revoke = useMutation({
    mutationFn: (s: SessionInfo) => profileApi.revokeSession(s.handle),
    onSuccess: () => { enqueueSnackbar('Session signed out', { variant: 'success' }); queryClient.invalidateQueries({ queryKey: ['my-sessions'] }); },
    onError: (e) => enqueueSnackbar(errorMessage(e), { variant: 'error' }),
  });
  return (
    <Card>
      <CardHeader title="Where you're signed in" titleTypographyProps={{ variant: 'h6' }} />
      <CardContent>
        {error ? <ErrorState error={error} /> : isPending ? <TableSkeleton rows={2} /> : (
          <DataTable<SessionInfo> rows={data} rowKey={(s) => s.handle} searchPlaceholder="Search sessions" emptyMessage="No active sessions"
            columns={[
              { key: 'device', header: 'Device', value: (s) => s.userAgent ?? '',
                render: (s) => <Typography variant="body2" noWrap sx={{ maxWidth: 360 }}>{s.userAgent ?? 'Unknown device'} {s.current && <Chip size="small" color="primary" label="This session" sx={{ ml: 1 }} />}</Typography> },
              { key: 'ip', header: 'IP address', value: (s) => s.ipAddress ?? '', render: (s) => s.ipAddress ?? '-' },
              { key: 'started', header: 'Signed in', value: (s) => s.createdAt, render: (s) => formatDateTime(s.createdAt) },
              { key: 'last', header: 'Last active', value: (s) => s.lastAccessedAt, render: (s) => fromNow(s.lastAccessedAt) },
              { key: 'actions', header: '', align: 'right',
                render: (s) => !s.current && (
                  <Tooltip title="Sign out this session">
                    <IconButton size="small" aria-label="Sign out this session" onClick={() => revoke.mutate(s)} disabled={revoke.isPending}><LogoutIcon fontSize="small" /></IconButton>
                  </Tooltip>
                ) },
            ]} />
        )}
      </CardContent>
    </Card>
  );
}
