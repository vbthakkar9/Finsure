import { describe, expect, it } from 'vitest';
import { defaultSelection, validateSelection, type Selection } from './BusinessContext';
import type { OrgNode } from '@/types/api';

const store = (id: string) => ({ id, code: id.toUpperCase(), name: `Store ${id}`, city: null, stateCode: '24', status: 'ACTIVE' });

const ownerOrg: OrgNode = { id: 'org1', name: 'Owner Org', owner: true, canViewAllStores: true, stores: [store('s1'), store('s2')] };
const operatorOrg: OrgNode = { id: 'org2', name: 'Employer', owner: false, canViewAllStores: false, stores: [store('s9')] };

describe('context selection', () => {
  it('defaults organization-level users to All stores and store staff to their first store', () => {
    expect(defaultSelection(ownerOrg)).toEqual({ organizationId: 'org1', storeId: null });
    expect(defaultSelection(operatorOrg)).toEqual({ organizationId: 'org2', storeId: 's9' });
  });

  it('keeps a remembered selection that is still accessible', () => {
    const remembered = { organizationId: 'org1', storeId: 's2' };
    expect(validateSelection([ownerOrg], remembered)).toEqual(remembered);
    expect(validateSelection([ownerOrg], { organizationId: 'org1', storeId: null })).toEqual({ organizationId: 'org1', storeId: null });
  });

  it('drops remembered selections the user can no longer access', () => {
    expect(validateSelection([ownerOrg], { organizationId: 'org1', storeId: 'gone' })).toEqual(defaultSelection(ownerOrg));
    expect(validateSelection([operatorOrg], { organizationId: 'org2', storeId: null })).toEqual({ organizationId: 'org2', storeId: 's9' });
    expect(validateSelection([ownerOrg], { organizationId: 'other', storeId: null })).toEqual(defaultSelection(ownerOrg));
    expect(validateSelection([], null)).toBeNull();
  });

  it('ignores fields of selections remembered by older versions', () => {
    const old = { organizationId: 'org1', companyId: 'c1', storeId: null } as unknown as Selection;
    expect(validateSelection([ownerOrg], old)).toEqual({ organizationId: 'org1', storeId: null });
  });
});
