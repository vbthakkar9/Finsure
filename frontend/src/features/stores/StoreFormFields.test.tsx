import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useForm } from 'react-hook-form';
import { describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { storeDetailsSchema, type StoreDetailsForm } from '@/validations/schemas';
import { EMPTY_STORE, StoreFormFields, storeInput } from './StoreFormFields';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn().mockRejectedValue(new Error('signed out')) },
    meApi: { ...actual.meApi, context: vi.fn().mockResolvedValue([]) },
  };
});

const GSTIN = '24ABCDE1234F1Z6';

function Harness({ allowAutomaticScheme }: { allowAutomaticScheme?: boolean }) {
  const { control } = useForm<StoreDetailsForm>({ defaultValues: EMPTY_STORE });
  return <StoreFormFields control={control} allowAutomaticScheme={allowAutomaticScheme} />;
}

describe('StoreFormFields GST scheme', () => {
  it('asks for the store GSTIN unless the store is unregistered', async () => {
    renderWithProviders(<Harness />);
    expect(screen.getByLabelText('GSTIN')).toBeInTheDocument();
    expect(screen.getByLabelText('Legal name on bills')).toBeInTheDocument();

    await userEvent.click(screen.getByLabelText('GST scheme'));
    await userEvent.click(await screen.findByRole('option', { name: /^Unregistered/ }));
    expect(screen.queryByLabelText('GSTIN')).not.toBeInTheDocument();
    expect(screen.getByText(/Cash memo/)).toBeInTheDocument();

    await userEvent.click(screen.getByLabelText('GST scheme'));
    await userEvent.click(await screen.findByRole('option', { name: /^Composition/ }));
    expect(screen.getByLabelText(/GSTIN/)).toBeRequired();
    expect(screen.getByText(/Bill of supply/)).toBeInTheDocument();
  });

  it('offers Automatic only for new stores', async () => {
    renderWithProviders(<Harness allowAutomaticScheme={false} />);
    await userEvent.click(screen.getByLabelText('GST scheme'));
    expect(screen.queryByRole('option', { name: /^Automatic/ })).not.toBeInTheDocument();
    expect(screen.getAllByRole('option')).toHaveLength(3);
  });

  it('never sends a GSTIN for an unregistered store', () => {
    const unregistered = storeInput({ gstScheme: 'UNREGISTERED', gstin: GSTIN, gstLegalName: 'Alpha LLP' });
    expect(unregistered.gstin).toBeUndefined();
    expect(unregistered.gstLegalName).toBeUndefined();
    expect(storeInput({ gstScheme: 'COMPOSITION', gstin: ' 24abcde1234f1z6 ' }).gstin).toBe(GSTIN);
  });

  it('requires a GSTIN of the store state for regular and composition stores', () => {
    const base = { ...EMPTY_STORE, name: 'Main store' };
    expect(storeDetailsSchema.safeParse({ ...base, gstScheme: 'REGULAR' }).success).toBe(false);
    expect(storeDetailsSchema.safeParse({ ...base, gstScheme: 'REGULAR', gstin: GSTIN }).success).toBe(true);
    expect(storeDetailsSchema.safeParse({ ...base, gstScheme: 'REGULAR', gstin: GSTIN, stateCode: '27' }).success).toBe(false);
    expect(storeDetailsSchema.safeParse({ ...base, gstScheme: 'UNREGISTERED' }).success).toBe(true);
  });
});
