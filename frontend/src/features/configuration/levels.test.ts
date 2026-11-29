import { describe, expect, it } from 'vitest';
import { configLevels, defaultLevel } from './levels';
import type { OrgNode } from '@/types/api';

const store = (id: string, name: string) => ({ id, code: id.toUpperCase(), name, city: null, stateCode: null, status: 'ACTIVE' });

const ORG: OrgNode = {
  id: 'o1', name: 'Sharma Medicals', owner: true, canViewAllStores: true,
  stores: [store('s1', 'Main'), store('s2', 'Station Road')],
};

describe('configuration levels', () => {
  it('lists the organization and every reachable store', () => {
    expect(configLevels(ORG).map((l) => `${l.scope}:${l.id}`)).toEqual(['ORGANIZATION:o1', 'STORE:s1', 'STORE:s2']);
  });

  it('omits the organization level for store staff', () => {
    const storeStaff: OrgNode = { ...ORG, canViewAllStores: false, stores: [store('s2', 'Station Road')] };
    expect(configLevels(storeStaff).map((l) => l.scope)).toEqual(['STORE']);
    expect(configLevels(null)).toEqual([]);
  });

  it('starts at the level selected in the top bar, else the first level', () => {
    const levels = configLevels(ORG);
    expect(defaultLevel(levels, { organizationId: 'o1', storeId: 's2' })?.id).toBe('s2');
    expect(defaultLevel(levels, { organizationId: 'o1', storeId: null })?.scope).toBe('ORGANIZATION');
    expect(defaultLevel(levels, { organizationId: 'o1', storeId: 'gone' })?.scope).toBe('ORGANIZATION');
  });
});
