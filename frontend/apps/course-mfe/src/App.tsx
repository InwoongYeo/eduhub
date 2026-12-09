import { useCallback, useState } from 'react';
import { Alert, Box, Button, CircularProgress, Container, Stack, Tab, Tabs } from '@mui/material';
import { useSession } from '@eduhub/common';
import { AdminCoursePage } from './pages/AdminCoursePage';
import { AdminUserPage } from './pages/AdminUserPage';
import { AdminLoginForm } from './pages/AdminLoginForm';
import { CourseListPage } from './pages/CourseListPage';

/** 상단 탭으로 과정 조회 / 과정 관리 / 사용자 관리를 전환한다 (D-38, 라우터 없이 상태로 전환). 로그인 상태는 쿠키 세션(D-49)에서 온다. */
export function App() {
  const [tab, setTab] = useState<'list' | 'admin' | 'users'>('list');
  const { status, user, error, logout, markExpired } = useSession();
  const loggedIn = status === 'authenticated' && user?.role === 'ADMIN';

  const handleUnauthorized = useCallback(() => markExpired(), [markExpired]);

  return (
    <Container sx={{ py: 4 }}>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ borderBottom: 1, borderColor: 'divider', mb: 3 }}>
        <Tabs value={tab} onChange={(_, value) => setTab(value)}>
          <Tab label="과정 조회" value="list" />
          <Tab label="과정 관리" value="admin" />
          <Tab label="사용자 관리" value="users" />
        </Tabs>
        {tab !== 'list' && loggedIn && <Button onClick={() => void logout()}>로그아웃</Button>}
      </Stack>
      <Box>
        {tab === 'list' && <CourseListPage />}
        {tab !== 'list' && (status === 'loading'
          ? <CircularProgress aria-label="세션 확인 중" />
          : loggedIn
            ? (tab === 'admin'
              ? <AdminCoursePage onUnauthorized={handleUnauthorized} />
              : <AdminUserPage onUnauthorized={handleUnauthorized} />)
            : (
              <>
                {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
                <AdminLoginForm onLoggedIn={() => {}} />
              </>
            ))}
      </Box>
    </Container>
  );
}
