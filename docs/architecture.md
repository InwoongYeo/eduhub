# EduHub 아키텍처 개요 (NFR-08)

> 목적: 팀원 누구나 **AI 없이** EduHub의 구조와 핵심 파일의 역할을 설명할 수 있게 한다(NFR-08, 확인 방법 "발표 시 확인").
> 이 문서는 지도다. 결정의 이유와 세부 규칙은 `docs/requirements.md`의 D-번호를 따라가 읽는다.
> 기준: main `dfdbb11` (2026-12-10). 구조가 바뀌면 이 문서도 함께 고친다.

## 1. 한 장 요약

EduHub는 사내 교육과정을 조회하고 회차에 수강 신청하는 시스템이다. 정원이 차면 대기자로 등록되고, 확정자가 취소하면 대기 1순위가 자동으로 확정된다.

```mermaid
flowchart LR
  subgraph Browser["브라우저"]
    Shell["shell (MF 호스트)<br/>로그인·메뉴·라우팅·역할 판단"]
    CM["course-mfe (원격)<br/>과정 조회·관리, 명단·수료, 사용자 관리"]
    EM["enrollment-mfe (원격)<br/>과정 찾기·신청·취소, 내 신청 내역"]
    Shell -- "import('courseMfe/…')" --> CM
    Shell -- "import('enrollmentMfe/…')" --> EM
  end
  subgraph Server["Spring Boot (한 프로세스·한 포트)"]
    API["/api/v1/** REST API"]
    Static["정적 파일 서빙 (D-56)<br/>/, /mfe/course/, /mfe/enrollment/"]
  end
  DB[("MySQL 8.4<br/>(local은 H2)")]
  Browser -- "쿠키 세션(HttpOnly JWT) + CSRF" --> API
  Browser -- "GET 정적 파일" --> Static
  API --> DB
```

| 층 | 기술 | 위치 |
|---|---|---|
| 프론트 | React 18 + TypeScript + MUI, Vite + Module Federation, npm workspaces | `frontend/` |
| API 클라이언트 | OpenAPI 스펙에서 생성한 Axios 클라이언트(NFR-04) | `frontend/packages/api-client` |
| 백엔드 | Spring Boot 4.1.2 / Java 21, Spring Data JPA, Spring Security(OAuth2 Resource Server로 JWT 검증), Flyway | `backend/` |
| DB | MySQL 8.4(dev·staging), H2 메모리(local 기본) | `docker-compose.yml`, `db/migration` |
| 배포 | GitHub Actions + 스테이징 PC의 자체 호스팅 러너, 백엔드가 프론트 정적 파일까지 서빙 | `.github/workflows/`, `scripts/` |

## 2. 백엔드

### 2-1. 패키지 구조 (도메인별, NFR-07)

```
com.eduhub
├── user          로그인·인증, 사용자 관리(비활성화 대상)
├── course        과정·회차 조회와 관리
├── enrollment    수강 신청·대기·취소·승급, 명단·수료, 비활성화 조정
├── notification  확정·승급 알림 기록 (컨트롤러 없음)
└── global        config, security, error, common, init, health, web
```

각 도메인 안은 `controller` → `service` → `repository` 와 `domain`(엔티티), `dto`(요청·응답)로 나눈다.

**의존 방향** (화살표 = "참조한다"). 거꾸로 가는 참조는 `ArchitectureTest`가 막는다(D-75).

```mermaid
flowchart LR
  enrollment --> course
  enrollment --> user
  enrollment --> notification
  notification -. "domain만 읽음" .-> user
  notification -. "domain만 읽음" .-> course
```

- `course`는 `enrollment`를 모른다. 회차 정원이 바뀌어 대기자를 승급해야 할 때는 `course`가 **같은 트랜잭션의 동기 이벤트**(`SessionUpdatedEvent`)를 발행하고 `enrollment`의 리스너가 받는다(D-41).
- `notification`은 `enrollment`를 모른다. 확정·승급하는 쪽이 `NotificationService.record`를 직접 부른다(D-42).

### 2-2. 핵심 파일

| 파일 | 역할 | 설명할 때 핵심 |
|---|---|---|
| `enrollment/service/EnrollmentService.java` | 신청(`enroll`)·취소(`cancel`)·내 신청 조회 | 첫 쿼리가 **회차 행 쓰기 잠금**(`findByIdForUpdate`). 자리 있으면 CONFIRMED, 없으면 WAITING. 중복은 DB 유일 제약 |
| `enrollment/service/WaitlistPromoter.java` | 빈자리만큼 대기자를 순서대로 확정 | 승급 경로는 **이것 하나**(취소·정원 증가 공용). 호출자 트랜잭션 필수(`MANDATORY`). 비활성 대기자는 취소하고 다음으로(D-46) |
| `enrollment/service/WaitlistPromotionListener.java` | 회차 수정 이벤트를 받아 승급 | `@EventListener` + `MANDATORY`. `@Async`·커밋 뒤 리스너를 쓰지 않는 이유: 잠금 밖에서 돌면 정원이 깨진다 |
| `course/domain/CourseSession.java` | 회차 엔티티. 정원(`capacity`), 확정 인원(`confirmedCount`) | `reserveSeat()`/`releaseSeat()`로만 확정 인원을 바꾼다. 남은 자리 = 정원 − 확정 인원(D-21) |
| `course/repository/CourseSessionRepository.java` | 회차 조회 | `@Lock(PESSIMISTIC_WRITE)` = `SELECT … FOR UPDATE` |
| `enrollment/domain/Enrollment.java` | 신청 엔티티, 상태 전이 | 상태 CONFIRMED·WAITING·CANCELLED·COMPLETED. 취소 후 재신청은 같은 행을 갱신(D-02) |
| `course/service/CourseService.java` / `CourseAdminService.java` | 과정 조회(읽기 전용) / 관리자 변경 | 조회와 변경을 서비스로 나눔. 회차 수정 뒤 `SessionUpdatedEvent` 발행 |
| `enrollment/service/EmployeeDeactivationService.java` | 사용자 비활성화 조정자 | **트랜잭션 없이** 회차마다 짧은 트랜잭션으로 정리(D-68). 트랜잭션 안에서 부르면 거부 |
| `user/service/AuthService.java`, `LoginAttemptLimiter.java` | 로그인, 시도 횟수 제한 | 계정별 15분 5회, 주소별 15분 30회(D-70) |
| `global/config/SecurityConfig.java` | 인증·권한·CSRF 규칙 전체 | 공개 경로 목록(`PUBLIC_PATHS`), 역할별 경로, 무상태(STATELESS) |
| `global/security/*` | JWT 발급·쿠키·비활성 사용자 즉시 차단 | `JwtTokenProvider`, `AuthCookies`, `ActiveUserJwtAuthenticationConverter` |
| `global/error/ErrorCode.java`, `GlobalExceptionHandler.java` | 오류 코드와 응답 형식 | 모든 오류는 `{code, message, timestamp}`. 접두어 G·A·U·C·E |
| `global/web/WebRootConfig.java` | 프론트 정적 파일 서빙 | `/api` 밖 GET·HEAD는 자동 공개 → `/api` 밖에 API를 만들면 안 된다(D-56) |
| `db/migration/V1~V5__*.sql` | 스키마(Flyway) | 유일 제약 `uk_enrollment_employee_session`, `CHECK (confirmed_count <= capacity)` |

### 2-3. API 한눈에 보기 (모두 `/api/v1` 아래)

| 경로 | 누가 | 요구사항 |
|---|---|---|
| `GET /courses`, `GET /courses/{id}` | 누구나(로그인 없이) | FR-01·02 |
| `POST /courses`, `PUT /courses/{id}`, `POST /courses/{id}/close`, `POST /courses/{id}/sessions`, `PUT /sessions/{id}`, `POST /sessions/{id}/close` | 관리자 | FR-03 |
| `POST /sessions/{id}/enrollments` | 임직원 | FR-04·05 (본문 없음, 신청자는 토큰에서) |
| `POST /sessions/{id}/enrollments/me/cancel` | 임직원 | FR-06 |
| `GET /sessions/{id}/enrollments/me`, `GET /me/enrollments` | 임직원 | FR-05·07 |
| `GET /admin/sessions/{id}/roster`, `POST /admin/sessions/{id}/completions` | 관리자 | FR-08 |
| `GET /admin/users`, `POST /admin/users/{id}/deactivate`, `POST /admin/users/{id}/activate` | 관리자 | D-68·69 |
| `POST /auth/session`, `GET /auth/me`, `POST /auth/logout` (`POST /auth/login`은 Bearer용) | 누구나 / 로그인 사용자 | D-49 |
| `GET /health` | 누구나 | 배포 확인(D-33) |

전체 명세는 local 프로필의 Swagger UI(`http://localhost:8080/swagger-ui.html`).

## 3. 핵심 흐름

### 3-1. 수강 신청 (FR-04·05, NFR-01)

```mermaid
sequenceDiagram
  participant U as 임직원
  participant C as EnrollmentController
  participant S as EnrollmentService
  participant DB as MySQL
  U->>C: POST /sessions/{id}/enrollments
  C->>S: enroll(sessionId, 토큰의 employeeId)
  S->>DB: SELECT 회차 FOR UPDATE (잠금)
  S->>DB: 사용자 FOR SHARE (비활성이면 거절)
  S->>S: 중복 확인 → reserveSeat()
  alt 자리 있음
    S->>DB: enrollment CONFIRMED 저장 + 알림 기록
  else 정원 참
    S->>DB: enrollment WAITING 저장
    S->>DB: 앞선 대기자 수 세기 → 대기 순번
  end
  S-->>U: 상태(+대기 순번)
  Note over S,DB: 커밋 때 잠금 해제. 같은 회차의 다른 신청은 그동안 기다린다
```

**왜 안전한가**: 같은 회차 신청은 회차 행 하나의 잠금으로 줄을 선다. 잠그는 행이 하나라 교착이 없다. 확정 인원은 잠금 안에서만 바뀌고, DB `CHECK`가 마지막 방어선이다. 같은 사람의 중복 신청은 DB 유일 제약이 막는다. `EnrollmentConcurrencyTest`가 확인한다(Testcontainers MySQL, Docker 필요): N2 마지막 1자리에 100명 동시 신청 → 확정 1·대기 99, N3 같은 사람 10번 동시 신청 → 1건만 성공, C1 확정자 10명 동시 취소 → 대기 1~10순위가 승급.

**대기 순번은 저장하지 않는다**: 같은 회차의 WAITING을 `applied_at, id` 순으로 세서 계산한다(D-36). 그래서 앞사람이 취소하면 순번이 자동으로 당겨진다. 이 계산이 정확하려면 회차 잠금 **앞에** 일반 SELECT를 두면 안 된다(MySQL 스냅숏 시점 문제, D-36).

### 3-2. 취소와 자동 승급 (FR-06, D-41·46)

1. 회차 잠금 → 내 신청 찾기 → 취소 기한(회차 시작 전) 확인
2. 확정이던 신청이면 `releaseSeat()` 후 `WaitlistPromoter.fillVacancies(session)`
3. 빈자리만큼 대기자를 순서대로 `promote()` + 승급 알림 기록. 비활성 대기자는 취소하고 다음 사람으로

정원을 늘린 경우도 같은 `fillVacancies`를 탄다: `CourseAdminService`가 회차 수정 뒤 `SessionUpdatedEvent` 발행 → `WaitlistPromotionListener`가 **같은 트랜잭션·같은 잠금 안에서** 승급.
불변식: 대기자가 한 명이라도 있으면 `confirmed_count = capacity`(D-41).

### 3-3. 인증 (D-49·68·70)

- 로그인(`POST /auth/session`) 성공 → JWT를 **HttpOnly 쿠키** `EDUHUB_AT`(스크립트가 못 읽음)에, CSRF 토큰을 `XSRF-TOKEN` 쿠키에 담는다. 쓰기 요청은 `X-XSRF-TOKEN` 헤더로 다시 보낸다(이중 제출).
- 서버는 세션을 저장하지 않는다(STATELESS). 요청마다 쿠키의 JWT를 검증하고, `ActiveUserJwtAuthenticationConverter`가 DB에서 사용자가 활성인지 확인해 비활성화가 즉시 반영된다(D-68).
- 로그인 실패가 많으면 일정 시간 막는다(D-70).
- 역할: `EMPLOYEE`(신청·취소·내 내역), `ADMIN`(과정 관리·명단·수료·사용자 관리). 규칙은 `SecurityConfig` 한 곳.

## 4. 프론트엔드

| 앱·패키지 | 포트 | 역할 | 노출(MF) |
|---|---|---|---|
| `apps/shell` | 3000 | MF 호스트. 로그인·로그아웃, 메뉴, 주소 라우팅, 역할 판단(`RequireRole`) | — |
| `apps/course-mfe` | 3001 | 과정 조회·관리, 회차 명단·수료, 사용자 관리 | `CourseCatalog`, `CourseAdmin`, `UserAdmin` |
| `apps/enrollment-mfe` | 3002 | 과정 찾기·신청·취소, 내 신청 내역 | `CourseSearch`, `MyEnrollments` |
| `packages/common` (`@eduhub/common`) | — | 세션(`SessionProvider`·`useSession`)과 오류 해석(`messageOf` 등) | shared singleton |
| `packages/api-client` | — | `npm run generate:api`로 OpenAPI에서 생성 | — |

**shell 라우트** (`apps/shell/src/App.tsx`): `/courses`(누구나) → `CourseCatalog`, `/enroll`·`/my/enrollments`(임직원), `/admin/courses`·`/admin/users`(관리자). 원격을 못 불러오면 그 화면만 "화면을 불러오지 못했습니다".

**한 화면 안의 구조** (`pages` → `hooks` → `api`):

```
pages/CourseListPage.tsx      화면. 데이터는 훅으로만 받는다
  └─ hooks/useCourses.ts      조회 상태(로딩·오류·데이터)를 감싼 커스텀 훅
       └─ api/courseApi.ts    생성 클라이언트 인스턴스
            └─ @eduhub/api-client (생성 코드)
```

화면이 `api/`를 직접 부르지 않는 것, 앱끼리 소스를 직접 import하지 않는 것은 ESLint가 막는다(D-75). 앱끼리는 MF 원격 이름(`courseMfe/*`, `enrollmentMfe/*`)으로만 잇는다.

## 5. 환경과 배포

| 프로필 | DB | 용도 |
|---|---|---|
| `local`(기본) | H2 메모리, 초기 계정(관리자 1, 임직원 2) | 개발, Swagger UI |
| `dev` | docker compose MySQL 8.4 | 실제 DB로 개발 |
| `staging` | 스테이징 PC MySQL(컨테이너 `eduhub-mysql`) | 배포 확인 |
| `prod` | 미정(후속 과제) | `application-prod.yml`은 사람만 고친다 |

```mermaid
flowchart LR
  PR["PR"] --> CI["CI: backend(spotless·test·커버리지·성능)<br/>frontend(lint·test·build)<br/>secret-scan"]
  CI --> Main["main 병합(squash)"]
  Main --> DB1["deploy-backend<br/>(backend/** 변경)"]
  Main --> DF["deploy-frontend<br/>(frontend/** 변경)"]
  DB1 --> Approve{"staging 승인<br/>(사람)"}
  DF --> Approve
  Approve --> Runner["스테이징 PC 러너가<br/>배포 스크립트 실행·스모크 테스트<br/>실패 시 이전 버전으로 복구"]
```

- 승인 전에 `runner-check`(수동 실행)로 러너·DB를 확인한다(D-71). Docker가 꺼져 있으면 배포가 실패한다(2026-12-10 장애).
- 백엔드는 jar, 프론트는 정적 파일 묶음(`web-<SHA12>`)이고 둘 다 이전 버전을 남겨 `rollback`할 수 있다. 사람이 따라 하는 절차는 `docs/runbook.md`.

## 6. 품질을 지키는 장치

| 장치 | 무엇을 막나 | 위치 |
|---|---|---|
| 동시성 테스트 | 정원 초과, 대기 순번 중복, 비활성화와 신청 경합 | `EnrollmentConcurrencyTest`, `DeactivationConcurrencyTest`, `CourseAdminConcurrencyTest` |
| 커버리지 | 서비스 계층 줄 커버리지 70% 미만이면 CI 실패(NFR-05) | `jacocoTestCoverageVerification` |
| 성능 테스트 | 과정 목록 1만 건 p95 ≤ 300ms, 150 req/s(NFR-02) | `CourseListPerformanceTest`, `./gradlew performanceTest` |
| 아키텍처 테스트 | 의존 방향, 계층, `/api/v1`, 잠금 밖 실행 | `ArchitectureTest`, `frontend/eslint.config.mjs` (D-75) |
| 비밀 정보 스캔 | 커밋 이력의 비밀 값 | CI `secret-scan`(gitleaks) |
| 포맷 | 코드 스타일 | `spotlessCheck`, prettier |

## 7. 설명 연습 질문 (AI 없이 답해 보기)

발표 전에 아래 질문에 이 문서와 코드만 보고 답할 수 있으면 NFR-08을 충족한다. 답이 막히는 곳은 이 문서를 고친다.

1. 100명이 마지막 1자리에 동시에 신청하면 왜 1명만 확정되는가? 어떤 파일의 어느 줄이 그것을 보장하는가?
2. 같은 사람이 같은 회차에 두 번 신청하면 어디서 막히는가? 동시에 두 번이라면?
3. 대기 순번을 DB에 저장하지 않는 이유는? 앞사람이 취소하면 내 순번은 어떻게 바뀌는가?
4. 확정자가 취소했을 때 대기 1순위가 확정되기까지 호출되는 메서드를 순서대로 말해 보라.
5. 관리자가 정원을 늘리면 대기자는 어떻게 승급되는가? `course`가 `enrollment`를 직접 부르지 않는 이유는?
6. 승급을 `@Async`나 커밋 뒤 리스너로 하면 무엇이 깨지는가?
7. 로그인하면 브라우저에 무엇이 저장되는가? JavaScript가 토큰을 읽을 수 없는데 쓰기 요청은 어떻게 위조를 막는가?
8. 관리자가 사용자를 비활성화하면, 그 사용자가 이미 가진 토큰으로 계속 신청할 수 있는가?
9. `/api` 밖에 새 GET 엔드포인트를 만들면 어떤 문제가 생기는가?
10. shell은 course-mfe 화면을 어떻게 불러오는가? course-mfe 개발 서버가 꺼져 있으면?
11. 화면 컴포넌트가 API를 직접 부르면 안 되는 이유와, 그것을 막는 장치는?
12. main에 병합한 코드가 staging에 올라가기까지의 단계와 사람이 개입하는 곳은? 배포가 실패하면?
13. 새 오류를 추가하려면 어떤 파일을 고치는가? 응답 형식은?
14. 새 DB 컬럼이 필요하면 무엇을 추가하는가? 이미 적용된 마이그레이션 파일을 고치면 안 되는 이유는?

## 8. 더 읽을 곳

- 요구사항·결정: `docs/requirements.md` (FR·NFR, D-01~)
- 기능별 설계명세: `docs/design/`, 구현계획: `docs/plans/`
- 운영 절차: `docs/runbook.md`, 장애·훈련 기록: `docs/postmortem/`
- 개발 규칙: `CLAUDE.md`, `backend/CLAUDE.md`, `frontend/CLAUDE.md`
