import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { SetPasswordPage } from './SetPasswordPage';
import { authApi } from '@/api/endpoints';
import { ApiError } from '@/api/client';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn(), accountSetupPreview: vi.fn(), completeAccountSetup: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn().mockResolvedValue([]) },
  };
});

function renderPage(token = 'tok123') {
  return renderWithProviders(
    <Routes>
      <Route path="/set-password" element={<SetPasswordPage />} />
      <Route path="/" element={<div>Dashboard home</div>} />
    </Routes>,
    { route: `/set-password?token=${token}` },
  );
}

describe('SetPasswordPage', () => {
  beforeEach(() => {
    vi.mocked(authApi.me).mockRejectedValue(new ApiError(401, 'UNAUTHENTICATED', 'Authentication required'));
    vi.mocked(authApi.completeAccountSetup).mockReset();
  });

  it('requires a valid, confirmed password and then signs the owner in', async () => {
    vi.mocked(authApi.accountSetupPreview).mockResolvedValue({ email: 'owner@gupta.in', fullName: 'R. Gupta', tenantName: 'Gupta Medicos' });
    vi.mocked(authApi.completeAccountSetup).mockResolvedValue({
      userId: 'u1', email: 'owner@gupta.in', fullName: 'R. Gupta', mobile: null, platformAdmin: false,
      organizations: [{ id: 'o1', name: 'Gupta Medicos', owner: true }],
    });
    renderPage();
    expect(await screen.findByText('Gupta Medicos')).toBeInTheDocument();
    await userEvent.type(screen.getByLabelText('Choose a password'), 'short');
    await userEvent.click(screen.getByRole('button', { name: 'Save password and sign in' }));
    expect(await screen.findByText('At least 8 characters')).toBeInTheDocument();
    expect(authApi.completeAccountSetup).not.toHaveBeenCalled();

    await userEvent.clear(screen.getByLabelText('Choose a password'));
    await userEvent.type(screen.getByLabelText('Choose a password'), 'Secret123');
    await userEvent.type(screen.getByLabelText('Confirm password'), 'Secret123');
    await userEvent.click(screen.getByRole('button', { name: 'Save password and sign in' }));
    await waitFor(() => expect(authApi.completeAccountSetup).toHaveBeenCalledWith({ token: 'tok123', password: 'Secret123', fullName: undefined }));
    expect(await screen.findByText('Dashboard home')).toBeInTheDocument();
  });

  it('explains an invalid or used link', async () => {
    vi.mocked(authApi.accountSetupPreview).mockRejectedValue(new ApiError(400, 'INVALID_SETUP_LINK', 'This link is invalid or has expired.'));
    renderPage('used');
    expect(await screen.findByText('Link unavailable')).toBeInTheDocument();
    expect(screen.getByText('This link is invalid or has expired.')).toBeInTheDocument();
  });
});
