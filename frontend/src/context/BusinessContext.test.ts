import { describe, expect, it } from 'vitest';
import { defaultSelection, validateSelection } from './BusinessContext';
import type { OrgNode } from '@/types/api';

const store = (id: string) => ({ id, code: id.toUpperCase(), name: `Store ${id}`, city: null, stateCode: '24', warehouseEnabled: false, status: 'ACTIVE' });

const ownerOrg: OrgNode = {
  id: 'org1', name: 'Owner Org', owner: true, canViewAllStores: true,
  companies: [{ id: 'c1', name: 'C1', status: 'ACTIVE', fullAccess: true, stores: [store('s1'), store('s2')] }],
};
const operatorOrg: OrgNode = {
  id: 'org2', name: 'Employer', owner: false, canViewAllStores: false,
  companies: [{ id: 'c2', name: 'C2', status: 'ACTIVE', fullAccess: false, stores: [store('s9')] }],
};

describe('context selection', () => {
  it('defaults owners to All stores and operators to their first store', () => {
    expect(defaultSelection(ownerOrg)).toEqual({ organizationId: 'org1', companyId: null, storeId: null });
    expect(defaultSelection(operatorOrg)).toEqual({ organizationId: 'org2', companyId: null, storeId: 's9' });
  });

  it('keeps a remembered selection that is still accessible', () => {
    const remembered = { organizationId: 'org1', companyId: null, storeId: 's2' };
    expect(validateSelection([ownerOrg], remembered)).toEqual(remembered);
    expect(validateSelection([ownerOrg], { organizationId: 'org1', companyId: 'c1', storeId: null }))
      .toEqual({ organizationId: 'org1', companyId: 'c1', storeId: null });
  });

  it('drops remembered selections the user can no longer access', () => {
    expect(validateSelection([ownerOrg], { organizationId: 'org1', companyId: null, storeId: 'gone' }))
      .toEqual(defaultSelection(ownerOrg));
    expect(validateSelection([operatorOrg], { organizationId: 'org2', companyId: null, storeId: null }))
      .toEqual({ organizationId: 'org2', companyId: null, storeId: 's9' });
    expect(validateSelection([operatorOrg], { organizationId: 'org2', companyId: 'c2', storeId: null }))
      .toEqual(defaultSelection(operatorOrg));
    expect(validateSelection([ownerOrg], { organizationId: 'other', companyId: null, storeId: null }))
      .toEqual(defaultSelection(ownerOrg));
    expect(validateSelection([], null)).toBeNull();
  });
});
