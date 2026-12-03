import { Configuration, CourseApi, EnrollmentApi } from '@eduhub/api-client';

// 생성된 클라이언트의 인스턴스는 여기 한 곳에서만 만든다 (Axios를 직접 생성하지 않는다)
// basePath '': 같은 출처로 호출하고 개발 서버 프록시가 백엔드(8080)로 넘긴다 (vite.config.ts, D-25)
// 인증은 HttpOnly 쿠키(EDUHUB_AT)를 브라우저가 보내고, axios 기본 XSRF 동작을 쓴다 (D-49).
// 로그인·로그아웃·내 정보는 @eduhub/common의 authApi가 맡는다.
/** 과정 조회 (공개) */
export const courseApi = new CourseApi(new Configuration({ basePath: '' }));

/** 신청·취소·내 신청 내역 (D-29: EMPLOYEE) */
export const enrollmentApi = new EnrollmentApi(new Configuration({ basePath: '' }));
