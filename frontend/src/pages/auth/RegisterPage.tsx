import { Alert, Box, Button, Divider, Link, Stack, Typography } from '@mui/material';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { useState } from 'react';
import { Link as RouterLink, useNavigate } from 'react-router-dom';
import { useAuth } from '@/context/AuthContext';
import { ApiError, errorMessage } from '@/api/client';
import { FormTextField, StateSelect } from '@/components/forms/FormFields';
import { compact, registerSchema, type RegisterForm } from '@/validations/schemas';

/**
 * Owner registration. A single-store pharmacy only needs a name, email, password and
 * business name. The organization, company and first store are created automatically.
 */
export function RegisterPage() {
  const { register } = useAuth();
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  const { control, handleSubmit, formState, setError: setFieldError } = useForm<RegisterForm>({
    resolver: zodResolver(registerSchema),
    defaultValues: {
      fullName: '', email: '', mobile: '', password: '', confirmPassword: '', businessName: '', gstin: '',
      storeName: '', storeCity: '', storeStateCode: '', storePincode: '', drugLicenseNumber: '',
    },
  });

  const onSubmit = handleSubmit(async ({ confirmPassword: _ignored, ...values }) => {
    setError(null);
    try {
      await register(compact(values));
      navigate('/', { replace: true });
    } catch (e) {
      if (e instanceof ApiError && e.fieldErrors.length > 0) {
        e.fieldErrors.forEach((fe) => setFieldError(fe.field as keyof RegisterForm, { message: fe.message }));
      }
      setError(errorMessage(e));
    }
  });

  return (
    <Box component="form" onSubmit={onSubmit} noValidate>
      <Typography variant="h5" component="h1">Create your Finsure account</Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5, mb: 3 }}>
        Start with one store. You can add more stores, companies and GST registrations later.
      </Typography>
      <Stack spacing={2}>
        {error && <Alert severity="error" role="alert">{error}</Alert>}
        <FormTextField control={control} name="fullName" label="Your name" autoComplete="name" autoFocus required />
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          <FormTextField control={control} name="email" label="Email" type="email" autoComplete="email" required />
          <FormTextField control={control} name="mobile" label="Mobile" autoComplete="tel" />
        </Stack>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          <FormTextField control={control} name="password" label="Password" type="password" autoComplete="new-password" required />
          <FormTextField control={control} name="confirmPassword" label="Confirm password" type="password" autoComplete="new-password" required />
        </Stack>
        <Divider textAlign="left"><Typography variant="caption" color="text.secondary">Business</Typography></Divider>
        <FormTextField control={control} name="businessName" label="Business / pharmacy name" required />
        <FormTextField control={control} name="gstin" label="GSTIN (optional)" inputProps={{ style: { textTransform: 'uppercase' } }} />
        <Divider textAlign="left"><Typography variant="caption" color="text.secondary">First store</Typography></Divider>
        <FormTextField control={control} name="storeName" label="Store name" placeholder="Main Store" />
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          <FormTextField control={control} name="storeCity" label="City" />
          <FormTextField control={control} name="storePincode" label="PIN code" inputMode="numeric" />
        </Stack>
        <StateSelect control={control} name="storeStateCode" label="State" />
        <FormTextField control={control} name="drugLicenseNumber" label="Drug licence number (optional)" />
        <Button type="submit" variant="contained" size="large" disabled={formState.isSubmitting}>
          {formState.isSubmitting ? 'Creating account…' : 'Create account'}
        </Button>
        <Typography variant="body2" color="text.secondary" sx={{ textAlign: 'center' }}>
          Already registered? <Link component={RouterLink} to="/login">Sign in</Link>
        </Typography>
      </Stack>
    </Box>
  );
}
