import { describe, expect, it } from 'vitest';
import { configLevels, defaultLevel } from './levels';
import type { OrgNode } from '@/types/api';

const store = (id: string, name: string) => ({ id, code: id.toUpperCase(), name, city: null, stateCode: null, warehouseEnabled: false, status: 'ACTIVE' });

const ORG: OrgNode = {
  id: 'o1', name: 'Sharma Medicals', owner: true, canViewAllStores: true,
  companies: [
    { id: 'c1', name: 'Sharma Pharma', status: 'ACTIVE', fullAccess: true, stores: [store('s1', 'Main'), store('s2', 'Station Road')] },
    { id: 'c2', name: 'Sharma Wellness', status: 'ACTIVE', fullAccess: false, stores: [store('s3', 'Mall')] },
  ],
};

describe('configuration levels', () => {
  it('lists the organization, fully accessible companies and every reachable store in tree order', () => {
    expect(configLevels(ORG).map((l) => `${l.scope}:${l.id}`)).toEqual([
      'ORGANIZATION:o1', 'COMPANY:c1', 'STORE:s1', 'STORE:s2', 'STORE:s3',
    ]);
  });

  it('omits the organization level for staff without organization-wide access', () => {
    const storeStaff: OrgNode = { ...ORG, canViewAllStores: false, companies: [{ ...ORG.companies[1] }] };
    expect(configLevels(storeStaff).map((l) => l.scope)).toEqual(['STORE']);
    expect(configLevels(null)).toEqual([]);
  });

  it('starts at the level selected in the top bar, else the first level', () => {
    const levels = configLevels(ORG);
    expect(defaultLevel(levels, { organizationId: 'o1', companyId: null, storeId: 's2' })?.id).toBe('s2');
    expect(defaultLevel(levels, { organizationId: 'o1', companyId: 'c1', storeId: null })?.scope).toBe('COMPANY');
    expect(defaultLevel(levels, { organizationId: 'o1', companyId: null, storeId: null })?.scope).toBe('ORGANIZATION');
    expect(defaultLevel(levels, { organizationId: 'o1', companyId: 'c2', storeId: null })?.scope).toBe('ORGANIZATION');
  });
});
