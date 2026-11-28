import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { setRequestedContext } from '@/api/client';
import { meApi } from '@/api/endpoints';
import { useAuth } from './AuthContext';
import type { CompanyNode, OrgNode, StoreNode } from '@/types/api';

/** What the user has selected in the top-bar selector. */
export interface Selection {
  organizationId: string;
  companyId: string | null; // set => company scope
  storeId: string | null; // set => store scope
}

export type ScopeLevel = 'ORGANIZATION' | 'COMPANY' | 'STORE';

interface BusinessContextValue {
  ready: boolean;
  tree: OrgNode[];
  selection: Selection | null;
  organization: OrgNode | null;
  company: CompanyNode | null;
  store: StoreNode | null;
  level: ScopeLevel;
  /** Stable key for react-query so data refetches when the context changes. */
  contextKey: string;
  selectOrganization: (orgId: string) => void;
  selectAllStores: () => void;
  selectCompany: (companyId: string) => void;
  selectStore: (storeId: string) => void;
  refresh: () => Promise<unknown>;
}

const STORAGE_KEY = 'finsure.selectedContext';
const BusinessCtx = createContext<BusinessContextValue | null>(null);

function readStored(): Selection | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    return raw ? (JSON.parse(raw) as Selection) : null;
  } catch {
    return null;
  }
}

function storeSelection(selection: Selection | null) {
  try {
    if (selection) localStorage.setItem(STORAGE_KEY, JSON.stringify(selection));
    else localStorage.removeItem(STORAGE_KEY);
  } catch {
    // storage unavailable: selection simply is not remembered
  }
}

function findStore(org: OrgNode, storeId: string): { company: CompanyNode; store: StoreNode } | null {
  for (const company of org.companies) {
    const store = company.stores.find((s) => s.id === storeId);
    if (store) return { company, store };
  }
  return null;
}

/** Default selection for an organization: "All stores" if permitted, else the first accessible store. */
export function defaultSelection(org: OrgNode): Selection {
  if (org.canViewAllStores) return { organizationId: org.id, companyId: null, storeId: null };
  const firstFullCompany = org.companies.find((c) => c.fullAccess);
  if (firstFullCompany) return { organizationId: org.id, companyId: firstFullCompany.id, storeId: null };
  const firstStore = org.companies.flatMap((c) => c.stores)[0];
  return { organizationId: org.id, companyId: null, storeId: firstStore?.id ?? null };
}

/** Keeps a remembered selection only if it is still valid for the current access tree. */
export function validateSelection(tree: OrgNode[], candidate: Selection | null): Selection | null {
  if (tree.length === 0) return null;
  const org = candidate ? tree.find((o) => o.id === candidate.organizationId) : undefined;
  if (!org || !candidate) return defaultSelection(tree[0]);
  if (candidate.storeId) return findStore(org, candidate.storeId) ? { ...candidate, companyId: null } : defaultSelection(org);
  if (candidate.companyId) {
    return org.companies.some((c) => c.id === candidate.companyId && c.fullAccess) ? candidate : defaultSelection(org);
  }
  return org.canViewAllStores ? candidate : defaultSelection(org);
}

export function BusinessContextProvider({ children }: { children: ReactNode }) {
  const { status, user } = useAuth();
  const [selection, setSelection] = useState<Selection | null>(null);

  const treeQuery = useQuery({
    queryKey: ['auth', 'context-tree', user?.userId],
    queryFn: meApi.context,
    enabled: status === 'authenticated',
  });
  const tree = useMemo(() => treeQuery.data ?? [], [treeQuery.data]);

  useEffect(() => {
    if (status !== 'authenticated') {
      setSelection(null);
      return;
    }
    if (treeQuery.data) {
      setSelection((current) => validateSelection(treeQuery.data, current ?? readStored()));
    }
  }, [status, treeQuery.data]);

  useEffect(() => {
    setRequestedContext(selection ?? {});
    if (selection) storeSelection(selection);
  }, [selection]);

  const organization = useMemo(
    () => (selection ? tree.find((o) => o.id === selection.organizationId) ?? null : null),
    [tree, selection],
  );

  const { company, store } = useMemo(() => {
    if (!organization || !selection) return { company: null, store: null };
    if (selection.storeId) {
      const found = findStore(organization, selection.storeId);
      return { company: found?.company ?? null, store: found?.store ?? null };
    }
    return { company: organization.companies.find((c) => c.id === selection.companyId) ?? null, store: null };
  }, [organization, selection]);

  const select = useCallback((next: Selection) => {
    setRequestedContext(next); // apply synchronously so the next request uses it
    setSelection(next);
  }, []);

  const value = useMemo<BusinessContextValue>(() => {
    const level: ScopeLevel = selection?.storeId ? 'STORE' : selection?.companyId ? 'COMPANY' : 'ORGANIZATION';
    return {
      ready: status === 'authenticated' && !!treeQuery.data && (tree.length === 0 || !!selection),
      tree,
      selection,
      organization,
      company,
      store,
      level,
      contextKey: selection ? `${selection.organizationId}:${selection.companyId ?? ''}:${selection.storeId ?? ''}` : 'none',
      selectOrganization: (orgId) => {
        const org = tree.find((o) => o.id === orgId);
        if (org) select(defaultSelection(org));
      },
      selectAllStores: () => organization && select({ organizationId: organization.id, companyId: null, storeId: null }),
      selectCompany: (companyId) => organization && select({ organizationId: organization.id, companyId, storeId: null }),
      selectStore: (storeId) => organization && select({ organizationId: organization.id, companyId: null, storeId }),
      refresh: treeQuery.refetch,
    };
  }, [status, treeQuery.data, treeQuery.refetch, tree, selection, organization, company, store, select]);

  return <BusinessCtx.Provider value={value}>{children}</BusinessCtx.Provider>;
}

export function useBusinessContext(): BusinessContextValue {
  const ctx = useContext(BusinessCtx);
  if (!ctx) throw new Error('useBusinessContext must be used within BusinessContextProvider');
  return ctx;
}
