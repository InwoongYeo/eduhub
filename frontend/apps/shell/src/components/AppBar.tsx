import { AppBar as MuiAppBar, Button, Stack, Toolbar, Typography } from '@mui/material';
import { Link as RouterLink, useLocation, useNavigate } from 'react-router-dom';
import { useSession } from '@eduhub/common';
import { menuOf } from '../domain/navigation';

export function AppBar() {
  const { status, user, logout } = useSession();
  const { pathname } = useLocation();
  const navigate = useNavigate();

  const onLogout = async () => {
    // 먼저 이동한다: 세션이 비워진 뒤에 보호 경로가 /login?next=로 가로채지 않게 한다
    navigate('/courses');
    try {
      await logout();
    } catch {
      // 세션은 logout의 finally에서 이미 anonymous가 된다
    }
  };

  return (
    <MuiAppBar position="static" color="default" elevation={1}>
      <Toolbar>
        <Typography variant="h6" component="span" sx={{ mr: 3 }}>
          EduHub
        </Typography>
        <Stack direction="row" spacing={1} component="nav" aria-label="주 메뉴" sx={{ flexGrow: 1 }}>
          {menuOf(user?.role).map((item) => (
            <Button
              key={item.path}
              component={RouterLink}
              to={item.path}
              color={pathname === item.path ? 'primary' : 'inherit'}
              variant={pathname === item.path ? 'outlined' : 'text'}
              aria-current={pathname === item.path ? 'page' : undefined}
            >
              {item.label}
            </Button>
          ))}
        </Stack>
        {status === 'authenticated' && user ? (
          <Stack direction="row" spacing={2} sx={{ alignItems: 'center' }}>
            <Typography>{user.name}</Typography>
            <Button onClick={onLogout}>로그아웃</Button>
          </Stack>
        ) : (
          status === 'anonymous' && (
            <Button component={RouterLink} to="/login">
              로그인
            </Button>
          )
        )}
      </Toolbar>
    </MuiAppBar>
  );
}
