import { useEffect, useState } from 'react';
import type { PageResponseAdminUserResponse } from '@eduhub/api-client';
import { adminUserApi } from '../api/courseApi';
import { isAuthError, messageOf } from '@eduhub/common';

export interface UseAdminUsersParams {
  keyword?: string;
  active?: boolean; // 생략하면 전체
  page: number; // 0부터 시작
  size: number;
  reloadKey?: number; // 바꾸면 같은 조건으로 다시 불러온다
}

/** 사용자 관리 목록 훅. 늦게 도착한 이전 응답은 버린다. 401·403이면 unauthorized를 켠다. */
export function useAdminUsers({ keyword, active, page, size, reloadKey = 0 }: UseAdminUsersParams) {
  const [data, setData] = useState<PageResponseAdminUserResponse>();
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [unauthorized, setUnauthorized] = useState(false);

  useEffect(() => {
    let ignore = false;
    setLoading(true);
    setError(undefined);

    // 생성된 인자 순서: (keyword, active, page, size, sort)
    adminUserApi
      .getUsers(keyword || undefined, active, page, size)
      .then((response) => {
        if (!ignore) setData(response.data);
      })
      .catch((e: unknown) => {
        if (ignore) return;
        if (isAuthError(e)) setUnauthorized(true);
        setError(messageOf(e, '사용자 목록을 불러오지 못했습니다.'));
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });

    return () => {
      ignore = true;
    };
  }, [keyword, active, page, size, reloadKey]);

  return { data, loading, error, unauthorized };
}
