import { useCallback, useRef, useState } from 'react';
import type { AdminUserResponse, DeactivationResponse } from '@eduhub/api-client';
import { adminUserApi } from '../api/courseApi';
import { isAuthError, messageOf } from '@eduhub/common';

/** 호출 결과. 인증 오류(401·403)면 auth가 true다. */
export type ActivationResult<T> = { ok: true; data: T } | { ok: false; auth: boolean };

/** 사용자 비활성화·활성화 훅 (D-68). 진행 중이라 무시된 호출은 undefined를 돌려준다. */
export function useUserActivation() {
  const [pendingId, setPendingId] = useState<number>();
  const [error, setError] = useState<string>();
  const [unauthorized, setUnauthorized] = useState(false);
  const inFlight = useRef(false);

  const run = useCallback(async <T,>(id: number, call: () => Promise<T>): Promise<ActivationResult<T> | undefined> => {
    if (inFlight.current) return undefined;
    inFlight.current = true;
    setPendingId(id);
    setError(undefined);
    try {
      return { ok: true, data: await call() };
    } catch (e: unknown) {
      const auth = isAuthError(e);
      if (auth) {
        setUnauthorized(true);
      } else {
        setError(messageOf(e, '처리하지 못했습니다.'));
      }
      return { ok: false, auth };
    } finally {
      inFlight.current = false;
      setPendingId(undefined);
    }
  }, []);

  const deactivate = useCallback(
    (id: number): Promise<ActivationResult<DeactivationResponse> | undefined> =>
      run(id, async () => (await adminUserApi.deactivate(id)).data),
    [run],
  );

  const activate = useCallback(
    (id: number): Promise<ActivationResult<AdminUserResponse> | undefined> =>
      run(id, async () => (await adminUserApi.activate(id)).data),
    [run],
  );

  const clearError = useCallback(() => setError(undefined), []);

  return { deactivate, activate, pendingId, error, unauthorized, clearError };
}
