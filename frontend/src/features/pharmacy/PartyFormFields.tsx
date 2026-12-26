import { Grid } from '@mui/material';
import type { Control, FieldValues, Path } from 'react-hook-form';
import { FormTextField, StateSelect } from '@/components/forms/FormFields';

/** Contact, GSTIN, licence and address fields shared by the customer and supplier forms. */
export function PartyFormFields<T extends FieldValues>({ control, gstinRequired = false }: { control: Control<T>; gstinRequired?: boolean }) {
  const n = (name: string) => name as Path<T>;
  return (
    <>
      <Grid size={{ xs: 12, sm: 6 }}><FormTextField control={control} name={n('mobile')} label="Mobile" fullWidth inputMode="tel" /></Grid>
      <Grid size={{ xs: 12, sm: 6 }}><FormTextField control={control} name={n('email')} label="Email" fullWidth type="email" /></Grid>
      <Grid size={{ xs: 12, sm: 6 }}><FormTextField control={control} name={n('gstin')} label="GSTIN" required={gstinRequired} fullWidth helperText="The state follows the GSTIN" /></Grid>
      <Grid size={{ xs: 12, sm: 6 }}><FormTextField control={control} name={n('drugLicenseNo')} label="Drug licence no." fullWidth /></Grid>
      <Grid size={12}><FormTextField control={control} name={n('addressLine1')} label="Address line 1" fullWidth /></Grid>
      <Grid size={12}><FormTextField control={control} name={n('addressLine2')} label="Address line 2" fullWidth /></Grid>
      <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name={n('city')} label="City" fullWidth /></Grid>
      <Grid size={{ xs: 12, sm: 4 }}><StateSelect control={control} name={n('stateCode')} label="State" fullWidth /></Grid>
      <Grid size={{ xs: 12, sm: 4 }}><FormTextField control={control} name={n('pincode')} label="PIN code" fullWidth inputMode="numeric" /></Grid>
    </>
  );
}
