import { Box, Stack } from '@mui/material';
import { useWatch, type Control, type FieldValues, type Path } from 'react-hook-form';
import { FormSelect, FormTextField, StateSelect } from '@/components/forms/FormFields';
import { GST_SCHEMES, STORE_TYPES } from '@/validations/schemas';

/**
 * Store fields used by create/edit dialogs and the onboarding wizard.
 * `prefix` lets the same fields live inside an array form (e.g. "stores.0.store").
 * `allowAutomaticScheme` offers "Automatic" for the GST scheme (new stores only).
 * Regular and composition stores carry their own GSTIN (any PAN) and the legal name printed on bills.
 */
export function StoreFormFields<T extends FieldValues>({ control, prefix, allowAutomaticScheme = true }: {
  control: Control<T>;
  prefix?: string;
  allowAutomaticScheme?: boolean;
}) {
  const n = (field: string) => (prefix ? `${prefix}.${field}` : field) as Path<T>;
  const scheme = useWatch({ control, name: n('gstScheme') }) as string | undefined;
  const schemeOptions = allowAutomaticScheme
    ? [{ value: '', label: 'Automatic (regular with a GSTIN, else unregistered)' }, ...GST_SCHEMES]
    : GST_SCHEMES;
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
      <FormSelect control={control} name={n('gstScheme')} label="GST scheme" options={schemeOptions}
        helperText={scheme === 'COMPOSITION' ? 'Bills are printed as "Bill of supply" without GST'
          : scheme === 'UNREGISTERED' ? 'Bills are printed as "Cash memo" without GSTIN or GST'
            : 'Regular and composition stores need the store\'s GSTIN'} />
      {scheme !== 'UNREGISTERED' && (
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
          <FormTextField control={control} name={n('gstin')} label="GSTIN" fullWidth
            required={scheme === 'REGULAR' || scheme === 'COMPOSITION'}
            inputProps={{ style: { textTransform: 'uppercase' }, maxLength: 15 }}
            helperText="Any PAN. The first two digits set the store's state" />
          <FormTextField control={control} name={n('gstLegalName')} label="Legal name on bills" fullWidth
            helperText="Legal name of the GSTIN holder. Empty = the organization's legal name" />
        </Stack>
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
  name: '', code: '', storeType: 'RETAIL' as const, gstScheme: '' as const, gstin: '', gstLegalName: '', drugLicenseNumber: '',
  phone: '', email: '', addressLine1: '', addressLine2: '', city: '', district: '', stateCode: '', pincode: '',
};

/** Form values to the API body: an unregistered store never sends a GSTIN or legal name. */
export function storeInput<V extends { gstScheme?: string; gstin?: string; gstLegalName?: string }>(values: V) {
  if (values.gstScheme !== 'UNREGISTERED') return { ...values, gstin: values.gstin?.trim().toUpperCase() };
  return { ...values, gstin: undefined, gstLegalName: undefined };
}
