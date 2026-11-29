import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { AcceptInvitationPage } from './AcceptInvitationPage';
import { authApi, invitationApi } from '@/api/endpoints';
import { ApiError } from '@/api/client';
import type { InvitationPreview } from '@/types/api';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn().mockResolvedValue([]) },
    invitationApi: { ...actual.invitationApi, preview: vi.fn(), accept: vi.fn() },
  };
});

const PREVIEW: InvitationPreview = {
  email: 'staff@example.com', fullName: null, organizationName: 'Sharma Medicals', inviterName: 'Ravi Sharma',
  roleName: 'Billing operator', scopeType: 'STORE', scopeName: 'Main (ST001)', existingAccount: false,
  expiresAt: '2030-01-01T00:00:00Z',
};

function renderPage(token = 'tok123') {
  return renderWithProviders(
    <Routes>
      <Route path="/accept-invitation" element={<AcceptInvitationPage />} />
      <Route path="/" element={<div>Dashboard home</div>} />
    </Routes>,
    { route: `/accept-invitation?token=${token}` },
  );
}

describe('AcceptInvitationPage', () => {
  beforeEach(() => {
    vi.mocked(authApi.me).mockRejectedValue(new ApiError(401, 'UNAUTHENTICATED', 'Authentication required'));
    vi.mocked(invitationApi.accept).mockReset();
  });

  it('new users must enter a name and a valid, confirmed password', async () => {
    vi.mocked(invitationApi.preview).mockResolvedValue(PREVIEW);
    renderPage();
    expect(await screen.findByText('Join Sharma Medicals')).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Choose a password'), 'short');
    await userEvent.click(screen.getByRole('button', { name: 'Accept invitation' }));
    expect(await screen.findByText('Enter your name')).toBeInTheDocument();
    expect(screen.getByText('At least 8 characters')).toBeInTheDocument();
    expect(invitationApi.accept).not.toHaveBeenCalled();
  });

  it('creates the account and signs in', async () => {
    vi.mocked(invitationApi.preview).mockResolvedValue(PREVIEW);
    vi.mocked(invitationApi.accept).mockResolvedValue({
      userId: 'u2', email: 'staff@example.com', fullName: 'Asha Patel', mobile: null, platformAdmin: false,
      organizations: [{ id: 'o1', name: 'Sharma Medicals', owner: false }],
    });
    renderPage();
    await userEvent.type(await screen.findByLabelText('Full name'), 'Asha Patel');
    await userEvent.type(screen.getByLabelText('Choose a password'), 'Secret123');
    await userEvent.type(screen.getByLabelText('Confirm password'), 'Secret123');
    await userEvent.click(screen.getByRole('button', { name: 'Accept invitation' }));
    await waitFor(() => expect(screen.getByText('Dashboard home')).toBeInTheDocument());
    expect(invitationApi.accept).toHaveBeenCalledWith({ token: 'tok123', password: 'Secret123', fullName: 'Asha Patel', mobile: undefined });
  });

  it('existing users confirm with their current password only', async () => {
    vi.mocked(invitationApi.preview).mockResolvedValue({ ...PREVIEW, existingAccount: true });
    vi.mocked(invitationApi.accept).mockRejectedValue(new ApiError(401, 'INVALID_CREDENTIALS', 'Enter its current password to accept.'));
    renderPage();
    expect(await screen.findByText(/already have a Finsure account/)).toBeInTheDocument();
    expect(screen.queryByLabelText('Full name')).not.toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Password'), 'Wrong1234');
    await userEvent.click(screen.getByRole('button', { name: 'Accept invitation' }));
    expect(await screen.findByText('Enter its current password to accept.')).toBeInTheDocument();
    expect(invitationApi.accept).toHaveBeenCalledWith({ token: 'tok123', password: 'Wrong1234', fullName: undefined, mobile: undefined });
  });

  it('explains invalid or expired links', async () => {
    vi.mocked(invitationApi.preview).mockRejectedValue(new ApiError(400, 'INVALID_INVITATION', 'This invitation link is invalid or has expired'));
    renderPage();
    expect(await screen.findByText('Invitation unavailable')).toBeInTheDocument();
    expect(screen.getByText('This invitation link is invalid or has expired')).toBeInTheDocument();
  });
});
