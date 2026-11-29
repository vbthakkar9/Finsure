import { Alert, Box, Button, Link, Skeleton, Stack, TextField, Typography } from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link as RouterLink, useNavigate, useSearchParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { authApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { ME_QUERY_KEY } from '@/context/AuthContext';
import { passwordField } from '@/validations/schemas';

/**
 * Public page opened from the "your Finsure account" email that a platform administrator's tenant
 * creation sends to a new owner. The owner chooses a password and is signed in.
 */
export function SetPasswordPage() {
  const [params] = useSearchParams();
  const token = params.get('token') ?? '';
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const [fullName, setFullName] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [touched, setTouched] = useState(false);

  const preview = useQuery({
    queryKey: ['account-setup-preview', token],
    queryFn: () => authApi.accountSetupPreview(token),
    enabled: !!token,
    retry: false,
  });

  const complete = useMutation({
    mutationFn: () => authApi.completeAccountSetup({
      token, password, fullName: fullName.trim() || undefined,
    }),
    onSuccess: (me) => {
      queryClient.removeQueries({ predicate: (q) => q.queryKey[0] !== 'auth' });
      queryClient.setQueryData(ME_QUERY_KEY, me);
      enqueueSnackbar('Your account is ready', { variant: 'success' });
      navigate('/', { replace: true });
    },
  });

  const passwordCheck = passwordField.safeParse(password);
  const errors = {
    password: passwordCheck.success ? null : passwordCheck.error.issues[0].message,
    confirm: password !== confirmPassword ? 'Passwords do not match' : null,
  };
  const valid = !errors.password && !errors.confirm;

  if (!token) {
    return <Alert severity="warning">This link is incomplete. Open the link from your email again.</Alert>;
  }
  if (preview.isPending) {
    return <Stack spacing={2}><Skeleton variant="text" height={40} /><Skeleton variant="rounded" height={160} /></Stack>;
  }
  if (preview.error) {
    return (
      <Stack spacing={2}>
        <Typography variant="h5" component="h1">Link unavailable</Typography>
        <Alert severity="error">{errorMessage(preview.error)}</Alert>
        <Typography variant="body2" color="text.secondary">
          Set-password links work once and expire. If you already chose a password, sign in.
        </Typography>
        <Link component={RouterLink} to="/login" variant="body2">Go to sign in</Link>
      </Stack>
    );
  }
  const info = preview.data;

  return (
    <Box component="form" noValidate onSubmit={(e) => { e.preventDefault(); setTouched(true); if (valid) complete.mutate(); }}>
      <Typography variant="h5" component="h1">Set up your account</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5, mb: 3 }}>
        {info.tenantName ? <>Finsure account for <strong>{info.tenantName}</strong>. </> : null}
        You sign in as <strong>{info.email}</strong>.
      </Typography>
      <Stack spacing={2}>
        {complete.error && <Alert severity="error">{errorMessage(complete.error)}</Alert>}
        <TextField label="Full name" value={fullName} placeholder={info.fullName ?? ''} onChange={(e) => setFullName(e.target.value)}
          helperText={info.fullName ? `Leave empty to keep "${info.fullName}"` : undefined} inputProps={{ maxLength: 150 }} />
        <TextField label="Choose a password" type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoFocus
          autoComplete="new-password" error={touched && !!errors.password}
          helperText={touched && errors.password ? errors.password : 'At least 8 characters with letters and digits'} />
        <TextField label="Confirm password" type="password" value={confirmPassword} onChange={(e) => setConfirmPassword(e.target.value)}
          autoComplete="new-password" error={touched && !!errors.confirm} helperText={touched ? errors.confirm : undefined} />
        <Button type="submit" variant="contained" size="large" disabled={complete.isPending}>Save password and sign in</Button>
      </Stack>
    </Box>
  );
}
