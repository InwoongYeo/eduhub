import { Configuration, CourseApi, DefaultApi, EnrollmentApi } from '@eduhub/api-client';
import { getToken } from '../auth/employeeSession';

// 생성된 클라이언트의 인스턴스는 여기 한 곳에서만 만든다 (Axios를 직접 생성하지 않는다)
// basePath '': 같은 출처로 호출하고 개발 서버 프록시가 백엔드(8080)로 넘긴다 (vite.config.ts, D-25)
/** 과정 조회 (공개). 토큰이 필요 없다 */
export const courseApi = new CourseApi(new Configuration({ basePath: '' }));

/** 로그인 (D-06). 토큰이 필요 없다 */
export const authApi = new DefaultApi(new Configuration({ basePath: '' }));

/** 신청·취소·내 신청 내역 (D-29: EMPLOYEE). 호출 때마다 sessionStorage의 토큰을 Bearer로 붙인다 */
export const enrollmentApi = new EnrollmentApi(
  new Configuration({ basePath: '', accessToken: () => getToken() ?? '' }),
);
