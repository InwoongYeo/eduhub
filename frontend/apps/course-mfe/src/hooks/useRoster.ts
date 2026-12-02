import { useCallback, useEffect, useRef, useState } from 'react';
import type { RosterResponse } from '@eduhub/api-client';
import { adminEnrollmentApi } from '../api/courseApi';
import { isAuthError, messageOf } from '../api/apiError';
import { clearToken } from '../auth/adminSession';

/**
 * 회차 명단 훅. sessionId가 없으면 조회하지 않는다.
 * - sessionId가 바뀌면 이전 회차의 data는 즉시 숨긴다.
 * - reload() 중에는 같은 회차의 기존 data를 유지한다.
 * - 인증 오류(401·403)면 토큰을 지우고 onAuthError()를 부른다. onAuthError는 effect 의존성이 아니다.
 */
export function useRoster(sessionId: number | undefined, onAuthError: () => void) {
  const [loaded, setLoaded] = useState<{ sessionId: number; data: RosterResponse }>();
  const [failed, setFailed] = useState<{ sessionId: number; message: string }>();
  const [requesting, setRequesting] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);
  const onAuthErrorRef = useRef(onAuthError);
  onAuthErrorRef.current = onAuthError;

  useEffect(() => {
    if (sessionId === undefined) {
      setRequesting(false);
      setFailed(undefined);
      return;
    }
    let ignore = false;
    setRequesting(true);
    setFailed(undefined);

    adminEnrollmentApi
      .roster(sessionId)
      .then((response) => {
        if (!ignore) setLoaded({ sessionId, data: response.data });
      })
      .catch((e: unknown) => {
        if (ignore) return;
        // 콜백이 던져도 상태가 남도록 setFailed를 먼저 한다
        setFailed({ sessionId, message: messageOf(e, '명단을 불러오지 못했습니다.') });
        if (isAuthError(e)) {
          clearToken();
          onAuthErrorRef.current();
        }
      })
      .finally(() => {
        if (!ignore) setRequesting(false);
      });

    return () => {
      ignore = true;
    };
  }, [sessionId, reloadKey]);

  const reload = useCallback(() => setReloadKey((k) => k + 1), []);
  const data = loaded !== undefined && loaded.sessionId === sessionId ? loaded.data : undefined;

  const error = failed !== undefined && failed.sessionId === sessionId ? failed.message : undefined;
  // 전환 직후 첫 렌더에도 true가 되도록, 현재 sessionId의 data·error가 아직 없으면 로딩으로 본다
  const loading = sessionId !== undefined && (requesting || (data === undefined && error === undefined));

  return { data, loading, error, reload };
}
