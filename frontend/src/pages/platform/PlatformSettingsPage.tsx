import { Navigate } from 'react-router-dom';
import { useAuth } from '@/context/AuthContext';
import { PageHeader } from '@/components/common/PageHeader';
import { ConfigAdmin } from '@/features/configuration/ConfigAdmin';

/** Platform defaults (platform administrators only; the backend enforces this). */
export function PlatformSettingsPage() {
  const { user } = useAuth();
  if (!user?.platformAdmin) return <Navigate to="/404" replace />;
  return (
    <>
      <PageHeader title="Platform settings"
        subtitle="Defaults for every tenant. Organizations, companies and stores can override settings where allowed." />
      <ConfigAdmin scope="PLATFORM" scopeId={null} />
    </>
  );
}
