import { Component, lazy, Suspense, useMemo, useState } from 'react';
import type { ComponentType, ReactNode } from 'react';
import { Alert, Box, Button, CircularProgress } from '@mui/material';

class ErrorBoundary extends Component<{ children: ReactNode; onRetry: () => void }, { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  render() {
    if (!this.state.failed) return this.props.children;
    return (
      <Alert
        severity="error"
        action={
          <Button color="inherit" size="small" onClick={this.props.onRetry}>
            다시 시도
          </Button>
        }
      >
        화면을 불러오지 못했습니다.
      </Alert>
    );
  }
}

interface Props<P extends object> {
  load: () => Promise<{ default: ComponentType<P> }>;
  componentProps: P;
}

/**
 * 원격 화면용 오류 경계 + Suspense. React.lazy는 실패 결과를 캐시하므로
 * [다시 시도]를 누르면 리셋 키를 올려 새 lazy 컴포넌트와 새 경계를 만든다.
 */
export function RemoteBoundary<P extends object>({ load, componentProps }: Props<P>) {
  const [attempt, setAttempt] = useState(0);
  // load가 바뀌면(다른 원격 경로) 새 lazy를 만들고, 다시 시도하면 attempt로 새로 만든다
  // eslint-disable-next-line react-hooks/exhaustive-deps -- attempt는 본문에서 쓰지 않지만 바뀔 때 lazy를 새로 만드는 리셋 키다
  const Remote = useMemo(() => lazy(load) as unknown as ComponentType<P>, [load, attempt]);
  return (
    <ErrorBoundary key={attempt} onRetry={() => setAttempt((n) => n + 1)}>
      <Suspense
        fallback={
          <Box sx={{ p: 4, textAlign: 'center' }}>
            <CircularProgress aria-label="불러오는 중" />
          </Box>
        }
      >
        <Remote {...(componentProps as P & JSX.IntrinsicAttributes)} />
      </Suspense>
    </ErrorBoundary>
  );
}
