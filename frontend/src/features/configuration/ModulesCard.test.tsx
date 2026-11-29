import { screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { ModulesCard, featureLockReason, moduleLockReason } from './ModulesCard';
import { authApi, moduleApi } from '@/api/endpoints';
import { ApiError } from '@/api/client';
import type { FeatureInfo, ModuleInfo } from '@/types/api';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn().mockResolvedValue([]) },
    moduleApi: { ...actual.moduleApi, list: vi.fn(), features: vi.fn(), set: vi.fn(), setFeature: vi.fn() },
  };
});

const mod = (code: string, extra: Partial<ModuleInfo>): ModuleInfo => ({
  code, name: code.charAt(0) + code.slice(1).toLowerCase(), description: null, enabled: true, available: true, core: false, inPlan: true, ...extra,
});

const MODULES: ModuleInfo[] = [
  mod('PLATFORM', { core: true }),
  mod('PHARMACY', {}),
  mod('ACCOUNTING', { enabled: false, inPlan: false }),
  mod('HOSPITAL', { enabled: false, available: false, inPlan: false }),
];

const FEATURES: FeatureInfo[] = [
  { code: 'WAREHOUSES', moduleCode: 'PLATFORM', name: 'Warehouses', description: null, enabled: true, defaultEnabled: true, overridden: false, moduleEnabled: true },
];

describe('module switches', () => {
  it('explains why a switch is locked', () => {
    expect(moduleLockReason(MODULES[0], true)).toMatch(/always on/);
    expect(moduleLockReason(MODULES[1], true)).toBeNull();
    expect(moduleLockReason(MODULES[1], false)).toMatch(/permission/);
    expect(moduleLockReason(MODULES[2], true)).toMatch(/subscription plan/);
    expect(moduleLockReason(MODULES[3], true)).toMatch(/not available/);
    // A module outside the plan that is still on can be turned off.
    expect(moduleLockReason(mod('ACCOUNTING', { inPlan: false, enabled: true }), true)).toBeNull();
    expect(featureLockReason({ ...FEATURES[0], moduleEnabled: false }, true)).toMatch(/module first/);
  });

  beforeEach(() => {
    vi.mocked(authApi.me).mockRejectedValue(new ApiError(401, 'UNAUTHENTICATED', 'Authentication required'));
    vi.mocked(moduleApi.list).mockResolvedValue(MODULES);
    vi.mocked(moduleApi.features).mockResolvedValue(FEATURES);
  });

  it('only enables switches the user may use', async () => {
    renderWithProviders(<ModulesCard orgId="o1" canManage />);
    expect(await screen.findByRole('switch', { name: 'Pharmacy module' })).toBeEnabled();
    expect(screen.getByRole('switch', { name: 'Platform module' })).toBeDisabled();
    expect(screen.getByRole('switch', { name: 'Accounting module' })).toBeDisabled();
    expect(screen.getByRole('switch', { name: 'Hospital module' })).toBeDisabled();
    expect(screen.getByRole('switch', { name: 'Warehouses feature' })).toBeEnabled();
    expect(screen.getByText('Not in plan')).toBeInTheDocument();
  });

  it('is read-only without MODULE_MANAGE', async () => {
    renderWithProviders(<ModulesCard orgId="o1" canManage={false} />);
    expect(await screen.findByRole('switch', { name: 'Pharmacy module' })).toBeDisabled();
    expect(screen.getByRole('switch', { name: 'Warehouses feature' })).toBeDisabled();
    expect(screen.getByText(/Only the owner or an administrator/)).toBeInTheDocument();
  });
});
