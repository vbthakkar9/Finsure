import { screen } from '@testing-library/react';
import { Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { bannerMessage } from '@/components/layout/SubscriptionBanner';
import { PlatformLayout } from '@/layouts/PlatformLayout';
import { ProtectedRoute } from '@/routes/RouteGuards';
import { selectableModules } from '@/pages/platform/PlansPage';
import { createTenantSchema } from '@/validations/schemas';
import { authApi } from '@/api/endpoints';
import { toPayment } from './shared';
import type { Me } from '@/types/api';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn().mockResolvedValue([]) },
  };
});

const base = { state: 'ACTIVE' as const, planName: 'Standard', endsAt: '2027-01-01T18:30:00Z', daysLeft: 20, readOnly: false, endingSoon: false };

describe('subscription banner', () => {
  it('says nothing while the subscription runs normally', () => {
    expect(bannerMessage(base)).toBeNull();
  });
  it('warns when the end is within the reminder window', () => {
    const m = bannerMessage({ ...base, daysLeft: 5, endingSoon: true });
    expect(m?.severity).toBe('warning');
    expect(m?.text).toContain('in 5 days');
  });
  it('explains read-only mode after the end and before any subscription', () => {
    expect(bannerMessage({ ...base, state: 'ENDED', readOnly: true, daysLeft: null })?.text).toMatch(/ended on .*read-only/);
    expect(bannerMessage({ ...base, state: 'NONE', readOnly: true, endsAt: null, daysLeft: null })?.text).toMatch(/No subscription/);
  });
});

describe('create tenant form', () => {
  const valid = {
    businessName: 'Gupta Medicos', ownerFullName: 'R Gupta', ownerEmail: 'owner@gupta.in', ownerMobile: '', gstin: '',
    storeName: '', storeCity: '', storeStateCode: '', storePincode: '', drugLicenseNumber: '', planId: 'p1',
    startDate: '2026-12-01', endDate: '2027-11-30', notes: '', recordPayment: false, amount: '', paidOn: '', method: '', reference: '',
  };
  it('accepts a minimal tenant', () => {
    expect(createTenantSchema.safeParse(valid).success).toBe(true);
  });
  it('rejects a last day before the first day and an incomplete payment', () => {
    const r = createTenantSchema.safeParse({ ...valid, endDate: '2026-11-01', recordPayment: true, amount: 'abc' });
    expect(r.success).toBe(false);
    const paths = r.success ? [] : r.error.issues.map((i) => i.path.join('.'));
    expect(paths).toEqual(expect.arrayContaining(['endDate', 'amount', 'paidOn', 'method']));
  });
  it('sends a payment only when it is recorded', () => {
    expect(toPayment({ recordPayment: false, amount: '10' })).toBeUndefined();
    expect(toPayment({ recordPayment: true, amount: '4999.50', paidOn: '2026-12-01', method: 'UPI', reference: ' UTR1 ' }))
      .toEqual({ amount: 4999.5, paidOn: '2026-12-01', method: 'UPI', reference: 'UTR1' });
  });
});

describe('plan modules', () => {
  it('keeps core modules included and planned modules unavailable', () => {
    const m = selectableModules([
      { code: 'PLATFORM', name: 'Platform', core: true, available: true },
      { code: 'PHARMACY', name: 'Pharmacy', core: false, available: true },
      { code: 'HOSPITAL', name: 'Hospital', core: false, available: false },
    ]);
    expect(m.map((x) => x.locked)).toEqual([true, false, true]);
  });
});

describe('platform console guard', () => {
  const me = (platformAdmin: boolean): Me => ({ userId: 'u1', email: 'a@b.c', fullName: 'A', mobile: null, platformAdmin, organizations: [] });
  beforeEach(() => vi.mocked(authApi.me).mockReset());

  function renderConsole() {
    return renderWithProviders(
      <Routes>
        <Route element={<ProtectedRoute />}>
          <Route path="/platform" element={<PlatformLayout />}><Route index element={<div>Console home</div>} /></Route>
        </Route>
        <Route path="/" element={<div>Organization home</div>} />
      </Routes>,
      { route: '/platform' },
    );
  }

  it('sends people who are not platform administrators away', async () => {
    vi.mocked(authApi.me).mockResolvedValue(me(false));
    renderConsole();
    expect(await screen.findByText('Organization home')).toBeInTheDocument();
  });
  it('shows the console to platform administrators', async () => {
    vi.mocked(authApi.me).mockResolvedValue(me(true));
    renderConsole();
    expect(await screen.findByText('Console home')).toBeInTheDocument();
    expect(screen.getByText('Platform administrator')).toBeInTheDocument();
  });
});
