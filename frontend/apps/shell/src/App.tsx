import { useCallback } from 'react';
import { Alert, Box, CircularProgress, Container } from '@mui/material';
import { Navigate, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { useSession } from '@eduhub/common';
import { AppBar } from './components/AppBar';
import { RemoteBoundary } from './components/RemoteBoundary';
import { LoginPage } from './pages/LoginPage';
import { RequireRole } from './routes/RequireRole';

// 원격 로더는 모듈 최상위에 둔다. 실제 import는 해당 경로를 열 때 일어난다 (원격 장애 격리)
const loadCatalog = () => import('courseMfe/CourseCatalog');
const loadAdmin = () => import('courseMfe/CourseAdmin');
const loadUsers = () => import('courseMfe/UserAdmin');
const loadSearch = () => import('enrollmentMfe/CourseSearch');
const loadMine = () => import('enrollmentMfe/MyEnrollments');
const NO_PROPS = {};

// 라우트만 가진다. Router는 main.tsx(운영)나 테스트(MemoryRouter)가 감싼다
export function App() {
  const { status, markExpired } = useSession();
  const navigate = useNavigate();
  const location = useLocation();
  const current = location.pathname + location.search;

  // 현재 경로에 hash는 넣지 않는다: 서버로 가지 않는 값이고, next 검사 대상(safeNext)도 경로+쿼리만 다룬다
  // 원격이 401·403을 받으면 세션을 비로그인으로 바꾸고 로그인 화면으로 보낸다
  const onAuthError = useCallback(() => {
    markExpired();
    navigate('/login?next=' + encodeURIComponent(current), { replace: true });
  }, [markExpired, navigate, current]);

  return (
    <>
      <AppBar />
      <Container sx={{ py: 3 }}>
        {status === 'loading' ? (
          <Box sx={{ p: 4, textAlign: 'center' }}>
            <CircularProgress aria-label="불러오는 중" />
          </Box>
        ) : (
          <Routes>
            <Route path="/" element={<Navigate to="/courses" replace />} />
            <Route path="/courses" element={<RemoteBoundary key="loadCatalog" load={loadCatalog} componentProps={NO_PROPS} />} />
            <Route path="/login" element={<LoginPage />} />
            <Route
              path="/enroll"
              element={
                <RequireRole role="EMPLOYEE">
                  <RemoteBoundary key="loadSearch" load={loadSearch} componentProps={{ onAuthError }} />
                </RequireRole>
              }
            />
            <Route
              path="/my/enrollments"
              element={
                <RequireRole role="EMPLOYEE">
                  <RemoteBoundary key="loadMine" load={loadMine} componentProps={{ onAuthError }} />
                </RequireRole>
              }
            />
            <Route
              path="/admin/courses"
              element={
                <RequireRole role="ADMIN">
                  <RemoteBoundary key="loadAdmin" load={loadAdmin} componentProps={{ onUnauthorized: onAuthError }} />
                </RequireRole>
              }
            />
            <Route
              path="/admin/users"
              element={
                <RequireRole role="ADMIN">
                  <RemoteBoundary key="loadUsers" load={loadUsers} componentProps={{ onUnauthorized: onAuthError }} />
                </RequireRole>
              }
            />
            <Route path="*" element={<Alert severity="info">페이지를 찾을 수 없습니다.</Alert>} />
          </Routes>
        )}
      </Container>
    </>
  );
}
