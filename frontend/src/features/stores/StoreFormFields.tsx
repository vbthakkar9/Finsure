import { Box, Stack } from '@mui/material';
import type { Control, FieldValues, Path } from 'react-hook-form';
import { FormSelect, FormTextField, StateSelect } from '@/components/forms/FormFields';
import { stateName } from '@/utils/indianStates';
import { STORE_TYPES } from '@/validations/schemas';
import type { GstRegistration } from '@/types/api';

/**
 * Store fields used by create/edit dialogs and the onboarding wizard.
 * `prefix` lets the same fields live inside an array form (e.g. "stores.0.store").
 */
export function StoreFormFields<T extends FieldValues>({ control, prefix, gstRegistrations }: {
  control: Control<T>;
  prefix?: string;
  gstRegistrations?: GstRegistration[];
}) {
  const n = (field: string) => (prefix ? `${prefix}.${field}` : field) as Path<T>;
  return (
    <Stack spacing={2}>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
        <Box sx={{ flex: 2 }}><FormTextField control={control} name={n('name')} label="Store name" required /></Box>
        <Box sx={{ flex: 1 }}><FormTextField control={control} name={n('code')} label="Code" placeholder="Auto" helperText="Leave empty to generate" /></Box>
      </Stack>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
        <FormSelect control={control} name={n('storeType')} label="Store type" options={STORE_TYPES} />
        <FormTextField control={control} name={n('drugLicenseNumber')} label="Drug licence number" />
      </Stack>
      {gstRegistrations && gstRegistrations.length > 0 && (
        <FormSelect control={control} name={n('gstRegistrationId')} label="GST registration"
          helperText="Automatic uses the GSTIN of the store's state (or the primary GSTIN when no state is given)"
          options={[{ value: '', label: 'Automatic' }, ...gstRegistrations.filter((g) => g.status === 'ACTIVE').map((g) => ({
            value: g.id, label: `${g.gstin} · ${stateName(g.stateCode)}${g.primary ? ' (primary)' : ''}`,
          }))]} />
      )}
      <FormTextField control={control} name={n('addressLine1')} label="Address" />
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
        <FormTextField control={control} name={n('city')} label="City" />
        <FormTextField control={control} name={n('pincode')} label="PIN code" inputMode="numeric" />
      </Stack>
      <StateSelect control={control} name={n('stateCode')} label="State" />
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
        <FormTextField control={control} name={n('phone')} label="Phone" />
        <FormTextField control={control} name={n('email')} label="Email" type="email" />
      </Stack>
    </Stack>
  );
}

export const EMPTY_STORE = {
  name: '', code: '', storeType: 'RETAIL' as const, gstRegistrationId: '', drugLicenseNumber: '', phone: '', email: '',
  addressLine1: '', addressLine2: '', city: '', district: '', stateCode: '', pincode: '',
};
