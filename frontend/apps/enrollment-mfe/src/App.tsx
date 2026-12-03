import { useCallback, useState } from 'react';
import { Alert, Box, Button, CircularProgress, Container, Stack, Tab, Tabs } from '@mui/material';
import { useSession } from '@eduhub/common';
import { CourseSearchPage } from './pages/CourseSearchPage';
import { EmployeeLoginForm } from './pages/EmployeeLoginForm';
import { MyEnrollmentsPage } from './pages/MyEnrollmentsPage';

/** 로그인 전에는 로그인 폼, 로그인 후에는 과정 찾기 / 내 신청 내역 탭 (D-47, 라우터 없이 상태로 전환). 로그인 상태는 쿠키 세션(D-49)에서 온다. */
export function App() {
  const [tab, setTab] = useState<'search' | 'mine'>('search');
  const { status, user, error, logout, markExpired } = useSession();

  // 401·403: 세션을 만료 처리하고 로그인 화면으로
  const handleAuthError = useCallback(() => {
    setTab('search'); // 다시 로그인하면 첫 탭부터
    markExpired();
  }, [markExpired]);

  const handleLogout = () => {
    setTab('search');
    void logout();
  };

  if (status === 'loading') {
    return (
      <Container sx={{ py: 4 }}>
        <CircularProgress aria-label="세션 확인 중" />
      </Container>
    );
  }

  if (status !== 'authenticated' || user?.role !== 'EMPLOYEE') {
    return (
      <Container sx={{ py: 4 }}>
        {error && <Alert severity="error" sx={{ mb: 2 }}>{error}</Alert>}
        <EmployeeLoginForm onLoggedIn={() => setTab('search')} />
      </Container>
    );
  }

  return (
    <Container sx={{ py: 4 }}>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ borderBottom: 1, borderColor: 'divider', mb: 3 }}>
        <Tabs value={tab} onChange={(_, value) => setTab(value)}>
          <Tab label="과정 찾기" value="search" />
          <Tab label="내 신청 내역" value="mine" />
        </Tabs>
        <Button onClick={handleLogout}>로그아웃</Button>
      </Stack>
      <Box>
        {tab === 'search' && <CourseSearchPage onAuthError={handleAuthError} />}
        {tab === 'mine' && <MyEnrollmentsPage onAuthError={handleAuthError} />}
      </Box>
    </Container>
  );
}
