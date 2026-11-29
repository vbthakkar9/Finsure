import { useQuery } from '@tanstack/react-query';
import { meApi } from '@/api/endpoints';
import { useBusinessContext } from '@/context/BusinessContext';

/**
 * Effective permissions in the selected context. Used only to hide or disable UI elements.
 * The backend authorizes every request independently against the database.
 */
export function usePermissions() {
  const { ready, contextKey, selection } = useBusinessContext();
  const query = useQuery({
    queryKey: ['permissions', contextKey],
    queryFn: meApi.permissions,
    enabled: ready && !!selection,
    staleTime: 15_000,
  });
  const set = new Set(query.data?.permissions ?? []);
  return {
    loading: query.isPending,
    can: (permission: string) => set.has(permission),
    canAny: (...permissions: string[]) => permissions.some((p) => set.has(p)),
  };
}

/**
 * Organization-level permissions (ignores the selected company/store). Role administration is
 * checked at organization level by the backend, so the escalation hints use this set.
 */
export function useOrganizationPermissions() {
  const { ready, selection } = useBusinessContext();
  const query = useQuery({
    queryKey: ['org-permissions', selection?.organizationId],
    queryFn: meApi.organizationPermissions,
    enabled: ready && !!selection,
    staleTime: 15_000,
  });
  return { loading: query.isPending, held: new Set(query.data?.permissions ?? []) };
}

/** Permissions in one store's context (e.g. the store detail page opened from "All stores"). */
export function useStorePermissions(storeId: string) {
  const { ready, selection } = useBusinessContext();
  const query = useQuery({
    queryKey: ['store-permissions', selection?.organizationId, storeId],
    queryFn: () => meApi.storePermissions(storeId),
    enabled: ready && !!selection && !!storeId,
    staleTime: 15_000,
  });
  const set = new Set(query.data?.permissions ?? []);
  return { loading: query.isPending, can: (permission: string) => set.has(permission) };
}
