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
