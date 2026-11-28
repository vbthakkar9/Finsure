import { Alert, Box, Button, Link, Stack, Typography } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useState } from 'react';
import { Link as RouterLink, useNavigate, useSearchParams } from 'react-router-dom';
import { useSnackbar } from 'notistack';
import { z } from 'zod';
import { authApi } from '@/api/endpoints';
import { errorMessage } from '@/api/client';
import { FormTextField } from '@/components/forms/FormFields';
import { forgotSchema, resetSchema } from '@/validations/schemas';

export function ForgotPasswordPage() {
  const [sent, setSent] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const { control, handleSubmit, formState } = useForm<z.infer<typeof forgotSchema>>({
    resolver: zodResolver(forgotSchema), defaultValues: { email: '' },
  });

  const onSubmit = handleSubmit(async ({ email }) => {
    setError(null);
    try {
      await authApi.forgotPassword(email);
      setSent(true);
    } catch (e) {
      setError(errorMessage(e));
    }
  });

  return (
    <Box component="form" onSubmit={onSubmit} noValidate>
      <Typography variant="h5" component="h1">Reset your password</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5, mb: 3 }}>
        Enter your account email and we'll send you a reset link.
      </Typography>
      <Stack spacing={2}>
        {error && <Alert severity="error">{error}</Alert>}
        {sent ? (
          <Alert severity="success">If an account exists for that email, a reset link has been sent. Check your inbox.</Alert>
        ) : (
          <>
            <FormTextField control={control} name="email" label="Email" type="email" autoFocus />
            <Button type="submit" variant="contained" size="large" disabled={formState.isSubmitting}>Send reset link</Button>
          </>
        )}
        <Link component={RouterLink} to="/login" variant="body2" sx={{ textAlign: 'center' }}>Back to sign in</Link>
      </Stack>
    </Box>
  );
}

export function ResetPasswordPage() {
  const [params] = useSearchParams();
  const token = params.get('token') ?? '';
  const navigate = useNavigate();
  const { enqueueSnackbar } = useSnackbar();
  const [error, setError] = useState<string | null>(null);
  const { control, handleSubmit, formState } = useForm<z.infer<typeof resetSchema>>({
    resolver: zodResolver(resetSchema), defaultValues: { password: '', confirmPassword: '' },
  });

  const onSubmit = handleSubmit(async ({ password }) => {
    setError(null);
    try {
      await authApi.resetPassword(token, password);
      enqueueSnackbar('Password updated. Sign in with your new password.', { variant: 'success' });
      navigate('/login', { replace: true });
    } catch (e) {
      setError(errorMessage(e));
    }
  });

  return (
    <Box component="form" onSubmit={onSubmit} noValidate>
      <Typography variant="h5" component="h1">Choose a new password</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5, mb: 3 }}>
        All existing sessions will be signed out.
      </Typography>
      <Stack spacing={2}>
        {!token && <Alert severity="warning">This reset link is incomplete. Request a new one.</Alert>}
        {error && <Alert severity="error">{error}</Alert>}
        <FormTextField control={control} name="password" label="New password" type="password" autoComplete="new-password" autoFocus />
        <FormTextField control={control} name="confirmPassword" label="Confirm new password" type="password" autoComplete="new-password" />
        <Button type="submit" variant="contained" size="large" disabled={!token || formState.isSubmitting}>Update password</Button>
        <Link component={RouterLink} to="/forgot-password" variant="body2" sx={{ textAlign: 'center' }}>Request a new link</Link>
      </Stack>
    </Box>
  );
}
