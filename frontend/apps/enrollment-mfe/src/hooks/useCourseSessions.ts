import { useCallback, useEffect, useRef, useState } from 'react';
import type { CourseDetailResponse, MyEnrollmentResponse } from '@eduhub/api-client';
import { courseApi, enrollmentApi } from '../api/enrollmentApi';
import { isAuthError, messageOf } from '../api/apiError';

/** 과정 상세(회차 포함)와 내 신청 내역을 함께 불러온다. 회차별 내 신청은 sessionId로 찾는다. */
export function useCourseSessions(courseId: number | undefined, onAuthError: () => void) {
  const [course, setCourse] = useState<CourseDetailResponse>();
  const [mineBySession, setMineBySession] = useState<Map<number, MyEnrollmentResponse>>(new Map());
  const [loading, setLoading] = useState(courseId !== undefined); // 첫 렌더에서 빈 화면이 깜빡이지 않게
  const [error, setError] = useState<string>();
  const [reloadKey, setReloadKey] = useState(0);

  // 콜백이 렌더마다 바뀌어도 effect가 다시 요청하지 않게 ref로 보관한다
  const onAuthErrorRef = useRef(onAuthError);
  onAuthErrorRef.current = onAuthError;

  // courseId가 바뀔 때만 이전 과정의 데이터를 비운다 (같은 과정 reload는 기존 데이터 유지)
  const loadedCourseId = useRef<number | undefined>(courseId);

  useEffect(() => {
    if (loadedCourseId.current !== courseId) {
      loadedCourseId.current = courseId;
      setCourse(undefined);
      setMineBySession(new Map());
    }
    if (courseId === undefined) {
      setError(undefined);
      setLoading(false);
      return;
    }
    let ignore = false;
    setLoading(true);
    setError(undefined);

    Promise.all([courseApi.getCourse(courseId), enrollmentApi.myEnrollments()])
      .then(([courseResponse, mineResponse]) => {
        if (ignore) return;
        setCourse(courseResponse.data);
        setMineBySession(new Map(mineResponse.data.map((m) => [m.sessionId, m])));
      })
      .catch((e: unknown) => {
        if (ignore) return;
        if (isAuthError(e)) onAuthErrorRef.current();
        setError(messageOf(e, '과정 정보를 불러오지 못했습니다.'));
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });

    return () => {
      ignore = true;
    };
  }, [courseId, reloadKey]);

  const reload = useCallback(() => setReloadKey((k) => k + 1), []);

  return { course, mineBySession, loading, error, reload };
}
