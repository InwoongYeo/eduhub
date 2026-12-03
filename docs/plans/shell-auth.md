# 구현계획: shell·Module Federation 연결과 운영 인증 방식 (D-38 후속)

- 설계: `docs/design/shell-auth.md` (2026-12-03 승인, Q1~Q10 모두 제안대로)
- 브랜치: ① `feature/shell-mf`에서 백엔드 PR, 병합 뒤 ② `main`에서 새 브랜치 `feature/shell-mf-frontend`로 프론트 PR (Q2)
- 상태: 승인 (2026-12-03). T1~T10과 critical-reviewer 최종 검토 완료(PR ① #26, CSRF 핫픽스 #27). PR ② 남음

| PR | 작업 | 담당 | 완료 명령 |
|---|---|---|---|
| ① | T1 쿠키에서 토큰 읽기·쿠키 설정 | implementer → reviewer | `.\gradlew.bat test`, `.\gradlew.bat spotlessCheck` (`backend/`에서) |
| ① | T2 세션 로그인·내 정보·로그아웃 API | implementer → reviewer | 같음 |
| ① | T3 쿠키 인증 쓰기 요청의 CSRF, `A002` | implementer → reviewer | 같음 |
| ① | T4 OpenAPI 스펙 갱신, 문서(D-49) | 메인 | `npm run refresh:spec -w packages/api-client`(백엔드 실행 중), `npm run generate:api` |
| ① | — critical-reviewer 최종 검토 → PR ① | 메인 | |
| ② | T5 `packages/common` (오류 해석, 세션 클라이언트, `SessionProvider`) | implementer → reviewer | `npm test -w packages/common`, `npm run typecheck -w packages/common` (`frontend/`에서) |
| ② | T6 MF 뼈대: 원격 노출 + 최소 shell이 원격 하나 표시 | implementer → reviewer, **메인 브라우저 확인** | `npm run build -w apps/course-mfe` 등 + 브라우저 |
| ② | T7 두 앱을 쿠키 세션으로 전환 | implementer → reviewer | `npm test`(전체), 두 앱 `typecheck`·`build` |
| ② | T8 shell 완성: 라우팅·로그인·권한·오류 경계 | implementer → reviewer | `npm test -w apps/shell`, `typecheck`, `build` |
| ② | T9 문서(D-50, CLAUDE.md들, `.env.example`) | 메인 | — |
| ② | T10 브라우저 확인 | 메인 + **개발자** | 백엔드 9080, course 3001, enrollment 3002, shell 3000 |
| ② | — critical-reviewer 최종 검토 → PR ② | 메인 | |

순서: T1 → T2 → T3 → T4 → (PR ①) → T5 → T6 → T7 → T8 → T9 → T10 → (PR ②).
T6을 T7·T8보다 먼저 하는 이유: MF 플러그인 동작이 가장 큰 위험이라 실제 브라우저에서 먼저 확인한다(설계 11장). T6에서 막히면 **멈추고 개발자에게 보고**한다.

---

## PR ①: 백엔드 쿠키 인증

공통: 기존 `POST /api/v1/auth/login`과 Bearer 헤더 경로는 바꾸지 않는다. **기존 테스트는 고치지 않는다** — 깨지면 구현을 고친다.

### T1. 쿠키에서 토큰 읽기·쿠키 설정

| 파일 | 변경 |
|---|---|
| `global/security/AuthCookieProperties.java` (새) | `@ConfigurationProperties("eduhub.auth")` record: `boolean cookieSecure`(기본 `true`). 기존 `JwtProperties` 등록 방식과 같게 등록 |
| `global/security/AuthCookies.java` (새, `@Component`) | 상수 `ACCESS_TOKEN = "EDUHUB_AT"`. `ResponseCookie accessToken(String jwt, Duration maxAge)`(`HttpOnly`, `SameSite=Strict`, `Path=/api`, `Secure`=설정), `ResponseCookie clearAccessToken()`(같은 속성, `Max-Age=0`, 값 빈 문자열) |
| `global/security/HeaderOrCookieBearerTokenResolver.java` (새) | `BearerTokenResolver` 구현. 기본 `DefaultBearerTokenResolver`로 헤더를 먼저 읽고, 없으면 `EDUHUB_AT` 쿠키 값(빈 값이면 null). 헤더가 형식 오류면 기본 동작(예외) 그대로 |
| `global/config/SecurityConfig.java` | `oauth2ResourceServer`에 `.bearerTokenResolver(...)` 지정 |
| `application.yml` | `eduhub.auth.cookie-secure: true` |
| `application-local.yml`, `application-dev.yml` | `eduhub.auth.cookie-secure: false` (http 개발 서버) |

테스트:
- `global/security/HeaderOrCookieBearerTokenResolverTest`(단위, `MockHttpServletRequest`): 헤더만 → 헤더 값, 쿠키만 → 쿠키 값, 둘 다 → 헤더, 둘 다 없음 → null, 빈 쿠키 → null
- `global/security/AuthCookiesTest`(단위): 속성(`HttpOnly`, `SameSite=Strict`, `Path=/api`, `Max-Age`, `Secure` true/false)과 삭제 쿠키 `Max-Age=0`
- MockMvc 1건(기존 컨트롤러 테스트 파일이 아닌 새 `global/security/CookieAuthenticationTest`): 로그인 API로 받은 토큰을 **쿠키로** 넣어 `GET /api/v1/me/enrollments` 200, 위조 값 쿠키 401 G002

### T2. 세션 로그인·내 정보·로그아웃 API

| 파일 | 변경 |
|---|---|
| `user/dto/SessionUserResponse.java` (새) | record `(Long employeeId, String name, String role)`, `static from(User)` |
| `user/service/AuthService.java` | 로그인 검증을 private `authenticate(LoginRequest)`로 빼고 기존 `login`이 사용. 새 `SessionLogin loginSession(LoginRequest)` → 사용자와 토큰(`issue`), 만료(`properties.expiration()`)를 담은 내부 record. 새 `SessionUserResponse me(Long userId)`: 없거나 비활성이면 `BusinessException(UNAUTHORIZED)` |
| `user/controller/AuthController.java` | `POST /session`: `loginSession` → `ResponseEntity.ok().header(SET_COOKIE, accessToken)` + 본문 `SessionUserResponse`. `GET /me`: `CurrentUser.from(jwt).employeeId()`로 `me`. `POST /logout`: 204 + `clearAccessToken()`. 모두 `@Operation(summary=…)`. `me`에 `@SecurityRequirement`(기존 관리 API 방식과 같게) |
| `SecurityConfig` | `permitAll`: `POST /api/v1/auth/session`, `POST /api/v1/auth/logout`. `/auth/me`는 `anyRequest().authenticated()`가 맡는다 |

- `UNAUTHORIZED`(401 G002) 예외가 `GlobalExceptionHandler`에서 401로 나가는지 확인(이미 `ErrorCode` 상태를 쓰면 됨)
- 로그인 실패 규칙은 `authenticate` 하나로 공유하므로 기존과 같다

테스트:
- `AuthServiceTest`(새, Mockito): `loginSession` 성공 반환값, 세 가지 실패 A001, `me` 정상·없음·비활성 → G002
- `user/controller/AuthControllerTest`(새, MockMvc, local 초기 데이터): 설계 10장의 `/session`·`/me`·`/logout` 시나리오. `Set-Cookie` 헤더 문자열에서 속성을 확인(`HttpOnly`, `SameSite=Strict`, `Path=/api`, `Max-Age=3600`). 본문에 `accessToken` 필드가 없음을 `jsonPath(...).doesNotExist()`로 확인. 비활성 사용자는 테스트 안에서 비활성화(D-46 테스트들이 쓰는 방식을 따름) 후 그 사용자의 토큰으로 `/me` → 401
- `XSRF-TOKEN` 쿠키 단언은 T3에서 추가한다

### T3. 쿠키 인증 쓰기 요청의 CSRF, `A002`

| 파일 | 변경 |
|---|---|
| `global/error/ErrorCode.java` | `CSRF_INVALID(HttpStatus.FORBIDDEN, "A002", "보안 토큰이 올바르지 않습니다. 다시 로그인해 주세요.")` |
| `global/security/CookieAuthCsrfMatcher.java` (새) | `RequestMatcher`: 안전 메서드(GET·HEAD·OPTIONS·TRACE)가 아니고, `Authorization` 헤더가 없고, `EDUHUB_AT` 쿠키가 있으면 true |
| `SecurityConfig` | `csrf.disable()` 대신 `csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())`(쿠키 경로 `/`, `SameSite=Strict`, `Secure`=설정 — `setCookieCustomizer`), `.csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())`, `.requireCsrfProtectionMatcher(new CookieAuthCsrfMatcher())`. `/auth/session`·`/auth/logout`은 쿠키가 있어도 CSRF 제외(`ignoringRequestMatchers`). **구현 결과**: 리소스 서버가 쿠키 요청까지 CSRF에서 자동 제외하므로 `CsrfFilter` 매처를 `ObjectPostProcessor`로 덮어썼고, `/auth/login`도 제외(설계 3-4) |
| `SecurityConfig` accessDeniedHandler | 예외가 `CsrfException`(또는 그 하위)이면 `CSRF_INVALID`, 아니면 기존 `FORBIDDEN` |
| `AuthController` | `/session`·`/me`에서 `CsrfToken`(요청 속성)을 받아 `getToken()`을 한 번 읽어 저장소가 `XSRF-TOKEN` 쿠키를 내려보내게 한다. 방식은 구현 때 Spring Security 7의 실제 API로 확인(지연 토큰 로딩) |

- Boot 4.1.2의 Spring Security API 이름이 위와 다르면 같은 동작의 API로 바꾸고 리뷰 요청에 적는다. **동작은 아래 테스트로 고정한다**

테스트(`global/security/CsrfProtectionTest`, MockMvc, local 초기 데이터 임직원 계정과 신청 가능한 회차):
1. `/auth/session`으로 쿠키 두 개를 받는다(`EDUHUB_AT`, `XSRF-TOKEN`)
2. 쿠키 + `X-XSRF-TOKEN` 헤더(같은 값)로 `POST /api/v1/sessions/{id}/enrollments` → 성공(201 또는 기존 상태 코드)
3. 쿠키만, 헤더 없음 → 403, 본문 `code` A002
4. 헤더 값이 쿠키와 다름 → 403 A002
5. Bearer 헤더만(CSRF 없음) → 성공 (기존 경로 불변)
6. 쿠키만으로 `GET /api/v1/me/enrollments` → 200
7. `EDUHUB_AT` 쿠키와 Bearer 헤더를 함께, CSRF 없이 POST → 성공(헤더 우선, CSRF 대상 아님)
8. 쿠키 없이 `/auth/logout` POST → 204, `XSRF-TOKEN` 없이 쿠키 있는 `/auth/logout` → 204
- T2 `AuthControllerTest`에 `/session`·`/me` 응답의 `XSRF-TOKEN` 쿠키 존재 단언 추가
- 전체 테스트 실행: 기존 테스트 모두 그대로 통과해야 한다

### T4. OpenAPI 스펙 갱신과 문서 (메인)

- 백엔드(9080)를 띄우고 `API_DOCS_URL=http://localhost:9080/v3/api-docs npm run refresh:spec -w packages/api-client` → `openapi.json` 커밋. `npm run generate:api`로 생성이 되는지, 두 앱 `typecheck`가 그대로인지 확인(새 API는 기존 `DefaultApi`(태그 "인증")에 추가됨)
- `docs/requirements.md`: D-49 추가, D-38 "운영 인증 방식" 부분에 "(D-49에서 정함)", D-48의 403 가정 문구 갱신(G003·A002)
- `backend/CLAUDE.md` "도메인과 인증": 쿠키 세션 API, 토큰 읽기 순서, CSRF 규칙, `eduhub.auth.cookie-secure`
- 설계명세 상태: "① 완료"
- critical-reviewer: 설계명세 + PR ① 전체 diff + T1~T3 검토 결과

---

## PR ②: 프론트 shell·MF·전환

공통: `frontend/CLAUDE.md` 규칙(MUI, 생성 클라이언트, 훅으로 감싸기). 새 의존성은 **정확한 버전 고정**, 2주 이상 지난 버전. `npm install`은 `frontend/`에서.

### T5. `packages/common`

| 파일 | 변경 |
|---|---|
| `packages/common/package.json` (새) | 이름 `@eduhub/common`, `main`·`types` = `src/index.ts`(api-client와 같은 방식), 의존성 `@eduhub/api-client`, peer `react`; 개발 의존성은 앱들과 같은 jest·ts-jest·RTL 버전, 스크립트 `test`, `typecheck` |
| `packages/common/jest.config.cjs`, `jest.setup.ts`, `tsconfig.json` (새) | course-mfe 것을 복사 |
| `src/apiError.ts` (새) | course-mfe `apiError.ts` 내용(주석의 403 가정은 G003·A002로) |
| `src/session.ts` (새) | `authApi = new DefaultApi(new Configuration({ basePath: '' }))`(이 패키지의 유일한 인스턴스). `fetchMe(): Promise<SessionUser \| null>`(401이면 null, 그 밖 오류는 throw), `loginSession(email, password): Promise<SessionUser>`, `logoutSession(): Promise<void>`(실패해도 무시). `SessionUser`는 생성 타입 `SessionUserResponse`를 그대로 쓴다 |
| `src/SessionContext.tsx` (새) | `SessionProvider({children})`: 마운트 때 `fetchMe` 한 번. 상태 `{status: 'loading'\|'anonymous'\|'authenticated', user?}`. `login(email, pw)`(성공 시 authenticated, 실패는 throw해 폼이 메시지 표시), `logout()`(서버 호출 뒤 anonymous), `markExpired()`(멱등, anonymous). `fetchMe`가 401 외 오류면 anonymous + `error` 메시지. `useSession()`은 Provider 밖에서 쓰면 throw |
| `src/index.ts` (새) | 위 공개 항목 |

테스트: `apiError.test.ts`(course-mfe에서 옮김), `session.test.ts`(api mock: 401 → null, 성공 반환), `SessionContext.test.tsx`(설계 10장: 시작 `me` 200·401·500, login 성공·실패, logout, `markExpired` 두 번 호출).

### T6. MF 뼈대 (위험 먼저)

| 파일 | 변경 |
|---|---|
| `frontend/package.json` | 스크립트 `dev:shell`, devDependency 없음(각 앱에 둠) |
| 세 앱 `package.json` | `@module-federation/vite`(정확한 버전) 추가. shell은 새 `package.json`(course-mfe와 같은 의존성 + `@eduhub/common` + `react-router-dom` 정확한 버전) |
| `apps/course-mfe/vite.config.ts` | `federation({ name: 'courseMfe', filename: 'remoteEntry.js', exposes: { './CourseCatalog': './src/pages/CourseListPage.tsx', './CourseAdmin': './src/pages/AdminCoursePage.tsx' }, shared: {react, react-dom, @mui/material, @emotion/react, @emotion/styled, @eduhub/common: singleton} })`. 빌드 `base`는 `process.env.EDUHUB_BASE ?? '/'`(운영 `/mfe/course/`). 기존 포트·프록시 유지 |
| `apps/enrollment-mfe/vite.config.ts` | 같은 방식, `name: 'enrollmentMfe'`, `./CourseSearch`·`./MyEnrollments` |
| `apps/shell/` (새) | `index.html`, `vite.config.ts`(포트 3000, `/api` 프록시 `EDUHUB_API_TARGET`, `remotes`: `courseMfe` → `process.env.EDUHUB_COURSE_REMOTE ?? 'http://localhost:3001/remoteEntry.js'`, `enrollmentMfe` 같은 방식 3002, 같은 shared), `src/main.tsx`, `src/remotes.d.ts`(원격 모듈 타입 선언: 각 컴포넌트 props), 최소 `App.tsx`(`/courses`에 `CourseCatalog`만), `tsconfig.json`, jest 설정 |
| 노출 페이지 기본 내보내기 | 원격 노출용으로 각 페이지 파일에 `export default` 추가(기존 이름 내보내기 유지) — 페이지 로직은 바꾸지 않는다 |

- 원격 dev 서버 경로가 플러그인 문서와 다르면(예: `/remoteEntry.js` 대신 다른 경로) 실제 경로로 맞추고 리뷰 요청에 적는다
- 완료 확인(메인): `launch.json`에 `shell` 구성 추가 후 course(3001) + shell(3000) 실행, 브라우저에서 `http://localhost:3000/courses`에 과정 목록이 보이고 콘솔 오류 없음, React·MUI가 한 벌만 로드되는지(네트워크 탭). 세 앱 `build` 성공
- **막히면**: 증상과 시도한 것을 정리해 개발자에게 보고하고 대안(`@originjs/vite-plugin-federation` + 원격 빌드·미리보기)으로 바꿀지 결정을 받는다

### T7. 두 앱을 쿠키 세션으로 전환

| 파일 | 변경 |
|---|---|
| 두 앱 `package.json` | `@eduhub/common` 의존성 |
| `course-mfe/src/auth/adminSession.ts`, `enrollment-mfe/src/auth/employeeSession.ts` | 삭제(및 테스트) |
| 두 앱 `src/api/*Api.ts` | `accessToken` 옵션 제거, `authApi` 제거(공용 패키지가 가짐) |
| 두 앱 `src/api/apiError.ts`(+테스트) | 삭제, 가져오는 곳을 `@eduhub/common`으로 |
| 훅들(`clearToken()` 호출부) | `clearToken()` 호출 삭제(쿠키는 서버가 지우고, 만료 시 `onAuthError` → `markExpired`). `onAuthError` 호출은 그대로 |
| `useAdminLogin`, `useEmployeeLogin` | `useSession().login`을 부르고, 반환된 `role`이 ADMIN/EMPLOYEE가 아니면 `logout()` 뒤 기존 거부 메시지. 요청 중 가드 유지 |
| 두 앱 `App.tsx` | `getToken()` 대신 `useSession().status`. 로그아웃은 `useSession().logout`. `onAuthError`는 `markExpired` |
| 두 앱 `main.tsx` | `<SessionProvider>`로 감싼다 (단독 실행) |

- 테스트: 토큰 저장소 mock을 `@eduhub/common` mock(`useSession`)으로 바꾼다. 단언 내용(로그인 화면 이동, 거부 메시지, 401·403 처리)은 유지. 삭제된 파일의 테스트만 지운다
- 완료: `npm test`(전체 워크스페이스), 두 앱 `typecheck`·`build`
- `grep -rn "sessionStorage\|roleOf\|Token" frontend/apps/*/src`에 토큰 보관 흔적이 남지 않아야 한다
- (T6 검토 경고 2) 두 원격 `package.json`에 `"@eduhub/common": "0.0.1"` 의존성을 넣고 원격 소스가 실제로 `@eduhub/common`을 import해야 MF shared에 들어간다. 완료 확인(메인): shell(3000)에서 `@eduhub/common` 모듈(`SessionContext.tsx`)이 한 번만 로드되는지 네트워크 탭으로 확인
- 원격의 API 인스턴스(`courseApi` 등)도 axios 기본값(XSRF)을 그대로 써야 한다. 인터셉터·`withCredentials` 같은 설정을 공용 인스턴스에만 넣지 않는다(T6 검토)

### T8. shell 완성

| 파일 | 변경 |
|---|---|
| `apps/shell/src/App.tsx` | `BrowserRouter` + 설계 6장 경로표. 원격은 `React.lazy(() => import('courseMfe/CourseCatalog'))` 등 |
| `src/routes/RequireRole.tsx` | `loading` → 스피너, `anonymous` → `<Navigate to={/login?next=현재경로}>`, 역할 다름 → "이 화면을 볼 권한이 없습니다" |
| `src/pages/LoginPage.tsx` | 이메일·비밀번호 폼, `useSession().login`, 성공 시 `safeNext(next)` 또는 역할별 첫 화면(EMPLOYEE `/enroll`, ADMIN `/admin/courses`). 요청 중 버튼 비활성, 실패 메시지(`messageOf`) |
| `src/domain/navigation.ts` | 순수 함수: `safeNext(next)`(`/`로 시작하고 `//`·`/\\`로 시작하지 않는 내부 경로만, 아니면 null), `homeOf(role)`, `menuOf(role \| undefined)` |
| `src/components/AppBar.tsx` | `menuOf` 메뉴(현재 경로 강조), 이름, [로그아웃](→ `/courses`) / 비로그인 [로그인] |
| `src/components/RemoteBoundary.tsx` | 오류 경계 + `Suspense`. 실패 시 "화면을 불러오지 못했습니다." + [다시 시도](경계 리셋 키 증가) |
| `src/main.tsx` | `CssBaseline` + `SessionProvider` + `App` |
| 원격에 넘기는 `onAuthError` | `markExpired()` 후 `navigate('/login?next=' + 현재경로)` |

테스트(원격 모듈은 `jest.mock('courseMfe/CourseCatalog', …, {virtual: true})`):
- `navigation.test.ts`: `safeNext`(내부 경로, `//evil.com`, `https://…`, `/\\evil`, 빈 값), `homeOf`, `menuOf`
- `App.test.tsx`(`MemoryRouter` 또는 초기 경로 지정): 비로그인 `/admin/courses` → 로그인 화면, 로그인 성공 뒤 `next` 이동, EMPLOYEE로 `/admin/courses` → 권한 안내, 역할별 메뉴, 원격 `onAuthError` 호출 → 로그인 화면, 원격 import 실패 → 오류 문구와 [다시 시도], 없는 경로 → 안내
- 완료: `npm test -w apps/shell`, `typecheck`, `build`, 전체 `npm test`
- `CourseAdmin`의 props 이름은 기존 `onUnauthorized`(다른 원격은 `onAuthError`). shell은 같은 처리 함수를 넘긴다
- (T6 검토 경고 1) 원격 장애 격리: shell은 시작 때 쓰지 않는 원격의 `remoteEntry.js`도 받으며 실패 시 여러 번 재시도한다. `RemoteBoundary`가 `lazy()` import 오류만 잡으므로, 시작 시 remoteEntry 실패가 shell 전체(로그인·메뉴)를 막지 않는지 확인한다. 필요하면 런타임 재시도 줄이기·원격 등록을 지연 로딩으로 바꾸기. **메인 브라우저 확인**: course만 끔, enrollment만 끔, 둘 다 끔 각각에서 shell 로그인 화면·메뉴·살아 있는 원격 화면이 정상이고 죽은 원격 경로는 "화면을 불러오지 못했습니다."
- **구현 결과**: `shareStrategy: 'loaded-first'`로 시작 때 원격을 받지 않게 했다. 브라우저 확인 통과(위 세 경우, 원격 재기동 뒤 [다시 시도]로 복구, `SessionContext.tsx`·React·MUI 한 번만 로드, `/enroll`→`/my/enrollments` 전환). 원격 로드 실패는 화면에서 잡히지만 콘솔에 MF 런타임의 "Uncaught Error RUNTIME-008"이 남는다(동작 영향 없음). 검토 1회차 심각 1(같은 구조 라우트 사이 원격·오류 상태 재사용)은 라우트별 `key`로 수정

### T9. 문서 (메인)

- `docs/requirements.md`: D-50 추가. D-25 "운영 배포 방식은 MFE 연결 때" → D-50, D-47 "공용 패키지" → D-50, 개요 줄(21행)과 기술 스택 아래 설명 갱신
- 루트 `CLAUDE.md`: 진행 상태, 디렉터리 지도(`apps/shell` 3000, `packages/common`), 실행 명령(`npm run dev:shell`, 네 서버 함께 띄우기)
- `frontend/CLAUDE.md`: 앱 목록, 공용 코드 규칙(인증·오류 해석은 `@eduhub/common`), MF 노출 규칙(원격은 로그인 폼 없이 `onAuthError`만)
- `.env.example`: `EDUHUB_COURSE_REMOTE`, `EDUHUB_ENROLLMENT_REMOTE`, `EDUHUB_BASE`(빌드용, 셸 환경 변수로 읽음을 주석으로 — 최종 검토 W1로 `EDUHUB_COURSE_BASE`·`EDUHUB_ENROLLMENT_BASE`로 나누고 shell은 `/` 고정). 원격 URL은 shell 빌드 산출물에 박히므로 운영 빌드는 반드시 지정(한 출처면 `/mfe/course/remoteEntry.js` 같은 상대 경로로 충분 — T6 검토로 확인)
- Node 요구: `@module-federation/vite`의 `engines`가 `node ^20.19.0 || >=22.12.0` → `frontend/CLAUDE.md`·루트 실행 명령에 기록
- D-50에 shared 정책 기록: singleton, `requiredVersion`은 각 앱 `package.json`에서 읽음, `strictVersion`은 끔(어긋나면 경고만 — 화면 전체가 안 뜨는 것보다 낫다고 판단)
- 설계·계획 상태 "완료"

### T10. 브라우저 확인 (메인 + 개발자)

설계 10장 마지막 행. 한 브라우저에서는 3000·3001·3002가 쿠키를 공유하므로(설계 8장) 관리자·임직원 흐름은 차례로 확인하거나 다른 브라우저 창을 쓴다. 쿠키 로그인 뒤 **로그인 상태 GET → 쓰기(POST)** 순서가 403 A002 없이 성공하는지 반드시 확인(T7 브라우저 확인에서 백엔드가 인증된 요청마다 `XSRF-TOKEN`을 지우는 결함을 발견). 개발자 도구로 `EDUHUB_AT` HttpOnly, `sessionStorage` 비어 있음, POST 요청의 `X-XSRF-TOKEN` 헤더 확인. 결과를 스크린샷으로 공유.

- **결과(2026-12-03, 백엔드 8080 local)**: 모두 통과.
  - 비로그인 `/courses`: 과정 목록 표시, 메뉴는 [과정 목록]·[로그인]만
  - 임직원 흐름: `/enroll` → `/login?next=%2Fenroll` → 로그인 → `/enroll`로 복귀. 과정 상세 GET 뒤 신청 POST 201("신청이 확정되었습니다"), 취소 POST 200, 내 신청 내역에 "취소" 표시
  - 임직원으로 `/admin/courses`: "이 화면을 볼 권한이 없습니다." 로그아웃: `/courses`로 이동하고 쿠키가 지워짐
  - 관리자 흐름: next 없이 로그인하면 `/admin/courses`. 과정 상세·회차 명단 GET 200, 과정 수정 PUT 200
  - 보안 확인:
    - `sessionStorage`·`localStorage`가 비어 있음
    - `document.cookie`에는 `XSRF-TOKEN`만 보이므로 `EDUHUB_AT`은 HttpOnly
    - 쓰기 요청에 `X-XSRF-TOKEN`(쿠키와 같은 값)이 붙고 `Authorization` 헤더는 없음
    - `EDUHUB_AT`의 쿠키 속성은 `AuthControllerTest`가 고정한다

---

## 위험 영역

| 위험 | 작업 | 대응 |
|---|---|---|
| CSRF 매처·설정 실수로 기존 API 403 | T3 | Bearer 회귀(기존 테스트 전체) + 쿠키 경로 8개 시나리오 |
| Spring Security 7 API 이름·지연 CSRF 토큰 | T3 | 실제 API 확인, 동작은 테스트로 고정, 달라진 점은 리뷰 요청에 기록 |
| `Set-Cookie` 속성 단언이 서블릿 컨테이너·MockMvc에서 다르게 보임 | T1·T2 | `ResponseCookie` 문자열 헤더로 단언 |
| MF 플러그인과 Vite 5.4·Windows | T6 | 가장 먼저 브라우저 확인, 막히면 보고 |
| shared singleton 실패로 React 두 벌(훅 오류)·MUI 스타일 중복 | T6·T8 | 네트워크 탭·콘솔 확인, `@eduhub/common`도 singleton |
| 공용 패키지의 `SessionProvider`가 shell과 원격에서 서로 다른 인스턴스 | T6·T8 | singleton 공유. 원격 페이지는 `useSession`을 쓰지 않고 `onAuthError`만 쓰므로 영향이 작다 |
| 두 앱 전환 중 테스트 대량 수정 | T7 | 단언은 유지하고 mock만 교체, 단언을 바꿔야 하면 보고 |
| PR ② diff 1,000줄 넘음 | T5~T8 | 각 작업 끝에 줄 수를 보고, 넘으면 개발자에게 알린다(CLAUDE.md 5) |
