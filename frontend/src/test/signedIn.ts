import { vi } from 'vitest';
import { authApi, meApi } from '@/api/endpoints';
import type { OrgNode } from '@/types/api';

/**
 * Signs a test user into one organization with two stores, holding the given permissions.
 * The test file must mock '@/api/endpoints' with vi.fn() for authApi.me, meApi.context and
 * meApi.permissions.
 */
export function signedIn(permissions: string[]) {
  const tree: OrgNode[] = [{
    id: 'org1', name: 'Shree Pharma', owner: true, canViewAllStores: true,
    stores: [
      { id: 's1', code: 'ST001', name: 'Navrangpura', city: 'Ahmedabad', stateCode: '24', status: 'ACTIVE' },
      { id: 's2', code: 'ST002', name: 'Satellite', city: 'Ahmedabad', stateCode: '24', status: 'ACTIVE' },
    ],
  }];
  localStorage.removeItem('finsure.selectedContext');
  vi.mocked(authApi.me).mockResolvedValue({
    userId: 'u1', email: 'o@x.in', fullName: 'Owner', mobile: null, platformAdmin: false,
    organizations: [{ id: 'org1', name: 'Shree Pharma', owner: true }],
  });
  vi.mocked(meApi.context).mockResolvedValue(tree);
  vi.mocked(meApi.permissions).mockResolvedValue({ organizationId: 'org1', storeId: null, level: 'ORGANIZATION', permissions });
}
