import type { ReactNode } from 'react';
import { Alert, Box, CircularProgress } from '@mui/material';
import { Navigate, useLocation } from 'react-router-dom';
import { useSession } from '@eduhub/common';
import type { Role } from '../domain/navigation';

export function RequireRole({ role, children }: { role: Role; children: ReactNode }) {
  const { status, user } = useSession();
  const location = useLocation();

  if (status === 'loading') {
    return (
      <Box sx={{ p: 4, textAlign: 'center' }}>
        <CircularProgress aria-label="불러오는 중" />
      </Box>
    );
  }
  if (status === 'anonymous' || !user) {
    const next = encodeURIComponent(location.pathname + location.search);
    return <Navigate to={`/login?next=${next}`} replace />;
  }
  if (user.role !== role) return <Alert severity="warning">이 화면을 볼 권한이 없습니다.</Alert>;
  return <>{children}</>;
}
