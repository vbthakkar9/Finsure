import type { ConfigScope, OrgNode } from '@/types/api';
import type { Selection } from '@/context/BusinessContext';

export interface ConfigLevel {
  scope: ConfigScope;
  id: string | null;
  label: string;
  /** 0 = organization, 1 = store (indentation in the picker) */
  depth: number;
}

export const levelKey = (l: Pick<ConfigLevel, 'scope' | 'id'>) => `${l.scope}:${l.id ?? ''}`;

/**
 * Levels the user can open from their access tree: the organization when they have an
 * organization-level role, and every store they can reach. The backend still checks CONFIG_VIEW
 * at the chosen level and answers 403 when it is missing.
 */
export function configLevels(org: OrgNode | null): ConfigLevel[] {
  if (!org) return [];
  const levels: ConfigLevel[] = [];
  if (org.canViewAllStores) levels.push({ scope: 'ORGANIZATION', id: org.id, label: org.name, depth: 0 });
  for (const store of org.stores) {
    levels.push({ scope: 'STORE', id: store.id, label: `${store.name} (${store.code})`, depth: org.canViewAllStores ? 1 : 0 });
  }
  return levels;
}

/** The level matching the top-bar selection, else the first available level. */
export function defaultLevel(levels: ConfigLevel[], selection: Selection | null): ConfigLevel | null {
  if (selection) {
    const wanted = selection.storeId ? { scope: 'STORE', id: selection.storeId } : { scope: 'ORGANIZATION', id: selection.organizationId };
    const match = levels.find((l) => l.scope === wanted.scope && l.id === wanted.id);
    if (match) return match;
  }
  return levels[0] ?? null;
}
