import { useCallback, useEffect, useRef, useState } from 'react';
import type { MyEnrollmentResponse, MyEnrollmentsStatusEnum } from '@eduhub/api-client';
import { enrollmentApi } from '../api/enrollmentApi';
import { isAuthError, messageOf } from '../api/apiError';

/** 내 신청 내역 훅 (FR-07). status가 없으면 전체. */
export function useMyEnrollments(status: MyEnrollmentsStatusEnum | undefined, onAuthError: () => void) {
  // 응답이 어느 status의 것인지 함께 보관한다. 필터가 바뀌면 이전 필터의 데이터는 보이지 않게 한다
  const [entry, setEntry] = useState<{ status: MyEnrollmentsStatusEnum | undefined; data: MyEnrollmentResponse[] }>();
  const [loadedStatus, setLoadedStatus] = useState(status); // 마지막으로 조회가 끝난 status (성공·실패 모두)
  const [loadingState, setLoading] = useState(true);
  const [errorState, setError] = useState<string>();
  const [reloadKey, setReloadKey] = useState(0);

  const onAuthErrorRef = useRef(onAuthError);
  onAuthErrorRef.current = onAuthError;

  useEffect(() => {
    let ignore = false;
    setLoading(true);
    setError(undefined);

    enrollmentApi
      .myEnrollments(status)
      .then((response) => {
        if (!ignore) setEntry({ status, data: response.data });
      })
      .catch((e: unknown) => {
        if (ignore) return;
        setEntry((prev) => (prev?.status === status ? prev : undefined)); // 이전 필터 데이터를 남기지 않는다
        if (isAuthError(e)) onAuthErrorRef.current();
        setError(messageOf(e, '신청 내역을 불러오지 못했습니다.'));
      })
      .finally(() => {
        if (ignore) return;
        setLoadedStatus(status);
        setLoading(false);
      });

    return () => {
      ignore = true;
    };
  }, [status, reloadKey]);

  const reload = useCallback(() => setReloadKey((k) => k + 1), []);

  // 렌더 중 파생: status가 바뀐 첫 렌더에도 이전 필터의 데이터·오류가 노출되지 않는다
  const changed = loadedStatus !== status;
  const data = entry && entry.status === status ? entry.data : undefined;
  return { data, loading: loadingState || changed, error: changed ? undefined : errorState, reload };
}
