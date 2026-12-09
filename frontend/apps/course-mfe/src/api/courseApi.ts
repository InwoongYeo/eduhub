import { AdminEnrollmentApi, AdminUserApi, Configuration, CourseApi } from '@eduhub/api-client';

// 생성된 클라이언트의 인스턴스는 여기 한 곳에서만 만든다 (Axios를 직접 생성하지 않는다)
// basePath '': 같은 출처로 호출하고 개발 서버 프록시가 백엔드(8080)로 넘긴다 (vite.config.ts)
// 인증은 HttpOnly 쿠키(EDUHUB_AT)를 브라우저가 보내고, axios 기본 XSRF 동작(XSRF-TOKEN 쿠키 -> X-XSRF-TOKEN 헤더)을 쓴다 (D-49).
// 로그인·로그아웃·내 정보는 @eduhub/common의 authApi가 맡는다.
export const courseApi = new CourseApi(new Configuration({ basePath: '' }));

/** 관리 API (D-22: ADMIN) */
export const adminCourseApi = new CourseApi(new Configuration({ basePath: '' }));

/** 명단·수료 (D-44, `/api/v1/admin/**`) */
export const adminEnrollmentApi = new AdminEnrollmentApi(new Configuration({ basePath: '' }));

/** 사용자 관리 (D-68, `/api/v1/admin/users`) */
export const adminUserApi = new AdminUserApi(new Configuration({ basePath: '' }));
