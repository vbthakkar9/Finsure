import { screen } from '@testing-library/react';
import { Route, Routes } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { ProtectedRoute } from './RouteGuards';
import { authApi } from '@/api/endpoints';
import { ApiError } from '@/api/client';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn().mockResolvedValue([]) },
  };
});

function renderGuarded() {
  return renderWithProviders(
    <Routes>
      <Route path="/login" element={<div>Login screen</div>} />
      <Route element={<ProtectedRoute />}>
        <Route path="/stores" element={<div>Secret stores</div>} />
      </Route>
    </Routes>,
    { route: '/stores' },
  );
}

describe('ProtectedRoute', () => {
  it('redirects anonymous users to login', async () => {
    vi.mocked(authApi.me).mockRejectedValue(new ApiError(401, 'UNAUTHENTICATED', 'Authentication required'));
    renderGuarded();
    expect(await screen.findByText('Login screen')).toBeInTheDocument();
    expect(screen.queryByText('Secret stores')).not.toBeInTheDocument();
  });

  it('renders protected content for an authenticated session', async () => {
    vi.mocked(authApi.me).mockResolvedValue({
      userId: 'u1', email: 'a@b.c', fullName: 'A', mobile: null, platformAdmin: false, organizations: [],
    });
    renderGuarded();
    expect(await screen.findByText('Secret stores')).toBeInTheDocument();
  });
});
