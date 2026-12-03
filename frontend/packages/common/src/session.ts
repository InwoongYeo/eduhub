import { Configuration, DefaultApi } from '@eduhub/api-client';
import type { SessionUserResponse } from '@eduhub/api-client';
import { statusOf } from './apiError';

export type SessionUser = SessionUserResponse;

// 이 패키지의 유일한 생성 클라이언트 인스턴스.
// basePath '': 같은 출처로 호출하고 개발 서버 프록시가 백엔드로 넘긴다.
// 같은 출처(개발 프록시·운영 한 출처) 전제다. 교차 출처가 되면 withCredentials·withXSRFToken 설정이 필요하다.
// 쿠키(EDUHUB_AT)는 같은 출처라 브라우저가 자동으로 보내고, axios 기본 XSRF 동작(XSRF-TOKEN 쿠키 -> X-XSRF-TOKEN 헤더)을 쓴다.
export const authApi = new DefaultApi(new Configuration({ basePath: '' }));

/** 현재 세션 사용자. 401이면 null, 그 밖의 오류는 던진다. 호출하면 XSRF-TOKEN 쿠키도 새로 받는다 */
export async function fetchMe(): Promise<SessionUser | null> {
  try {
    return (await authApi.me()).data;
  } catch (e) {
    if (statusOf(e) === 401) return null;
    throw e;
  }
}

export async function loginSession(email: string, password: string): Promise<SessionUser> {
  return (await authApi.loginSession({ email, password })).data;
}

/** 서버 호출이 실패해도 무시한다 (화면은 어차피 로그아웃 상태가 된다) */
export async function logoutSession(): Promise<void> {
  try {
    await authApi.logout();
  } catch {
    // 무시
  }
}
