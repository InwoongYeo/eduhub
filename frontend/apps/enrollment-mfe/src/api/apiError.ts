// API 오류(AxiosError)에서 상태 코드와 서버 메시지(ErrorResponse.message)를 꺼낸다.
// axios를 직접 import하지 않고 모양만 확인한다.
interface ErrorLike {
  response?: { status?: number; data?: { message?: unknown } };
}

export function statusOf(e: unknown): number | undefined {
  return (e as ErrorLike | undefined)?.response?.status;
}

/** 인증·권한 오류(401 토큰 없음·만료, 403 임직원 아님). 화면은 토큰을 지우고 로그인으로 보낸다 */
export function isAuthError(e: unknown): boolean {
  const status = statusOf(e);
  return status === 401 || status === 403;
}

export function messageOf(e: unknown, fallback: string): string {
  const message = (e as ErrorLike | undefined)?.response?.data?.message;
  return typeof message === 'string' && message ? message : fallback;
}
