import { Button } from '@mui/material';
import { useNavigate } from 'react-router-dom';
import { EmptyState } from '@/components/common/States';

export function NotFoundPage() {
  const navigate = useNavigate();
  return (
    <EmptyState title="Page not found" description="The page you are looking for does not exist or has moved."
      action={<Button variant="contained" onClick={() => navigate('/')}>Go to dashboard</Button>} />
  );
}
