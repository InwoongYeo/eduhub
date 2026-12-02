import { useCallback, useState } from 'react';
import { Box, Button, Container, Stack, Tab, Tabs } from '@mui/material';
import { clearToken, getToken } from './auth/employeeSession';
import { CourseSearchPage } from './pages/CourseSearchPage';
import { EmployeeLoginForm } from './pages/EmployeeLoginForm';
import { MyEnrollmentsPage } from './pages/MyEnrollmentsPage';

/** 로그인 전에는 로그인 폼, 로그인 후에는 과정 찾기 / 내 신청 내역 탭 (D-47, 라우터 없이 상태로 전환). */
export function App() {
  const [tab, setTab] = useState<'search' | 'mine'>('search');
  const [loggedIn, setLoggedIn] = useState(() => getToken() !== null);

  // 로그아웃과 401·403 모두: 토큰을 지우고 로그인 화면으로
  const handleAuthError = useCallback(() => {
    clearToken();
    setTab('search'); // 다시 로그인하면 첫 탭부터
    setLoggedIn(false);
  }, []);

  if (!loggedIn) {
    return (
      <Container sx={{ py: 4 }}>
        <EmployeeLoginForm onLoggedIn={() => setLoggedIn(true)} />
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
        <Button onClick={handleAuthError}>로그아웃</Button>
      </Stack>
      <Box>
        {tab === 'search' && <CourseSearchPage onAuthError={handleAuthError} />}
        {tab === 'mine' && <MyEnrollmentsPage onAuthError={handleAuthError} />}
      </Box>
    </Container>
  );
}
