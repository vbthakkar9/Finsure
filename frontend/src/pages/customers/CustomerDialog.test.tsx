import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { signedIn } from '@/test/signedIn';
import { CustomerDialog } from './CustomersPage';
import { customerApi } from '@/api/endpoints';
import { ApiError } from '@/api/client';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn(), permissions: vi.fn() },
    customerApi: { ...actual.customerApi, create: vi.fn() },
  };
});

describe('CustomerDialog', () => {
  beforeEach(() => {
    signedIn(['CUSTOMER_VIEW', 'CUSTOMER_MANAGE']);
    vi.mocked(customerApi.create).mockReset();
  });

  it('validates the mobile number before saving', async () => {
    renderWithProviders(<CustomerDialog customer={null} onClose={vi.fn()} />);
    await userEvent.type(screen.getByLabelText(/^Name/), 'Ramesh Patel');
    await userEvent.type(screen.getByLabelText(/^Mobile/), '12345');
    await userEvent.click(screen.getByRole('button', { name: 'Save customer' }));
    expect(await screen.findByText('Enter a 10-digit mobile number')).toBeInTheDocument();
    expect(customerApi.create).not.toHaveBeenCalled();
  });

  it('shows a mobile number already used by another customer', async () => {
    vi.mocked(customerApi.create).mockRejectedValue(new ApiError(409, 'DUPLICATE_MOBILE',
      'Mobile 9876543210 belongs to customer Suresh (CUS00004)',
      [{ field: 'mobile', message: 'Mobile 9876543210 belongs to customer Suresh (CUS00004)' }]));
    const onClose = vi.fn();
    renderWithProviders(<CustomerDialog customer={null} onClose={onClose} />);
    await userEvent.type(screen.getByLabelText(/^Name/), 'Ramesh Patel');
    await userEvent.type(screen.getByLabelText(/^Mobile/), '9876543210');
    await userEvent.type(screen.getByLabelText(/^Credit limit/), '5000');
    await userEvent.click(screen.getByRole('button', { name: 'Save customer' }));
    await waitFor(() => expect(customerApi.create).toHaveBeenCalledWith(expect.objectContaining({
      name: 'Ramesh Patel', mobile: '9876543210', creditLimit: 5000, customerType: 'RETAIL',
    })));
    await waitFor(() => expect(screen.getByLabelText(/^Mobile/)).toHaveAccessibleDescription(/belongs to customer Suresh/));
    expect(onClose).not.toHaveBeenCalled();
  });
});
