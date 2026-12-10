# backend

Spring Boot 4.1.2 · Java 21 · Gradle Kotlin DSL. 기본 패키지는 `com.eduhub`.

## 테스트 명령 (`backend/`에서)

- 전체: `./gradlew test`
- 포맷: 커밋 전에 `./gradlew spotlessApply` (검사만 `./gradlew spotlessCheck`, D-34)
- 클래스 하나: `./gradlew test --tests "com.eduhub.course.service.CourseAdminServiceTest"`
- 메서드 하나: `./gradlew test --tests "com.eduhub.course.service.CourseAdminServiceTest.메서드명"`
- 서비스: Mockito 단위 테스트. 컨트롤러: `@SpringBootTest` + `@AutoConfigureMockMvc` + `@Transactional`(테스트마다 롤백)
- 컨트롤러 테스트는 `local` 초기 데이터(`LocalDataInitializer`: 과정 3개, 관리자·임직원 계정)에 의존하고, 관리자 API는 `/api/v1/auth/login`으로 받은 실제 토큰을 쓴다
- 성능: `./gradlew performanceTest` (`@Tag("performance")`만 실행, `test`에서는 제외, jacoco 없음). `CourseListPerformanceTest`가 MySQL에 과정 1만 건을 넣고 실제 HTTP로 순차 시나리오마다 p95 ≤ 300ms·SQL ≤ 3개, 동시 시나리오 C1(20명, 0.5초 쉼, D-67)·C2(150 req/s 열린 모델, 응답 시간은 예정 시각부터, D-72)마다 p95 ≤ 300ms·실패율 < 1%를 판정하고 C3 포화(50명, 쉬지 않음)는 기록만 하며 `build/reports/performance/nfr-02.md`를 쓴다. 300ms는 요구사항 값이라 바꾸지 않는다 (NFR-02, D-65). 과정 목록 SQL 수 회귀는 `CourseListQueryCountTest`(H2, `test`에 포함)
- `EnrollmentConcurrencyTest`는 Testcontainers MySQL을 쓰므로 Docker가 실행 중이어야 한다. Docker가 없으면 실패한다(건너뛰지 않음, 설계 Q2)
- `SchemaMappingTest`: H2에서 Flyway를 돌리고 `validate`로 엔티티와 SQL의 일치를 검증한다 (Docker 불필요)
- 테스트 메서드 이름은 한글 문장 (`과정_목록은_로그인_없이_...`)
- `src/test/resources/application.properties`는 로그인 시도 한도를 10000으로 높인다. 공유 테스트 컨텍스트에서 의도된 로그인 실패가 쌓여(MockMvc 주소는 모두 127.0.0.1) 무관한 테스트가 429로 깨지지 않게 하려는 것이다. 제한 자체는 `LoginRateLimitIntegrationTest`가 `@TestPropertySource`로 기본값(5, 30)을 되돌리고 테스트마다 `limiter.clear()`로 검증한다 (D-70)

## 계층 규칙

- 도메인별 패키지 `user`, `course`, `enrollment`, `notification`, 각각 `controller`/`service`/`repository`/`domain`/`dto`(필요한 것만, `notification`은 컨트롤러·DTO 없음). 공통은 `global.config`, `global.security`, `global.error`, `global.common`, `global.init`, `global.health`(`GET /api/v1/health`, 로그인 없이, D-33), `global.web`(프론트 정적 파일 서빙, D-56)
- 정적 파일(D-56): `eduhub.web-root`(빈 값이면 꺼짐, 절대 경로만)가 있으면 `WebRootConfig`가 그 폴더를 `/**`로 서빙한다. 없는 경로는 `api/`·`mfe/` 아래면 404, 마지막 조각에 `.`이 없으면 `index.html`(SPA), 그 밖은 404. 캐시는 `**/assets/**` 실제 파일만 `immutable`, 나머지 `no-cache`. `/api` 밖 GET·HEAD는 `NonApiReadMatcher`로 공개다(`PathPatternRequestMatcher` 기반 — 원문 URI 문자열 비교는 `%61pi` 같은 인코딩으로 우회되므로 쓰지 않는다). `/api` 밖에 엔드포인트를 만들지 않는다(자동으로 공개된다)
- 호출 방향은 controller → service → repository. `enrollment`가 `course`를 참조하므로 `course`는 `enrollment`를 참조하지 않는다. `course`의 변경이 `enrollment`에 영향을 줘야 하면 같은 트랜잭션의 동기 이벤트(`SessionUpdatedEvent`, `@EventListener` + `MANDATORY`)로만 잇는다(D-41). 커밋 뒤 리스너·`@Async`는 잠금 밖에서 실행되므로 쓰지 않는다
- 알림(FR-09, D-42): `enrollment` → `notification` → (`user`, `course` 도메인 읽기). `notification`은 `enrollment`를 참조하지 않는다. 확정·승급하는 쪽이 같은 트랜잭션에서 `NotificationService.record`(전파 `MANDATORY`)를 직접 부른다. 대기자 승급은 `WaitlistPromoter.fillVacancies`(전파 `MANDATORY`)로만 한다. 이 메서드는 취소(FR-06)와 정원 증가(D-41, `WaitlistPromotionListener`)가 함께 쓰고, 승급 알림 기록과 비활성 대기자 취소(D-46)도 맡는다. 새 승급 경로도 회차를 잠근 트랜잭션 안에서 이 메서드를 부른다
- 위 의존 방향·계층 규칙과 `/api/v1` 경로(일반 `@Controller` 포함, `RouterFunction` 금지), 잠금 밖 실행 금지(`@Async`·커밋 뒤 리스너·Executor·`CompletableFuture`·`registerSynchronization`, `@EventListener`는 `MANDATORY`), 컨트롤러·비활성화 조정자의 트랜잭션 금지는 `ArchitectureTest`(ArchUnit, `test`에 포함, D-75)가 검사한다. 예외를 늘리려면 `docs/design/architecture-rules.md`를 먼저 고친다
- 서비스 클래스에 `@Transactional(readOnly = true)`, 쓰기 메서드에만 `@Transactional`. 조회(`CourseService`)와 관리자 변경(`CourseAdminService`)을 나눈다
- 목록 API는 `Pageable`을 받아 `PageResponse.from(page)`로 반환 (기본 10, 최대 100). 예외: 내 신청 내역 `GET /api/v1/me/enrollments`는 SQL 1개 조건 때문에 페이지 없이 전체 목록 (D-43), 회차 명단 `GET /api/v1/admin/sessions/{id}/roster`도 정원 + 대기자로 크기가 제한돼 전체 목록 (D-44)
- 오류는 `BusinessException(ErrorCode.X)`로 던지고, 새 오류는 `ErrorCode`에 추가한다(접두어: 공통 `G`, 인증 `A`, 사용자 `U`, 과정·회차 `C`, 수강 신청 `E`). 클라이언트 오류(405 G005, 415 G006, 파라미터 제약·정렬 속성 400 G001)는 500으로 새지 않게 처리기를 둔다. 과정 목록 정렬은 `CourseController.SORTABLE`에 있는 속성만 (D-66). `GlobalExceptionHandler`와 `SecurityConfig`가 `{code, message, timestamp}`로 응답한다

## JPA 규칙

- 컨트롤러는 엔티티 대신 `dto`를 반환한다. `open-in-view: false`이므로 지연 로딩 연관은 서비스(트랜잭션 안)에서 DTO로 바꾼다
- 연관관계는 `@ManyToOne(fetch = FetchType.LAZY)`, enum은 `@Enumerated(EnumType.STRING)`
- 엔티티: `protected` 기본 생성자, 정적 팩토리 `create(...)`, setter 없음. 상태 규칙(종료된 과정·회차 변경 불가, 시작한 회차 수정 불가, 시각 순서, 정원 ≥ 확정 인원)은 엔티티 메서드가 검사한다. 현재 시각은 엔티티가 읽지 않고 서비스가 주입받은 `Clock`으로 넘긴다. 회차 시작 시각은 현재 이후여야 한다(D-45): 수정은 `CourseSession.update(..., now)`가, 추가는 서비스가 `CourseSession.validateFutureStart`로 검사하고 `create`는 검사하지 않는다(테스트·초기 데이터가 과거 시작 회차를 만들 수 있게)
- 스키마는 Flyway(`src/main/resources/db/migration`)로만 바꾼다. 모든 프로필에서 JPA는 `ddl-auto: validate` (D-20)
- 엔티티를 바꾸면 새 `V{n}__*.sql`을 추가하고 기존 마이그레이션은 고치지 않는다. SQL은 MySQL 8.4와 H2(MySQL 모드) 양쪽에서 실행돼야 한다(`ALTER TABLE`은 문장 하나에 변경 하나)
- `Instant`는 `preferred_instant_jdbc_type: TIMESTAMP`로 `DATETIME(6)`에 매핑된다

## 프로필

- `local`(기본): H2 메모리(MySQL 모드), 계정·`JWT_SECRET` 로컬 기본값 있음
- `dev`: docker-compose MySQL, root 계정(D-13). 루트 `.env`를 직접 읽음 (`MYSQL_*`, `JWT_SECRET`)
- 테스트: 별도 프로필 없이 `local`(H2) + 동시성 테스트는 Testcontainers MySQL. CI(D-51)가 테스트 환경이다
- `staging`·`prod`: 접속 정보·비밀 값은 모두 환경 변수(기본값 없음), Swagger·api-docs 끔, 로그 INFO (D-54). 둘의 설정은 같게 유지한다. `application-prod.yml`은 훅이 Claude의 수정을 막으므로 사람이 고친다

## 도메인과 인증

- `Course`(분류·상태) 1:N `CourseSession`(일정·장소·정원·확정 인원) 1:N `Enrollment`. 수강 신청 단위는 회차 (D-17), (임직원, 회차) 유니크
- 남은 자리 = 정원 − `confirmedCount` (D-21). 신청·취소 로직은 이 값을 함께 바꾼다. 대기 순번은 WAITING 중 `appliedAt` 순서
- 역할은 `EMPLOYEE`, `ADMIN` (D-14). `POST /api/v1/auth/login`이 HS256 JWT(`role` 클레임)를 발급하고 리소스 서버가 검증한다
- 인증된 요청마다 `ActiveUserJwtAuthenticationConverter`가 사용자를 PK로 읽어 없거나 비활성이면 401 G002, 권한은 토큰 `role`이 아니라 **DB 역할**이다(D-68). 위조 토큰 테스트의 subject는 그 역할의 실제 사용자 id를 쓴다
- 로그인 시도 제한(D-70): `AuthService.authenticate`는 사용자 조회(항상) → `LoginAttemptLimiter.accountKey(사용자 id, 입력 이메일)`(찾으면 `u:<id>`, 없으면 `e:<소문자·trim>`)로 `acquire(accountKey, ip)`(BCrypt 전에 시도를 미리 셈, 잠겨 있으면 429 A003 + `Retry-After`) → 비교 → 완전히 성공한 경로에서만 `recordSuccess(attempt)`. 계정 키를 이메일 문자열로 바꾸지 않는다: DB 콜레이션(`utf8mb4_0900_ai_ci`)이 악센트·전각을 같게 보므로 표기 변형으로 한도를 우회한다. 같은 이유로 로그인 `email`은 출력 가능한 ASCII만 받는다(`LoginRequest` `@Pattern`): 계정 유무에 따라 변형이 한 키로 모이는지가 달라져 잠김 여부로 계정 존재가 드러나는 것을 막는다. 클라이언트 주소는 `request.getRemoteAddr()`만 쓰고 `X-Forwarded-For`는 읽지 않는다(앞단 프록시 없음, 읽으면 위조로 우회됨). 기록은 메모리(서버 1대 전제)
- 사용자 비활성화(D-68): 조정자 `EmployeeDeactivationService`는 클래스 트랜잭션이 없다(사용자 커밋 → 회차마다 `DeactivationSteps.cleanUpSession` `REQUIRES_NEW`). 다른 빈을 거쳐 부르고 조정자에 `@Transactional`을 달지 않는다. `enroll`은 회차 잠금 뒤 사용자를 `findByIdForShare`(FOR SHARE)로 읽는다 — 비활성화와의 경쟁을 닫는 전제다(`DeactivationConcurrencyTest`)
- 신청자·사용자 ID는 요청 파라미터로 받지 않고 컨트롤러에서 `CurrentUser.from(jwt).employeeId()`(`global.security`)로만 꺼낸다 (NFR-03, D-43)
- `SecurityConfig`: API는 `/api/v1` 아래 (D-24). 로그인·Swagger·`GET /api/v1/courses/**` 공개 (D-22), 그 밖의 `/api/v1/courses/**`·`/api/v1/sessions/**`는 ADMIN, 관리자 전용 API는 `/api/v1/admin/**` 아래에 두고 ADMIN만 (D-44), 나머지는 인증 필요. 비밀번호는 BCrypt로만 저장
- 쿠키 세션(D-49): `POST /api/v1/auth/session`(본문 없이 `EDUHUB_AT` HttpOnly 쿠키 + `XSRF-TOKEN`), `GET /api/v1/auth/me`, `POST /api/v1/auth/logout`. 쿠키 이름·속성은 `global.security.AuthCookies` 한 곳, `Secure`는 `eduhub.auth.cookie-secure`(기본 true, local·dev false). 기존 `/auth/login` + Bearer 헤더도 그대로 쓴다
- 토큰 읽기(`HeaderOrCookieBearerTokenResolver`): `Authorization: Bearer` 헤더 우선, 없으면(Bearer 아닌 스킴 포함) 쿠키. 공개 경로에서는 쿠키를 읽지 않는다. 공개 경로는 `SecurityConfig.PUBLIC_PATHS` 하나를 `permitAll`과 resolver가 같이 쓰므로, 공개 API를 추가할 때 이 배열에 넣는다
- CSRF: 안전 메서드가 아니고 `Authorization: Bearer` 헤더가 없고 `EDUHUB_AT` 쿠키가 있는 요청에만 `X-XSRF-TOKEN`을 요구(`CookieAuthCsrfMatcher`, auth 로그인·세션·로그아웃 제외). 실패는 403 A002. 리소스 서버가 토큰 읽히는 요청을 CSRF에서 자동 제외하므로 `CsrfFilter` 매처를 `ObjectPostProcessor`로 덮어쓴다 — Spring Security를 올리면 `CsrfProtectionTest`를 꼭 확인한다. 덮어쓰므로 `ignoringRequestMatchers`는 무시되니 제외 경로는 `CSRF_EXEMPT_PATHS`에만 넣는다. "Bearer 헤더가 있는가"는 resolver와 매처가 같은 메서드로 판단한다(둘이 어긋나면 CSRF 우회)
- 무상태에서 `CsrfAuthenticationStrategy`가 인증된 요청마다 XSRF 쿠키를 지우므로 `SecurityConfig`에서 `NullAuthenticatedSessionStrategy`로 끈다. 쿠키 기반 쓰기 테스트는 `CookieJar`처럼 응답 Set-Cookie를 반영해 이어서 검증한다(`CsrfTokenPersistenceTest`)
- 쿠키를 쓰는 MockMvc 쓰기 테스트는 `XSRF-TOKEN` 쿠키와 같은 값의 `X-XSRF-TOKEN` 헤더를 함께 보낸다. Bearer 헤더 테스트는 CSRF가 필요 없다

## OpenAPI 규칙

- springdoc 3.2.0. 문서 정보와 bearer 보안 스킴은 `global.config.OpenApiConfig`
- 컨트롤러에는 `@Tag`, 메서드에는 `@Operation(summary = …)`
- `prod`에서는 api-docs와 Swagger UI를 끈다 (D-07)
