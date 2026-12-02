import { useCallback, useRef, useState } from 'react';
import type { CompletionResponse } from '@eduhub/api-client';
import { adminEnrollmentApi } from '../api/courseApi';
import { isAuthError, messageOf } from '../api/apiError';
import { clearToken } from '../auth/adminSession';

/** 수료 처리 훅 (D-44). 인증 오류(401·403)면 토큰을 지우고 onAuthError()를 부른다. */
export function useCompletion(onAuthError: () => void) {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string>();
  const inFlight = useRef(false);
  const onAuthErrorRef = useRef(onAuthError);
  onAuthErrorRef.current = onAuthError;

  /**
   * 반환값:
   * - 성공: CompletionResponse
   * - 실패: null (error 설정)
   * - 진행 중이라 무시된 호출: undefined (API 호출 안 함, 상태 변경 없음)
   */
  const complete = useCallback(
    async (sessionId: number, employeeIds: number[]): Promise<CompletionResponse | null | undefined> => {
      if (inFlight.current) return undefined;
      inFlight.current = true;
      setPending(true);
      setError(undefined);
      try {
        const response = await adminEnrollmentApi.complete(sessionId, { employeeIds });
        return response.data;
      } catch (e: unknown) {
        // 콜백이 던져도 상태가 남도록 setError를 먼저 한다
        setError(messageOf(e, '수료 처리하지 못했습니다.'));
        if (isAuthError(e)) {
          clearToken();
          onAuthErrorRef.current();
        }
        return null;
      } finally {
        inFlight.current = false;
        setPending(false);
      }
    },
    [],
  );

  const clearError = useCallback(() => setError(undefined), []);

  return { complete, pending, error, clearError };
}
