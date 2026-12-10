# frontend

- UI 컴포넌트는 MUI를 사용한다.
- API 호출은 OpenAPI 스펙에서 생성한 Axios 클라이언트를 쓴다 (NFR-04).
- 서버 데이터 조회는 커스텀 훅(`src/hooks/useXxx.ts`)으로 감싸고, 화면 컴포넌트는 API를 직접 부르지 않는다. 이 규칙(화면은 앱의 `api/` import 금지, `@eduhub/api-client`는 타입만)과 앱끼리 소스 import 금지는 ESLint(`npm run lint`, D-75)가 검사한다.
- 페이지 번호는 API와 화면 모두 0부터. 화면 표시만 +1
- Node `^20.19.0 || >=22.12.0` (`@module-federation/vite` 요구, D-50)
- 앱은 `apps/shell`(MF 호스트, 포트 3000: 로그인·메뉴·라우팅·역할 판단), `apps/course-mfe`(과정 조회·관리, 회차 명단·수료 D-48, 관리자 사용자 관리 D-69)와 `apps/enrollment-mfe`(임직원 신청, D-47). 두 원격 앱은 단독 실행도 된다. 생성 클라이언트 인스턴스는 앱마다 `src/api/` 한 파일에서만 만든다(인증 API는 `@eduhub/common`의 `session.ts`). 인스턴스에 `accessToken`·인터셉터·`withCredentials`를 넣지 않는다(쿠키와 CSRF 헤더는 axios 기본 동작)
- 인증 세션(`SessionProvider`·`useSession`)과 오류 해석(`statusOf`·`isAuthError`·`messageOf`)은 `packages/common`(`@eduhub/common`)에서만 가져온다. 확인 대화상자 같은 화면 컴포넌트는 앱별로 둔다 (D-50)
- MF 노출 모듈(`CourseCatalog`, `CourseAdmin`, `UserAdmin`, `CourseSearch`, `MyEnrollments`)은 로그인 폼을 그리지 않고 401·403에서 콜백(`onAuthError`, `CourseAdmin`·`UserAdmin`만 `onUnauthorized`)만 부른다. 노출 페이지의 props를 바꾸면 `apps/shell/src/remotes.d.ts`도 고친다
- shared singleton(react·react-dom·MUI·emotion·`@eduhub/common`)은 `strictVersion`을 끄고 각 앱 `package.json` 버전을 읽으므로, 세 앱의 이 의존성 버전을 같게 유지한다. 원격에 새 공용 의존성을 추가하면 세 `vite.config.ts`의 `shared`도 맞춘다
- 배포용 빌드는 `npm run build:web -- web-<SHA12>`(`scripts/build-web.mjs`): 세 앱을 운영 경로(`/`, `/mfe/course/`, `/mfe/enrollment/`)로 빌드해 `dist-web/`(커밋 안 함)에 묶고 `version.txt`를 쓴다. 백엔드가 이 폴더를 web-root로 서빙한다(D-56). 원격 경로·주소 변수를 손으로 넣어 빌드하지 않는다
- shell에 화면 경로를 추가할 때 경로 마지막 조각에 `.`을 넣지 않는다. 백엔드는 `.`이 없는 없는 경로만 `index.html`로 돌려준다(D-56 Q2)
- shell의 이동 규칙(`safeNext`·`homeOf`·`menuOf`)은 `apps/shell/src/domain/navigation.ts` 순수 함수에만 둔다
- enrollment-mfe의 버튼·상태 표시 규칙은 `src/domain/enrollmentView.ts` 순수 함수에만 둔다. 화면에서 규칙을 다시 만들지 않는다
