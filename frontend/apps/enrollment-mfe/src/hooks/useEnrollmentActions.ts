import { useCallback, useRef, useState } from 'react';
import type { EnrollmentResponse } from '@eduhub/api-client';
import { enrollmentApi } from '../api/enrollmentApi';
import { isAuthError, messageOf } from '../api/apiError';

export type ActionResult =
  | { kind: 'CONFIRMED' }
  | { kind: 'WAITING'; waitingNo: number | null | undefined }
  | { kind: 'CANCELLED' };

/** 신청·취소 훅. 재조회는 화면이 성공 뒤 reload()로 한다. */
export function useEnrollmentActions(onAuthError: () => void) {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string>();
  const [result, setResult] = useState<ActionResult>();

  // state는 같은 렌더 안의 연속 호출을 막지 못하므로 ref로 요청 중 여부를 본다
  const inFlight = useRef(false);
  const onAuthErrorRef = useRef(onAuthError);
  onAuthErrorRef.current = onAuthError;

  const run = useCallback(
    async (
      call: () => Promise<{ data: EnrollmentResponse }>,
      toResult: (data: EnrollmentResponse) => ActionResult | undefined,
      fallback: string,
    ): Promise<boolean> => {
      if (inFlight.current) return false;
      inFlight.current = true;
      setPending(true);
      setError(undefined);
      setResult(undefined);
      try {
        const response = await call();
        const next = toResult(response.data);
        if (next) {
          setResult(next);
        } else {
          // 요청은 성공했으나 결과를 알 수 없다. 화면이 재조회하도록 true를 돌려준다
          setError('신청 결과를 확인하지 못했습니다. 내 신청 내역을 확인해 주세요.');
        }
        return true;
      } catch (e) {
        if (isAuthError(e)) onAuthErrorRef.current();
        setError(messageOf(e, fallback));
        return false;
      } finally {
        inFlight.current = false;
        setPending(false);
      }
    },
    [],
  );

  const enroll = useCallback(
    (sessionId: number) =>
      run(
        () => enrollmentApi.enroll(sessionId),
        (data) =>
          data.status === 'CONFIRMED'
            ? { kind: 'CONFIRMED' }
            : data.status === 'WAITING'
              ? { kind: 'WAITING', waitingNo: data.waitingNo }
              : undefined,
        '신청하지 못했습니다.',
      ),
    [run],
  );

  const cancel = useCallback(
    (sessionId: number) =>
      run(
        () => enrollmentApi.cancel(sessionId),
        () => ({ kind: 'CANCELLED' }),
        '취소하지 못했습니다.',
      ),
    [run],
  );

  const clear = useCallback(() => {
    setError(undefined);
    setResult(undefined);
  }, []);

  return { enroll, cancel, pending, error, result, clear };
}
