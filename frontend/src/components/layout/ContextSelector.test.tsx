import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { renderWithProviders } from '@/test/renderWithProviders';
import { ContextSelector } from './ContextSelector';
import { authApi, meApi } from '@/api/endpoints';
import type { OrgNode } from '@/types/api';

vi.mock('@/api/endpoints', async (orig) => {
  const actual = await orig<typeof import('@/api/endpoints')>();
  return { ...actual, authApi: { ...actual.authApi, me: vi.fn() }, meApi: { ...actual.meApi, context: vi.fn() } };
});

const tree: OrgNode[] = [{
  id: 'org1', name: 'Shree Pharma', owner: true, canViewAllStores: true,
  companies: [
    { id: 'c1', name: 'Shree Pharma Pvt Ltd', status: 'ACTIVE', fullAccess: true, stores: [
      { id: 's1', code: 'ST001', name: 'Navrangpura', city: 'Ahmedabad', stateCode: '24', warehouseEnabled: false, status: 'ACTIVE' },
      { id: 's2', code: 'ST002', name: 'Satellite', city: 'Ahmedabad', stateCode: '24', warehouseEnabled: true, status: 'ACTIVE' },
    ] },
  ],
}];

describe('ContextSelector', () => {
  it('lets an owner switch between all stores, a company and a single store', async () => {
    vi.mocked(authApi.me).mockResolvedValue({ userId: 'u1', email: 'o@x.in', fullName: 'O', mobile: null, platformAdmin: false,
      organizations: [{ id: 'org1', name: 'Shree Pharma', owner: true }] });
    vi.mocked(meApi.context).mockResolvedValue(tree);
    renderWithProviders(<ContextSelector />);

    const label = await screen.findByTestId('context-scope-label');
    expect(label).toHaveTextContent('All stores');

    await userEvent.click(screen.getByRole('button', { name: /select organization/i }));
    await userEvent.click(await screen.findByRole('menuitem', { name: /Satellite/ }));
    expect(screen.getByTestId('context-scope-label')).toHaveTextContent('Satellite');
    expect(JSON.parse(localStorage.getItem('finsure.selectedContext')!)).toMatchObject({ storeId: 's2' });

    await userEvent.click(screen.getByRole('button', { name: /select organization/i }));
    await userEvent.click(await screen.findByRole('menuitem', { name: /Shree Pharma Pvt Ltd/ }));
    expect(screen.getByTestId('context-scope-label')).toHaveTextContent('Shree Pharma Pvt Ltd');
  });
});
