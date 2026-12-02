import { useEffect, useState } from 'react';
import type { PageResponseCourseSummaryResponse } from '@eduhub/api-client';
import { courseApi } from '../api/enrollmentApi';
import { messageOf } from '../api/apiError';

export interface UseOpenCoursesParams {
  keyword?: string;
  page: number; // 0부터 시작
  size: number;
}

/** 신청 가능한(OPEN) 과정 목록 훅 (FR-01). */
export function useOpenCourses({ keyword, page, size }: UseOpenCoursesParams) {
  const [data, setData] = useState<PageResponseCourseSummaryResponse>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();

  useEffect(() => {
    let ignore = false; // 늦게 도착한 이전 요청의 응답은 버린다
    setLoading(true);
    setError(undefined);

    courseApi
      .getCourses(keyword || undefined, undefined, 'OPEN', page, size)
      .then((response) => {
        if (!ignore) setData(response.data);
      })
      .catch((e: unknown) => {
        if (!ignore) setError(messageOf(e, '과정 목록을 불러오지 못했습니다.'));
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });

    return () => {
      ignore = true;
    };
  }, [keyword, page, size]);

  return { data, loading, error };
}
