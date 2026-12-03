// API 오류(AxiosError)에서 상태 코드와 서버 메시지(ErrorResponse.message)를 꺼낸다.
// axios를 직접 import하지 않고 모양만 확인한다.
interface ErrorLike {
  response?: { status?: number; data?: { message?: unknown } };
}

export function statusOf(e: unknown): number | undefined {
  return (e as ErrorLike | undefined)?.response?.status;
}

// D-48: 403도 401처럼 로그인 화면으로 보낸다.
// 백엔드의 403은 G003(권한 부족)·A002(CSRF 실패, D-49) 두 가지로 가정하며, 둘 다 다시 로그인으로 복구된다.
// 업무 규칙에 403을 쓰는 API가 생기면 오류 코드로 구분한다.
export function isAuthError(e: unknown): boolean {
  const status = statusOf(e);
  return status === 401 || status === 403;
}

export function messageOf(e: unknown, fallback: string): string {
  const message = (e as ErrorLike | undefined)?.response?.data?.message;
  return typeof message === 'string' && message ? message : fallback;
}
