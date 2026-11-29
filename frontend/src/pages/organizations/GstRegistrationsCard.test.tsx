import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { GstRegistrationsCard } from './OrganizationPage';
import { authApi, organizationApi } from '@/api/endpoints';
import { ApiError } from '@/api/client';
import type { GstRegistration } from '@/types/api';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn().mockResolvedValue([]) },
    organizationApi: { ...actual.organizationApi, gstRegistrations: vi.fn(), addGstRegistration: vi.fn(), makePrimary: vi.fn() },
  };
});

const reg = (id: string, gstin: string, primary: boolean): GstRegistration => ({
  id, gstin, stateCode: gstin.slice(0, 2), legalName: null, tradeName: null, registrationType: 'REGULAR',
  effectiveFrom: null, effectiveTo: null, primary, status: 'ACTIVE', storesUsing: primary ? 2 : 0,
});

describe('GST registrations', () => {
  beforeEach(() => {
    vi.mocked(authApi.me).mockRejectedValue(new ApiError(401, 'UNAUTHENTICATED', 'Authentication required'));
    vi.mocked(organizationApi.gstRegistrations).mockResolvedValue([
      reg('g1', '24AAPFU0939F1ZV', true),
      reg('g2', '27AAPFU0939F1ZP', false),
    ]);
    vi.mocked(organizationApi.addGstRegistration).mockReset();
  });

  it('lists the GSTINs with their state and offers "make primary" only for the others', async () => {
    renderWithProviders(<GstRegistrationsCard orgId="o1" canManage />);
    expect(await screen.findByText('24AAPFU0939F1ZV')).toBeInTheDocument();
    expect(screen.getByText('Primary')).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Make primary' })).toHaveLength(1);
  });

  it('validates the GSTIN before calling the API', async () => {
    renderWithProviders(<GstRegistrationsCard orgId="o1" canManage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Add GSTIN' }));
    await userEvent.type(screen.getByLabelText(/GSTIN/), '24AAPFU0939F1ZX');
    await userEvent.click(screen.getByRole('button', { name: 'Add' }));
    expect(await screen.findByText('Enter a valid 15-character GSTIN')).toBeInTheDocument();
    expect(organizationApi.addGstRegistration).not.toHaveBeenCalled();
  });

  it('shows the server reason when a GSTIN is refused', async () => {
    vi.mocked(organizationApi.addGstRegistration).mockRejectedValue(
      new ApiError(409, 'GST_STATE_EXISTS', 'The organization already has an active GSTIN in this state'));
    renderWithProviders(<GstRegistrationsCard orgId="o1" canManage />);
    await userEvent.click(await screen.findByRole('button', { name: 'Add GSTIN' }));
    await userEvent.type(screen.getByLabelText(/GSTIN/), '27AAPFU0939F1ZV');
    await userEvent.click(screen.getByRole('button', { name: 'Add' }));
    await waitFor(() => expect(organizationApi.addGstRegistration).toHaveBeenCalled());
    expect(await screen.findByText(/already has an active GSTIN in this state/)).toBeInTheDocument();
  });

  it('is read-only without ORG_MANAGE', async () => {
    renderWithProviders(<GstRegistrationsCard orgId="o1" canManage={false} />);
    expect(await screen.findByText('27AAPFU0939F1ZP')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Add GSTIN' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Make primary' })).not.toBeInTheDocument();
  });
});
