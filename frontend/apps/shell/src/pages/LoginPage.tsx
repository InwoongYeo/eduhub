import { useState } from 'react';
import type { FormEvent } from 'react';
import { Alert, Box, Button, CircularProgress, Stack, TextField, Typography } from '@mui/material';
import { Navigate, useSearchParams } from 'react-router-dom';
import { messageOf, useSession } from '@eduhub/common';
import { homeOf, safeNext } from '../domain/navigation';

export function LoginPage() {
  const { status, user, login, error: sessionError } = useSession();
  const [params] = useSearchParams();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (status === 'loading') {
    return (
      <Box sx={{ p: 4, textAlign: 'center' }}>
        <CircularProgress aria-label="불러오는 중" />
      </Box>
    );
  }
  // 로그인 성공(login이 세션을 바꿈)과 이미 로그인한 경우 모두 여기서 이동한다
  if (status === 'authenticated' && user) {
    return <Navigate to={safeNext(params.get('next')) ?? homeOf(user.role)} replace />;
  }

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    try {
      await login(email, password);
    } catch (err) {
      setError(messageOf(err, '로그인에 실패했습니다.'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Box component="form" onSubmit={submit} sx={{ maxWidth: 360, mx: 'auto', mt: 6 }}>
      <Stack spacing={2}>
        <Typography variant="h5" component="h1">
          로그인
        </Typography>
        {sessionError && !error && <Alert severity="warning">{sessionError}</Alert>}
        {error && <Alert severity="error">{error}</Alert>}
        <TextField label="이메일" type="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
        <TextField
          label="비밀번호"
          type="password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          required
        />
        <Button type="submit" variant="contained" disabled={submitting}>
          로그인
        </Button>
      </Stack>
    </Box>
  );
}
