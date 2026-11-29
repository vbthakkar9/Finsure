import { Alert, Box, Button, Link, Skeleton, Stack, TextField, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink, useNavigate, useSearchParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { invitationApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { ME_QUERY_KEY } from '@/context/AuthContext';
import { passwordField } from '@/validations/schemas';
import { formatDateTime } from '@/utils/format';

/**
 * Public page opened from the invitation email. New people choose a name and password;
 * people who already have a Finsure account confirm with their current password.
 * Accepting signs the person in.
 */
export function AcceptInvitationPage() {
  const [params] = useSearchParams();
  const token = params.get('token') ?? '';
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [fullName, setFullName] = useState('');
  const [mobile, setMobile] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [touched, setTouched] = useState(false);

  const preview = useQuery({
    queryKey: ['invitation-preview', token],
    queryFn: () => invitationApi.preview(token),
    enabled: !!token,
    retry: false,
  });
  const existing = preview.data?.existingAccount ?? false;

  const accept = useMutation({
    mutationFn: () => invitationApi.accept({
      token,
      password,
      fullName: existing ? undefined : (fullName.trim() || preview.data?.fullName || undefined),
      mobile: existing ? undefined : mobile.trim() || undefined,
    }),
    onSuccess: (me) => {
      queryClient.removeQueries({ predicate: (q) => q.queryKey[0] !== 'auth' });
      queryClient.setQueryData(ME_QUERY_KEY, me);
      enqueueSnackbar(`Welcome to ${preview.data?.organizationName ?? 'Finsure'}`, { variant: 'success' });
      navigate('/', { replace: true });
    },
  });

  const effectiveName = fullName.trim() || preview.data?.fullName || '';
  const passwordCheck = passwordField.safeParse(password);
  const errors = {
    fullName: !existing && effectiveName.length < 2 ? 'Enter your name' : null,
    password: existing ? (password ? null : 'Enter your password') : passwordCheck.success ? null : passwordCheck.error.issues[0].message,
    confirm: !existing && password !== confirmPassword ? 'Passwords do not match' : null,
  };
  const valid = !errors.fullName && !errors.password && !errors.confirm;

  if (!token) {
    return <Alert severity="warning">This invitation link is incomplete. Ask the person who invited you to send it again.</Alert>;
  }
  if (preview.isPending) {
    return <Stack spacing={2}><Skeleton variant="text" height={40} /><Skeleton variant="rounded" height={160} /></Stack>;
  }
  if (preview.error) {
    return (
      <Stack spacing={2}>
        <Typography variant="h5" component="h1">Invitation unavailable</Typography>
        <Alert severity="error">{errorMessage(preview.error)}</Alert>
        <Typography variant="body2" color="text.secondary">Invitations can be used once and expire. Ask the person who invited you to resend it.</Typography>
        <Link component={RouterLink} to="/login" variant="body2">Go to sign in</Link>
      </Stack>
    );
  }
  const inv = preview.data;

  return (
    <Box component="form" noValidate onSubmit={(e) => { e.preventDefault(); setTouched(true); if (valid) accept.mutate(); }}>
      <Typography variant="h5" component="h1">Join {inv.organizationName}</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5, mb: 3 }}>
        {inv.inviterName} invited <strong>{inv.email}</strong> as {inv.roleName} ({inv.scopeName}).
        The invitation expires {formatDateTime(inv.expiresAt)}.
      </Typography>
      <Stack spacing={2}>
        {accept.error && <Alert severity="error">{errorMessage(accept.error)}</Alert>}
        {existing ? (
          <>
            <Alert severity="info">You already have a Finsure account. Enter its password to add this organization to it.</Alert>
            <TextField label="Password" type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoFocus
              autoComplete="current-password" error={touched && !!errors.password} helperText={touched ? errors.password : undefined} />
            <Link component={RouterLink} to="/forgot-password" variant="body2">Forgot your password?</Link>
          </>
        ) : (
          <>
            <TextField label="Full name" value={fullName} placeholder={inv.fullName ?? ''} onChange={(e) => setFullName(e.target.value)} autoFocus
              error={touched && !!errors.fullName} helperText={touched ? errors.fullName : undefined} inputProps={{ maxLength: 200 }} />
            <TextField label="Mobile (optional)" value={mobile} onChange={(e) => setMobile(e.target.value)} inputProps={{ maxLength: 20 }} />
            <TextField label="Choose a password" type="password" value={password} onChange={(e) => setPassword(e.target.value)}
              autoComplete="new-password" error={touched && !!errors.password}
              helperText={touched && errors.password ? errors.password : 'At least 8 characters with letters and digits'} />
            <TextField label="Confirm password" type="password" value={confirmPassword} onChange={(e) => setConfirmPassword(e.target.value)}
              autoComplete="new-password" error={touched && !!errors.confirm} helperText={touched ? errors.confirm : undefined} />
          </>
        )}
        <Button type="submit" variant="contained" size="large" disabled={accept.isPending}>Accept invitation</Button>
      </Stack>
    </Box>
  );
}
