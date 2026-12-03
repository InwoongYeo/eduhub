# 설계명세: shell·Module Federation 연결과 운영 인증 방식 (D-38 후속)

- 상태: 승인 (2026-12-03, Q1~Q10 모두 제안대로). 구현계획 `docs/plans/shell-auth.md`. ① 백엔드 완료(D-49, CSRF 핫픽스 포함), ② 프론트 구현·문서·브라우저 확인(T10)·최종 검토 완료(D-50)
- 관련: 기술 스택(Module Federation), NFR-03(보안), NFR-04(API 계약), NFR-06(운영성), NFR-07(화면은 MFE로 분리), D-06, D-22, D-25, D-38, D-47, D-48

## 1. 현재 상태

- 프론트는 단독 실행 앱 두 개뿐이다. `course-mfe`(3001, 과정 조회·관리·명단)와 `enrollment-mfe`(3002, 임직원 신청). shell과 Module Federation(MF) 연결은 없다 (기술 스택 표와 다름)
- 로그인은 앱마다 따로 한다. `POST /api/v1/auth/login`이 JWT를 **응답 본문**으로 주고, 앱이 `sessionStorage`(`eduhub.adminToken`, `eduhub.employeeToken`)에 두고 `Authorization: Bearer`로 붙인다. 역할은 앱이 JWT payload를 직접 읽어 판단한다(`roleOf`)
- D-38은 "`sessionStorage`는 XSS에 노출되므로 운영 인증 방식(쿠키·BFF 등)은 MFE 연결·보안 작업 때 다시 정한다", D-25는 "운영 배포 방식은 MFE 연결 때 다시 정한다", D-47은 "공용 패키지는 shell 연결·인증 재설계 때 만든다"고 미뤄 두었다. 이번이 그 시점이다
- 백엔드는 무상태 JWT 리소스 서버(`SecurityConfig`), CSRF 꺼짐, CORS 설정 없음(D-25), 토큰 수명 1시간(`jwt.expiration: 1h`), 로그아웃 API 없음
- 주소 기반 라우팅은 없다. 두 앱 모두 상태로 탭을 바꾼다 (D-38, D-47, D-48 "별도 탭·라우팅은 shell 연결 때")

## 2. 범위

| 이번에 한다 | 이번에 하지 않는다 |
|---|---|
| **운영 인증 방식**: HttpOnly 쿠키 세션 로그인·로그아웃·내 정보 API, 쿠키 인증 요청의 CSRF 방어 (Q1) | 리프레시 토큰·자동 연장, 토큰 폐기 목록 (Q8) |
| **shell 앱**(`apps/shell`, 3000): 공통 로그인, 상단 메뉴, 주소 기반 라우팅, 원격 모듈 불러오기 (Q3·Q4·Q7) | 배포 인프라(nginx 설정 파일, Dockerfile, CI 배포) — 배포 구조는 문서로만 정한다 (Q9) |
| course-mfe·enrollment-mfe를 MF 원격 모듈로 노출 (Q3) | course-mfe 상세에서 enrollment-mfe 신청 대화상자 재사용 (D-47 열린 항목, Q10) |
| 공용 패키지 `packages/common`: 인증 클라이언트(세션 조회·로그인·로그아웃), 오류 해석 (Q6) | 확인 대화상자 등 화면 컴포넌트 공용화 (Q6) |
| 두 앱의 토큰 보관(`sessionStorage`) 제거, 쿠키 방식으로 전환. 단독 실행은 유지 (Q5) | D-38의 다른 후속 과제(분류 Select 보정, 마지막 페이지 보정) |

기존 `POST /api/v1/auth/login`(본문으로 JWT)은 **그대로 둔다**. Swagger·백엔드 테스트·API 클라이언트용이고, 브라우저 화면은 더 이상 쓰지 않는다.

## 3. 운영 인증 방식 (Q1)

### 3-1. 방식 비교

| 방식 | XSS로 토큰 탈취 | CSRF | 구현량 | 판단 |
|---|---|---|---|---|
| A. 지금 그대로 (`sessionStorage` + Bearer) | 가능 | 없음 | 0 | D-38이 운영에 쓰지 않기로 함 |
| **B. HttpOnly 쿠키에 JWT** + CSRF 이중 제출 | 불가(스크립트가 못 읽음) | 방어 필요 → Spring CSRF 쿠키 토큰 | 백엔드 중, 프론트 소 | **제안** |
| C. BFF(별도 서버가 세션 보관, 백엔드엔 서버 간 토큰) | 불가 | 방어 필요 | 새 서버 하나 | 이 규모에 과함 |

B를 제안한다. XSS가 생기면 쿠키 방식에서도 "그 페이지에서 요청 보내기"는 막지 못하지만, 토큰을 가져가 다른 곳에서 쓰는 것은 막는다. 서버는 지금처럼 무상태 JWT 검증을 그대로 쓴다.

### 3-2. API

| 메서드·경로 | 인증 | 요청 | 응답 | 오류 |
|---|---|---|---|---|
| `POST /api/v1/auth/session` (새) | 없음 | `LoginRequest {email, password}` (기존과 같음) | 200 `SessionUserResponse {employeeId, name, role}` + `Set-Cookie: EDUHUB_AT=<JWT>` + `Set-Cookie: XSRF-TOKEN=<값>`. **본문에 토큰 없음** | 401 A001(기존과 같은 규칙: 없는 이메일·틀린 비밀번호·비활성 계정), 400 G001 |
| `GET /api/v1/auth/me` (새) | 필요(쿠키 또는 Bearer) | - | 200 `SessionUserResponse` | 401 G002, 비활성 계정·없는 사용자면 401 G002 |
| `POST /api/v1/auth/logout` (새) | 없음(쿠키 없어도 204) | - | 204 + `EDUHUB_AT` 삭제(`Max-Age=0`) | - |
| `POST /api/v1/auth/login` (기존) | 없음 | 그대로 | 그대로(`TokenResponse`) | 그대로 |

- `SessionUserResponse`: `employeeId`(= `users.id`, D-44와 같은 의미), `name`, `role`(`EMPLOYEE`·`ADMIN`). 이메일은 넣지 않는다(화면에 필요 없음)
- `/auth/me`가 DB에서 사용자를 다시 읽는 이유: 이름 표시와, 비활성화된 사용자(D-46 후속)를 화면 진입 때 걸러 내기 위해서. 다른 API의 인증은 지금처럼 토큰 검증만 한다
- 알려진 한계(T2 검토): `/auth/me`의 `role`은 DB 값이고 다른 API의 권한은 JWT `role` 클레임이라, 역할이 바뀌면 토큰 만료(최대 1시간)까지 어긋날 수 있다. 지금은 역할 변경 기능이 없다. 생기면 그때 토큰 무효화와 함께 정한다
- 로그아웃은 쿠키만 지운다. JWT는 무상태라 만료(1시간)까지 유효하다 — 쿠키를 지운 브라우저에서는 더 쓸 수 없고, 탈취된 토큰은 HttpOnly라 생기기 어렵다(알려진 한계로 기록)

### 3-3. 쿠키

| 쿠키 | 값 | 속성 |
|---|---|---|
| `EDUHUB_AT` | JWT(기존 `JwtTokenProvider.issue`) | `HttpOnly`, `SameSite=Strict`, `Path=/api`, `Max-Age` = 토큰 수명, `Secure` = 설정값 |
| `XSRF-TOKEN` | Spring CSRF 토큰 | `HttpOnly` 아님(스크립트가 읽어 헤더로 보냄), `SameSite=Strict`, `Path=/`, `Secure` = 설정값 |

- `Secure`는 설정 `eduhub.auth.cookie-secure`(기본 `true` — 설정이 없어도 코드 기본값 true, `local`·`dev`는 `false`). 비밀 값이 아니므로 프로필 설정 파일에 둔다(새 환경 변수 없음)
- 로그아웃은 `EDUHUB_AT`과 `XSRF-TOKEN`을 함께 지운다
- `XSRF-TOKEN`은 세션 쿠키라 브라우저를 다시 열면 사라지고 `EDUHUB_AT`(1시간)은 남을 수 있다. 프론트(`SessionProvider`)가 시작할 때 `/auth/me`를 불러 `XSRF-TOKEN`을 다시 받으므로 문제가 없다 — PR ②는 이 순서를 지켜야 한다(최종 검토 P2)
- 알려진 한계(최종 검토 P3): 형제 서브도메인이 상위 도메인 쿠키(`Domain=`)나 더 구체적인 Path로 `XSRF-TOKEN`·`EDUHUB_AT`을 심을 수 있다(쿠키 주입). CORS가 없어 교차 출처에서 `X-XSRF-TOKEN` 헤더를 보낼 수 없으므로 CSRF로 이어지지 않는다. 운영 도메인에 신뢰할 수 없는 형제 서브도메인이 생기면 `__Host-` 접두어 쿠키를 검토한다
- 쿠키 이름·속성은 `global.security.AuthCookies` 한 곳에서 만든다

### 3-4. 요청 인증 (`SecurityConfig`)

- 토큰 읽기: `BearerTokenResolver`를 바꿔 **`Authorization` 헤더가 있으면 헤더, 없으면 `EDUHUB_AT` 쿠키**에서 읽는다. 기존 테스트·Swagger(헤더)는 그대로 동작한다
- **공개 경로(permitAll)에서는 쿠키를 읽지 않는다**(T1 검토 경고): 브라우저가 만료·위조·키 교체된 쿠키를 자동으로 붙이면 리소스 서버가 공개 경로까지 401로 막아, 비로그인 과정 목록과 재로그인(`/auth/login`, `/auth/session`)이 실패한다. 공개 경로 목록은 `SecurityConfig` 한 곳에 두고 resolver와 `permitAll`이 같이 쓴다. 헤더는 공개 경로에서도 지금처럼 읽는다(클라이언트가 직접 붙이므로). 보호 경로의 무효 쿠키는 401 G002 → 프론트는 비로그인으로 처리
- 같은 이름 쿠키가 여럿이면 비어 있지 않은 첫 값을 쓴다. `Authorization: Bearer`가 형식 오류면 쿠키로 넘어가지 않고 401(기본 동작), Bearer가 아닌 스킴은 헤더 없음으로 보고 쿠키를 읽는다
- CSRF: 켜되 **쿠키로 인증하는 쓰기 요청에만** 요구한다
  - 요구 조건: 메서드가 GET·HEAD·OPTIONS·TRACE가 아니고, **`Authorization: Bearer` 헤더가 없고**(Bearer 아닌 스킴·빈 헤더는 없는 것으로 본다), `EDUHUB_AT` 쿠키가 있다. "Bearer 헤더가 있는가"는 resolver와 매처가 같은 메서드 하나로 판단한다(최종 검토 S1: 매처는 헤더 존재만, resolver는 Bearer만 봐서 `Authorization: Basic` + 쿠키 쓰기가 CSRF 없이 통과했다). Bearer 아닌 헤더가 있으면 쿠키 사용을 막지 않는 이유: 사내 프록시(Basic·Negotiate)가 모든 요청에 `Authorization`을 붙이는 환경에서도 쿠키 로그인이 되게 하려고
  - Bearer 헤더 요청은 브라우저가 자동으로 붙이지 않으므로 CSRF 대상이 아니다 → 기존 백엔드 테스트 258개는 바뀌지 않는다
  - 저장소: `CookieCsrfTokenRepository.withHttpOnlyFalse()`, 헤더 이름 `X-XSRF-TOKEN`(axios 기본값과 같아 프론트 코드 추가 없음), 요청 처리기는 SPA용으로 XOR 마스킹 없는 `CsrfTokenRequestAttributeHandler`
  - 토큰 발급: `/auth/session`·`/auth/me` 응답에서 CSRF 토큰을 읽어 `XSRF-TOKEN` 쿠키가 항상 내려가게 한다(Spring은 토큰을 지연 생성하므로)
  - `/auth/session`·`/auth/logout`은 CSRF 요구에서 뺀다(로그인 전이라 토큰이 없음. 로그아웃 CSRF는 피해가 "로그아웃됨"뿐). 기존 `/auth/login`도 뺀다(T3): 공개 경로라 쿠키로 인증되지 않으므로 새 공격 면이 없고, 남은 쿠키가 있어도 재로그인이 막히지 않게 한다
  - 구현 주의(T3): Spring Security 7의 리소스 서버 설정은 "토큰을 읽을 수 있는 요청"을 CSRF에서 자동 제외하는데, 우리 resolver는 쿠키도 읽으므로 쿠키 요청이 전부 빠진다. 그래서 `CsrfFilter`의 매처를 `ObjectPostProcessor`로 덮어쓴다. `CsrfProtectionTest`의 A002 시나리오가 버전 업 때 회귀를 잡는다. 덮어쓰므로 `csrf.ignoringRequestMatchers(...)`를 더해도 무시된다 — 제외 경로는 `SecurityConfig.CSRF_EXEMPT_PATHS`에만 넣는다
  - 핫픽스: 무상태에서 `CsrfAuthenticationStrategy`가 인증된 요청마다 `XSRF-TOKEN` 쿠키를 지워 이후 쓰기가 403 A002가 됐다. `csrf.sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy())`로 인증 시 토큰 교체를 끈다(`CsrfTokenPersistenceTest`)
  - 순서: `CsrfFilter`가 인증 필터보다 먼저 돈다. 그래서 무효·만료 쿠키로 CSRF 헤더 없이 쓰기 요청을 보내면 401 G002가 아니라 **403 A002**다(CSRF 헤더가 맞으면 401 G002). 프론트는 둘 다 다시 로그인으로 처리하므로 그대로 둔다
- CSRF 실패는 403 **새 코드 `A002` "보안 토큰이 올바르지 않습니다. 다시 로그인해 주세요."** — 권한 부족(G003)과 구분해 원인을 알 수 있게 한다. 프론트는 지금처럼 403을 인증 오류로 보고 로그인 화면으로 보낸다(다시 로그인하면 새 토큰을 받으므로 복구 경로로 맞다). D-48의 "백엔드 403은 G003뿐" 가정은 "G003·A002뿐, 둘 다 다시 로그인으로 복구"로 고친다
- CORS: 여전히 설정하지 않는다. 운영은 같은 출처(4장), 개발은 각 Vite 프록시(D-25 유지)

## 4. 배포 구조 (Q9, D-25 재결정)

운영은 **한 출처** 뒤에 모두 둔다. 쿠키(`SameSite=Strict`)·CSRF·CORS 없음이 모두 이 전제에 기댄다.

```
https://eduhub.example/            → shell 정적 파일 (index.html, SPA 경로는 index.html로)
https://eduhub.example/mfe/course/ → course-mfe 빌드 결과 (remoteEntry.js 포함)
https://eduhub.example/mfe/enrollment/ → enrollment-mfe 빌드 결과
https://eduhub.example/api/        → 백엔드 (리버스 프록시)
```

- 각 원격 앱의 Vite `base`를 `/mfe/course/`, `/mfe/enrollment/`로 둔다(빌드 때만, 셸 환경 변수 `EDUHUB_COURSE_BASE`·`EDUHUB_ENROLLMENT_BASE` — 최종 검토 W1로 앱별 이름. shell은 `/` 고정). shell의 원격 주소는 빌드 시 환경 변수(`EDUHUB_COURSE_REMOTE`, `EDUHUB_ENROLLMENT_REMOTE`, 없으면 개발 주소)로 정한다 → `.env.example`에 추가
- 이번에는 이 구조를 결정 사항과 문서로만 정하고, 리버스 프록시 설정 파일·이미지는 만들지 않는다(NFR-06 런북 작업 때)
- 개발: shell(3000)이 `/api`를 백엔드로 프록시하고(`EDUHUB_API_TARGET`, D-47과 같음), 원격 모듈은 3001·3002 개발 서버에서 직접 불러온다. API 호출은 원격 코드라도 **shell 페이지에서** 실행되므로 shell 출처(3000)의 `/api`로 가고 쿠키도 3000에 붙는다

## 5. Module Federation (Q3)

- 플러그인: **`@module-federation/vite`**(Module Federation 공식 Vite 플러그인). 원격 앱을 개발 서버로 띄운 채 shell이 불러올 수 있다. 대안 `@originjs/vite-plugin-federation`은 원격을 매번 빌드해 미리보기로 띄워야 해 개발이 번거롭다. 정확한 버전은 구현 때 npm에서 확인해 고정한다(2주 이상 지난 버전, 다른 의존성처럼 `^` 없이)
- 공유(singleton): `react`, `react-dom`, `@mui/material`, `@emotion/react`, `@emotion/styled`, `@eduhub/common`(인증 상태를 한 벌만 두기 위해). 버전은 이미 세 앱이 같다
- 노출 모듈:

| 원격 | 노출 이름 | 내용 | props |
|---|---|---|---|
| course-mfe | `./CourseCatalog` | 과정 조회(현재 `CourseListPage`) | 없음 |
| course-mfe | `./CourseAdmin` | 과정 관리(현재 `AdminCoursePage`, 상세·명단 포함) | `onUnauthorized`(기존 이름 유지, 뜻은 `onAuthError`와 같음 — T6 검토) |
| enrollment-mfe | `./CourseSearch` | 과정 찾기·신청(현재 `CourseSearchPage`) | `onAuthError` |
| enrollment-mfe | `./MyEnrollments` | 내 신청 내역(현재 `MyEnrollmentsPage`) | `onAuthError` |

- 원격 모듈은 로그인 폼을 그리지 않는다. 로그인·로그아웃·역할 판단은 shell 몫이고, 원격은 401·403을 받으면 `onAuthError()`만 부른다(지금 구조와 같음)
- 원격 하나를 못 불러오면(서버 꺼짐 등) shell은 그 화면 자리에 "화면을 불러오지 못했습니다. [다시 시도]"를 보이고 나머지 메뉴는 쓸 수 있다(오류 경계 + `React.lazy`). 플러그인 기본값(`shareStrategy: 'version-first'`)은 시작 때 모든 원격의 `remoteEntry.js`를 받으므로, shell은 `'loaded-first'`로 그 경로를 열 때만 받게 한다(T8, 원격 하나·둘 다 끈 상태로 브라우저 확인)

## 6. shell 앱 (Q4·Q7)

- `frontend/apps/shell`, 포트 3000, 루트 스크립트 `dev:shell`. React 18 + TS + MUI(기존과 같은 버전), 라우터 `react-router-dom`(버전 고정)
- 앱 시작 때 `GET /auth/me`로 로그인 상태를 확인한다(401이면 비로그인). 로딩 중에는 화면 전체 스피너
- 경로와 메뉴:

| 경로 | 화면(원격) | 보이는 조건 |
|---|---|---|
| `/` | `/courses`로 이동 | - |
| `/courses` | `CourseCatalog` | 누구나(로그인 없이, D-22) |
| `/login` | shell 로그인 폼 (로그인 뒤 원래 가려던 경로 또는 역할별 첫 화면) | 비로그인 |
| `/enroll` | `CourseSearch` | EMPLOYEE |
| `/my/enrollments` | `MyEnrollments` | EMPLOYEE |
| `/admin/courses` | `CourseAdmin` | ADMIN |
| 그 밖 | "페이지를 찾을 수 없습니다" | - |

- 역할에 맞지 않는 경로: 비로그인이면 `/login?next=…`(`next`는 앱 내부 경로만 허용, 열린 리다이렉트 방지), 로그인했는데 역할이 다르면 "이 화면을 볼 권한이 없습니다" 안내
- 상단 바: 메뉴(역할에 맞는 것만), 로그인 사용자 이름, [로그아웃]. 로그아웃은 `/courses`로 먼저 이동한 뒤 `POST /auth/logout`(보호 경로에서 로그아웃할 때 `/login?next=`로 튀지 않게, 실패해도 화면은 비로그인 — T8 검토)
- 원격의 `onAuthError`: shell이 세션 상태를 비로그인으로 바꾸고 `/login?next=현재경로`로 보낸다
- 한 브라우저에는 한 사용자만 로그인한다(쿠키 하나). 관리자로 로그인하면 임직원 세션은 끝난다 — 지금의 "앱마다 따로 로그인"과 다른 점

## 7. 공용 패키지 `packages/common` (Q6)

| 파일 | 내용 |
|---|---|
| `src/apiError.ts` | `statusOf`, `isAuthError`(401·403), `messageOf` — 두 앱의 복사본을 옮긴다 |
| `src/session.ts` | 생성 클라이언트(`AuthApi` 등)로 `fetchMe()`, `loginSession(email, password)`, `logoutSession()`. 인스턴스는 이 파일 한 곳에서 만든다 |
| `src/SessionContext.tsx` | `SessionProvider`, `useSession()` → `{ user, status: 'loading' \| 'anonymous' \| 'authenticated', login, logout, markExpired }`. shell과 단독 실행 앱이 같이 쓴다 |
| `src/index.ts` | 공개 목록 |

- 확인 대화상자는 두 앱의 동작이 이미 달라(D-48의 `confirmDisabled` 등) 이번에 합치지 않는다
- frontend/CLAUDE.md의 "겹치는 코드는 지금은 복사" 규칙을 "인증·오류 해석은 `@eduhub/common`, 화면 컴포넌트는 앱별"로 고친다

## 8. 두 앱의 변경 (Q5)

- 토큰 보관 파일(`auth/adminSession.ts`, `auth/employeeSession.ts`)과 `roleOf` 제거. 생성 클라이언트 인스턴스에서 `accessToken` 제거(쿠키가 자동으로 붙음). `apiError.ts`는 `@eduhub/common`에서 가져온다
- 로그인 폼(`AdminLoginForm`, `EmployeeLoginForm`)은 단독 실행용으로 남기되 `useSession().login`을 쓰고, 역할 검사(ADMIN·EMPLOYEE만)는 응답의 `role`로 한다(JWT 해석 없음)
- 단독 실행(`npm run dev`, `dev:enrollment`)의 `main.tsx`는 `SessionProvider`로 감싼 기존 `App`을 그대로 띄운다. MF 노출 모듈은 `App` 대신 페이지 컴포넌트다
- 페이지 컴포넌트·훅·도메인 함수는 바꾸지 않는다(`onAuthError` 계약 유지). 바뀌는 것은 인증 연결부뿐
- 쿠키는 포트로 나뉘지 않는다(T7 검토 정정): 한 브라우저에서 `localhost:3000·3001·3002`는 `EDUHUB_AT`·`XSRF-TOKEN`을 함께 쓴다. 그래서 단독 실행 앱끼리도 세션을 공유한다 — 3001에서 관리자로 로그인한 뒤 3002를 열면 `/auth/me`가 ADMIN이라 임직원 로그인 폼이 보이고, 3002에서 임직원으로 로그인하면 3001의 관리자 쿠키가 덮어써져 3001은 다음 요청에서 로그인 화면으로 돌아간다. 역할 불일치 거부 흐름의 `logout`도 다른 앱의 쿠키를 지운다. 정상 동작이며, 두 역할을 동시에 보려면 다른 브라우저(또는 시크릿 창)를 쓴다
- 알려진 한계(T7 검토): 역할 불일치 로그인 직후의 `logout` 호출이 서버 오류로 실패하면(공용 `logoutSession`이 오류를 삼킴) 화면은 거부 메시지지만 다른 역할의 쿠키가 남아, 새로 고침 때 그 역할로 복원될 수 있다. 확률이 낮아 그대로 둔다

## 9. 정합성·동시성

- 수량 변경 없음. 락·유일 제약 변경 없음
- 세션 상태 경쟁: `onAuthError`가 여러 원격에서 동시에 와도 `markExpired`는 여러 번 불러도 결과가 같다(매번 비로그인으로 두고 진행 중인 응답을 무효화)
- 로그인 중 두 번 누르기: 로그인 폼은 요청 중 버튼 비활성(기존과 같음)

## 10. 테스트

| 대상 | 시나리오 |
|---|---|
| 백엔드 `AuthControllerTest`(MockMvc) | `/auth/session` 성공: 200, 본문 `employeeId·name·role`, 토큰 없음, `EDUHUB_AT` 쿠키 `HttpOnly·SameSite=Strict·Path=/api·Max-Age`, `XSRF-TOKEN` 쿠키. 실패 규칙 3가지 401 A001 |
| | `/auth/me`: 쿠키로 200, Bearer로 200, 없으면 401 G002, 비활성 사용자 401 |
| | `/auth/logout`: 204, `EDUHUB_AT` `Max-Age=0`, 쿠키 없어도 204 |
| 백엔드 CSRF | 쿠키 + CSRF 헤더 POST(예: 수강 신청) 성공, 쿠키만 있고 헤더 없음 403 A002, 헤더 값 불일치 403 A002, **Bearer 헤더 POST는 CSRF 없이 성공**, GET은 쿠키만으로 성공, 쿠키와 Bearer가 함께 오면 Bearer 우선 |
| 백엔드 회귀 | 기존 258개 그대로 통과(Bearer 경로 불변) |
| `@eduhub/common` | `isAuthError`·`messageOf`(옮긴 테스트), `SessionProvider`: 시작 시 `me` 200 → authenticated, 401 → anonymous, `login` 성공·실패, `logout`, `markExpired` 멱등 |
| shell | 라우팅: 비로그인 `/admin/courses` → `/login?next=…`, 로그인 뒤 `next`로 이동, `next`가 외부 주소면 무시, 역할 다르면 권한 안내, 메뉴가 역할별로 보임, 원격 로딩 실패 시 오류 표시와 다시 시도 (원격 모듈은 테스트에서 mock) |
| 두 앱 | 로그인 폼이 `useSession().login`을 쓰고 역할이 다르면 거부, 기존 테스트에서 토큰 저장소 mock 제거·교체 후 모두 통과 |
| 브라우저 직접 확인 | 백엔드(9080) + course(3001) + enrollment(3002) + shell(3000): 비로그인 과정 조회, 임직원 로그인 → 신청·내역, 로그아웃 → 관리자 로그인 → 과정 관리·명단, 개발자 도구에서 `EDUHUB_AT`이 HttpOnly이고 `sessionStorage`에 토큰 없음 |

## 11. 위험과 확인할 점

| 위험 | 대응 |
|---|---|
| `@module-federation/vite`와 Vite 5.4·React 18 조합, Windows 개발 환경 동작 | T(MF 뼈대) 작업을 먼저 하고 브라우저로 원격 하나를 불러오는 것부터 확인. 막히면 개발자에게 보고하고 `@originjs` 방식(원격 빌드 + 미리보기)으로 바꿀지 정한다 |
| MUI·emotion이 singleton으로 공유되지 않으면 테마·스타일 중복 | 공유 설정 + 브라우저에서 스타일 태그 중복 확인 |
| CSRF 매처가 잘못되면 기존 API가 403 | Bearer 회귀 테스트 + 쿠키 경로 테스트를 함께 둔다 |
| Spring Security 버전(Boot 4.1.2)의 CSRF API 이름 차이 | 구현 때 실제 API로 확인, 동작은 10장 테스트로 고정 |
| 작업량이 크다(백엔드·공용 패키지·shell·두 앱) | **PR 두 개로 나눈다 (Q2)**: ① 백엔드 쿠키 인증 ② 프론트 shell·MF·전환 |

## 12. 질문과 결정 (2026-12-03 개발자 승인: 모두 제안대로)

| 번호 | 질문 | 제안 |
|---|---|---|
| Q1 | 운영 인증 방식 | **HttpOnly 쿠키(JWT) + 쿠키 인증 쓰기 요청에만 CSRF 이중 제출**. 기존 Bearer 로그인 API는 유지 |
| Q2 | 작업·PR 단위 | 설계는 하나, **PR 두 개**: ① 백엔드(쿠키 세션 API, 토큰 읽기, CSRF, A002) ② 프론트(`packages/common`, shell, MF, 두 앱 전환). ①은 프론트에 영향 없이 먼저 병합 가능 |
| Q3 | MF 플러그인 | `@module-federation/vite`. 개발 서버 원격 지원이 이유 |
| Q4 | 라우팅 | shell에 `react-router-dom`, 6장 경로표. 원격 내부 탭은 그대로(원격 안 라우팅은 하지 않음) |
| Q5 | 단독 실행 유지 | 유지(개발·테스트 편의). 다만 로그인은 쿠키 세션으로 바꿈 |
| Q6 | 공용 패키지 범위 | 인증 세션·오류 해석만 `packages/common`. 확인 대화상자 등 화면 컴포넌트는 앱별 유지 |
| Q7 | shell 로그인 | 공통 로그인 하나, 역할별 메뉴. 한 브라우저 한 사용자 |
| Q8 | 토큰 수명·연장 | 지금처럼 1시간, 만료되면 다시 로그인. 리프레시 토큰은 하지 않음 |
| Q9 | 운영 배포 구조 | 한 출처 + 경로 분리(4장)를 결정 사항으로만 기록. 프록시 설정·이미지는 런북 작업 때 |
| Q10 | course-mfe 상세에서 신청 대화상자 재사용(D-47) | 하지 않음. 임직원은 `/enroll`, 관리자는 `/admin/courses`로 화면이 이미 나뉨 |

## 13. 결정 사항 기록 (승인 시)

- D-49: 운영 인증 방식 — HttpOnly 쿠키 세션과 CSRF (Q1, Q8), D-38의 "운영 인증 방식" 항목 완료 표시, D-48의 403 가정 갱신
- D-50: shell·Module Federation 연결과 배포 구조 (Q2~Q7, Q9, Q10), D-25 "운영 배포 방식"과 D-47 "공용 패키지" 항목 갱신
