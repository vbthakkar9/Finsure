import type { ConfigScope, OrgNode } from '@/types/api';
import type { Selection } from '@/context/BusinessContext';

export interface ConfigLevel {
  scope: ConfigScope;
  id: string | null;
  label: string;
  /** 0 = organization, 1 = company, 2 = store (indentation in the picker) */
  depth: number;
}

export const levelKey = (l: Pick<ConfigLevel, 'scope' | 'id'>) => `${l.scope}:${l.id ?? ''}`;

/**
 * Levels the user can open from their access tree: the organization when they have organization-wide
 * access, companies they fully access, and every store they can reach. The backend still checks
 * CONFIG_VIEW at the chosen level and answers 403 when it is missing.
 */
export function configLevels(org: OrgNode | null): ConfigLevel[] {
  if (!org) return [];
  const levels: ConfigLevel[] = [];
  if (org.canViewAllStores) levels.push({ scope: 'ORGANIZATION', id: org.id, label: org.name, depth: 0 });
  for (const company of org.companies) {
    if (company.fullAccess) levels.push({ scope: 'COMPANY', id: company.id, label: company.name, depth: 1 });
    for (const store of company.stores) {
      levels.push({ scope: 'STORE', id: store.id, label: `${store.name} (${store.code})`, depth: 2 });
    }
  }
  return levels;
}

/** The level matching the top-bar selection, else the first available level. */
export function defaultLevel(levels: ConfigLevel[], selection: Selection | null): ConfigLevel | null {
  if (selection) {
    const wanted = selection.storeId ? { scope: 'STORE', id: selection.storeId }
      : selection.companyId ? { scope: 'COMPANY', id: selection.companyId }
        : { scope: 'ORGANIZATION', id: selection.organizationId };
    const match = levels.find((l) => l.scope === wanted.scope && l.id === wanted.id);
    if (match) return match;
  }
  return levels[0] ?? null;
}
