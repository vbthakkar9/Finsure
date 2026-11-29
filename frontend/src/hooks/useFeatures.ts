import { useQuery } from '@tanstack/react-query';
import { moduleApi } from '@/api/endpoints';
import { useBusinessContext } from '@/context/BusinessContext';

/**
 * Optional features of the selected organization (multiple companies, branches, warehouses).
 * Used to hide actions that the backend would reject. The backend enforces every feature itself.
 * While loading, features count as on so that nothing flickers away for the common case.
 */
export function useFeatures() {
  const { ready, selection } = useBusinessContext();
  const orgId = selection?.organizationId ?? '';
  const query = useQuery({
    queryKey: ['features', orgId],
    queryFn: () => moduleApi.features(orgId),
    enabled: ready && !!orgId,
    staleTime: 15_000,
  });
  const byCode = new Map((query.data ?? []).map((f) => [f.code, f.enabled]));
  return {
    loading: query.isPending,
    isOn: (code: string) => byCode.get(code) ?? true,
  };
}
