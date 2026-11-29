import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { ConfigAdmin } from './ConfigAdmin';
import { authApi, configApi } from '@/api/endpoints';
import { ApiError } from '@/api/client';
import type { ConfigAdminItem, ConfigChain, ConfigScopeView } from '@/types/api';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return {
    ...actual,
    authApi: { ...actual.authApi, me: vi.fn() },
    meApi: { ...actual.meApi, context: vi.fn().mockResolvedValue([]) },
    configApi: { ...actual.configApi, view: vi.fn(), chain: vi.fn(), history: vi.fn(), set: vi.fn(), remove: vi.fn() },
  };
});

const PREFIX: ConfigAdminItem = {
  key: 'billing.invoice_prefix', moduleCode: 'PHARMACY', category: 'BILLING', name: 'Invoice prefix', description: null,
  dataType: 'STRING', allowedValues: null, minValue: null, maxValue: null,
  allowedScopes: ['COMPANY', 'ORGANIZATION', 'PLATFORM', 'STORE'], userOverridable: false, sensitive: false,
  defaultValue: 'INV', value: 'SB', source: 'STORE', sourceId: 's2',
  settableHere: true, overriddenHere: true, version: 3, canEdit: true,
};

const VIEW: ConfigScopeView = { scope: 'STORE', scopeId: 's2', scopeName: 'Station Road', items: [PREFIX] };

const CHAIN: ConfigChain = {
  key: PREFIX.key, name: PREFIX.name, defaultValue: 'INV', effectiveValue: 'SB', winner: 'STORE',
  levels: [
    { scope: 'PLATFORM', scopeId: null, scopeName: null, allowed: true, value: null, updatedAt: null, updatedBy: null, winner: false },
    { scope: 'ORGANIZATION', scopeId: 'o1', scopeName: 'Sharma Medicals', allowed: true, value: 'ORG', updatedAt: '2026-11-01T10:00:00Z', updatedBy: 'Ravi Sharma', winner: false },
    { scope: 'COMPANY', scopeId: 'c1', scopeName: 'Sharma Pharma', allowed: true, value: null, updatedAt: null, updatedBy: null, winner: false },
    { scope: 'STORE', scopeId: 's2', scopeName: 'Station Road', allowed: true, value: 'SB', updatedAt: '2026-11-02T10:00:00Z', updatedBy: 'Ravi Sharma', winner: true },
  ],
};

describe('ConfigAdmin', () => {
  beforeEach(() => {
    vi.mocked(authApi.me).mockRejectedValue(new ApiError(401, 'UNAUTHENTICATED', 'Authentication required'));
    vi.mocked(configApi.view).mockResolvedValue(VIEW);
    vi.mocked(configApi.chain).mockResolvedValue(CHAIN);
    vi.mocked(configApi.history).mockResolvedValue([
      { id: 'h1', at: '2026-11-02T10:00:00Z', action: 'CONFIG_SET', key: PREFIX.key, settingName: 'Invoice prefix', scope: 'STORE',
        scopeId: 's2', scopeName: 'Station Road', before: null, after: 'SB', actorName: 'Ravi Sharma' },
    ]);
    vi.mocked(configApi.set).mockReset();
  });

  it('shows where each value comes from and which level is in effect', async () => {
    renderWithProviders(<ConfigAdmin scope="STORE" scopeId="s2" />);
    expect(await screen.findByText('Invoice prefix')).toBeInTheDocument();
    expect(screen.getByText('Set here')).toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: 'Change' }));
    const chain = await screen.findByRole('list', { name: 'Inheritance chain' });
    const items = within(chain).getAllByRole('listitem');
    expect(items).toHaveLength(5); // four levels plus the default
    expect(within(items[3]).getByText('Store: Station Road')).toBeInTheDocument();
    expect(within(items[3]).getByText('In effect')).toBeInTheDocument();
    expect(within(items[1]).getByText(/ORG · Ravi Sharma/)).toBeInTheDocument();
    expect(within(items[2]).getByText('Not set')).toBeInTheDocument();
    expect(await screen.findByText('Set to SB at store Station Road')).toBeInTheDocument();
  });

  it('sends the version it read and explains a conflicting change', async () => {
    vi.mocked(configApi.set).mockRejectedValue(new ApiError(409, 'CONFIG_CONFLICT', 'This setting was changed by someone else.'));
    renderWithProviders(<ConfigAdmin scope="STORE" scopeId="s2" />);
    await userEvent.click(await screen.findByRole('button', { name: 'Change' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Change' }));
    const dialog = await screen.findByRole('dialog', { name: 'Invoice prefix' });
    const input = within(dialog).getByLabelText('Value');
    await userEvent.clear(input);
    await userEvent.type(input, 'NEW');
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(configApi.set).toHaveBeenCalledWith('STORE', 's2', 'billing.invoice_prefix', 'NEW', 3);
    expect(await within(dialog).findByText(/changed by someone else while you were editing/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Save' })).toBeDisabled();
  });

  it('explains missing permission instead of failing', async () => {
    vi.mocked(configApi.view).mockRejectedValue(new ApiError(403, 'FORBIDDEN', 'Access denied'));
    renderWithProviders(<ConfigAdmin scope="ORGANIZATION" scopeId="o1" />);
    expect(await screen.findByText('You do not have permission to view configuration at this level.')).toBeInTheDocument();
  });
});
