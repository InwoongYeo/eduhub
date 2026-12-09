# 구현계획: 로그인 시도 횟수 제한

- 설계명세: `docs/design/login-rate-limit.md` (2026-12-09 승인, Q1~Q5 제안대로). **계획과 설계가 다르면 설계를 따르고 보고한다**
- 브랜치: `feat/login-rate-limit` (main `01d2652`에서 시작)
- 상태: **완료** (2026-12-09). limiter API는 구현 중 `acquire(email, ip)`·`recordSuccess(email, ip)`로 바뀌었다(설계명세 3장·D-70). 아래 T1·T2 본문의 `checkAllowed`·`recordFailure`는 처음 계획의 이름이다
- 공통: 루트·`backend/CLAUDE.md`를 따른다. 명령은 `backend/`에서 실행한다(PowerShell이면 `.\gradlew.bat`). 커밋 전에 `spotlessApply`(D-34). 테스트 메서드 이름은 한글 문장으로 쓴다
- **테스트 실행 충돌 주의**: 서브에이전트는 자기 작업의 완료 명령만 돌린다. 전체 `gradlew test`는 메인이 돌린다(동시에 돌리면 Gradle 결과 파일이 충돌한다)
- 이번 PR은 백엔드와 문서만 바꾼다. 프론트는 바꾸지 않고 브라우저로 확인만 한다. DB 스키마는 바꾸지 않는다(메모리 저장, Q2)

| 작업 | 담당 | 완료 명령 |
|---|---|---|
| T1 limiter·설정·오류 코드·`Retry-After` | implementer → reviewer | `gradlew test --tests "*LoginAttemptLimiterTest" --tests "*GlobalExceptionHandler*"`, `spotlessCheck` |
| T2 로그인 흐름 연결·OpenAPI·통합 테스트 | implementer → reviewer | `gradlew test --tests "*AuthServiceTest" --tests "*AuthControllerTest" --tests "*LoginRateLimitIntegrationTest"`, `spotlessCheck` |
| T3 문서·전체 검사·브라우저 확인 | 메인 | `gradlew spotlessCheck test jacocoTestCoverageVerification`, 브라우저 확인, 그다음 `critical-reviewer` |

순서: T1 → T2 → T3. T2는 T1의 limiter와 예외를 쓴다.

## T1. limiter, 설정, 오류 코드, `Retry-After`

| 파일 | 변경 |
|---|---|
| `global/error/ErrorCode.java` | 인증 묶음에 `TOO_MANY_LOGIN_ATTEMPTS(TOO_MANY_REQUESTS, "A003", "로그인 시도가 너무 많습니다. 잠시 뒤 다시 시도해 주세요.")` |
| `global/error/LoginRateLimitedException.java` (신규) | `BusinessException`을 상속하고 `long retryAfterSeconds`를 담는다(코드는 A003 고정). 최소 1초 |
| `global/error/GlobalExceptionHandler.java` | `@ExceptionHandler(LoginRateLimitedException.class)`: 기존 `toResponse(A003)` 본문에 `Retry-After: <초>` 헤더를 더한다. 더 구체적인 타입이라 `BusinessException` 처리보다 먼저 잡힌다 |
| `user/service/LoginLimitProperties.java` (신규) | `@ConfigurationProperties("eduhub.auth.login-limit")` record `{int emailMaxFailures=5, int ipMaxFailures=30, Duration window=15m, int maxKeys=10000}`(`@DefaultValue`). 기존 `AuthCookieProperties`(`eduhub.auth`)와 키가 겹치지 않는지 확인한다 |
| `main/resources/application.yml` | `eduhub.auth.login-limit` 네 값을 주석과 함께 적는다(비밀 값 아님) |
| `user/service/LoginAttemptLimiter.java` (신규 `@Component`) | 아래 동작. `Clock`은 기존 빈을 주입받는다 |

**`LoginAttemptLimiter` 동작**
- 키 두 종류: `"e:" + 정규화한 이메일`(소문자, 앞뒤 공백 제거, null이면 빈 문자열), `"ip:" + 주소`. 한 맵에 두거나 두 맵에 나눠도 되지만 키 한도는 **합계** 10,000개로 본다
- 값은 불변 record `{int failures, Instant windowStart, Instant lockedUntil}`. 갱신은 `ConcurrentHashMap.compute`로만 한다(읽고-쓰기 경쟁 없음)
- `recordFailure(email, ip)`: 키마다 `compute`
  - 기록이 없거나 `windowStart + window`가 지났으면 `{1, now, null}`로 새로 시작
  - 아니면 `failures + 1`. 한도에 닿으면 `lockedUntil = now + window`(마지막 실패로부터 15분). 그 순간에만 WARN 로그 한 줄(이메일은 앞 두 글자 + `***` + `@도메인`, 주소는 그대로)
  - 기록 뒤 키 수가 `maxKeys`를 넘으면 정리한다: 만료 키(창도 잠금도 끝난 것) 먼저, 그래도 넘으면 `windowStart`가 가장 오래된 키부터. 정리는 기록 경로에서만 한다(스케줄러 없음)
- `checkAllowed(email, ip)`: 두 키 중 `lockedUntil`이 `now`보다 뒤인 것이 있으면 `LoginRateLimitedException(남은 초 올림, 둘 중 큰 값)`. 아무것도 기록하지 않는다
- `recordSuccess(email)`: 이메일 키만 지운다. 주소 키는 그대로 둔다
- 잠금이 끝난 뒤 첫 실패는 새 창으로 센다(1회부터)

**테스트** `LoginAttemptLimiterTest`(단위, 움직일 수 있는 `Clock`과 작은 설정값으로 직접 생성)
- L1:
  - 이메일 5회 실패 뒤 `checkAllowed`가 A003을 던진다. 남은 초는 900
  - 10분 뒤에는 300초 남는다. 15분 뒤에는 허용된다
  - 4회 실패 뒤 성공하면 기록이 지워져 다시 5회까지 허용된다
  - `" Admin@EduHub.local "`와 `"admin@eduhub.local"`은 같은 키다
  - 창(15분)이 지난 뒤의 실패는 1회부터 센다
- L2:
  - 서로 다른 이메일 30개로 같은 주소에서 실패하면 그 주소가 거부된다(다른 주소는 허용)
  - 성공해도 주소 기록은 남는다
- L3:
  - `maxKeys`를 작게(예: 4) 두고 만료 키가 먼저 지워지는지, 만료 키가 없으면 가장 오래된 키가 지워지는지 확인한다
  - 스레드 여러 개가 같은 이메일로 `recordFailure` 100회를 동시에 부른 뒤(`CountDownLatch`로 시작을 맞춘다) 횟수가 정확한지 확인한다(`emailMaxFailures`를 크게 두고 패키지 접근 조회 메서드로 확인)
- `GlobalExceptionHandler`: A003 응답이 429이고 `Retry-After` 헤더와 본문 코드가 맞는지(기존 핸들러 테스트가 있으면 거기에, 없으면 limiter를 부르는 작은 통합으로 T2에서 확인해도 된다. 어느 쪽인지 보고한다)

## T2. 로그인 흐름 연결, OpenAPI, 통합 테스트

| 파일 | 변경 |
|---|---|
| `user/service/AuthService.java` | `authenticate(LoginRequest, String clientIp)`. 맨 앞에서 `limiter.checkAllowed`(사용자 조회·BCrypt 전에). 기존 비교가 실패하면 `recordFailure` 후 A001, 성공하면 `recordSuccess`. `login`·`loginSession`도 주소를 받는다. 비교 로직과 타이밍 균등화(D-66)는 그대로 둔다 |
| `user/controller/AuthController.java` | 두 엔드포인트가 `HttpServletRequest`를 받아 `getRemoteAddr()`를 넘긴다. `X-Forwarded-For`는 읽지 않는다(프록시 없음, 설계 1장. 읽으면 위조로 우회된다) |
| 같은 파일 OpenAPI | 두 엔드포인트에 `@ApiResponse(responseCode = "429", description = "로그인 시도 제한(A003), Retry-After 헤더")`를 더한다. 기존 응답 설명 방식이 있으면 따른다 |
| `src/test/resources/application.properties` (신규) | `eduhub.auth.login-limit.email-max-failures`·`ip-max-failures`를 크게(예: 10000) 둔다. 이유 주석: 테스트 컨텍스트가 공유되고 MockMvc 주소가 모두 127.0.0.1이라, 여러 테스트의 의도된 실패가 쌓이면 무관한 테스트가 429로 깨진다. **확인할 것**: main의 `application.yml`과 함께 읽히고 이 값만 덮어쓰는지(다른 설정이 사라지지 않는지) |

**테스트**
- L4 `AuthServiceTest`(Mockito, limiter는 목):
  - 거부 중이면 `userRepository`·`passwordEncoder`를 부르지 않는다
  - 비밀번호가 틀리면 `recordFailure(email, ip)` 후 A001
  - 없는 이메일도 `recordFailure`
  - 비활성 계정 실패도 `recordFailure`
  - 성공하면 `recordSuccess`
  - 기존 테스트는 새 시그니처에 맞춰 고치고 기대값은 바꾸지 않는다
- L5 `LoginRateLimitIntegrationTest`(`@SpringBootTest` + MockMvc). `@TestPropertySource`로 한도를 기본값(5, 30)으로 되돌린다. 테스트마다 limiter가 깨끗해야 하므로 `@DirtiesContext`를 쓰지 말고 테스트 지원 수단을 하나 정해 보고한다(예: limiter의 패키지 밖 `clear()`를 테스트에서만 부른다. 운영 코드에서 부르지 않는다고 Javadoc에 적는다)
  - `/auth/session`에 틀린 비밀번호 5회 → 401 A001 다섯 번. 6번째는 맞는 비밀번호여도 429 A003, `Retry-After` 900 근처
  - `/auth/session`에서 4회 틀린 뒤 `/auth/login`에서 1회 더 틀리면 잠긴다(같은 카운터)
  - 다른 이메일은 영향 없이 로그인된다
  - 주소 한도: `with(request -> request.setRemoteAddr(...))`로 주소를 바꿔, 한 주소에서 서로 다른 이메일 30회 실패 → 31번째 429, 다른 주소는 정상
  - 거부된 요청은 세지 않는다: 잠긴 동안 여러 번 시도해도 `Retry-After`가 늘지 않는다(시계를 움직일 수 없으면 단위 테스트 L1로 대신하고 보고한다)
- L6: 기존 인증 테스트(`AuthControllerTest`, 쿠키·CSRF 테스트)가 그대로 통과한다

## T3. 문서, 전체 검사, 브라우저 확인 (메인)

- `docs/requirements.md`에 다음을 반영한다
  - D-70 추가: 규칙(5회·30회·15분, 실패만 계산, 잠금 중 429 A003 + `Retry-After`), 메모리 저장과 그 한계, 여러 대가 되면 DB로 옮기는 후속
  - D-66 미결 중 로그인 제한을 "D-70으로 해결"로 고친다. D-68 후속 Q5도 같이 고친다
- `backend/CLAUDE.md`
  - 인증 절에 로그인 제한과 클라이언트 주소 출처(`getRemoteAddr`)를 적는다
  - 테스트 절에 `src/test/resources/application.properties`가 한도를 높여 둔 이유를 적는다
- 루트 `CLAUDE.md` 진행 상태: 로그인 시도 제한(D-70)을 완료로 옮기고 남은 후속에서 뺀다
- 설계명세와 이 계획의 상태를 완료로 바꾼다
- 전체 검사를 돌린다
- 브라우저 확인(dev 백엔드, 런치 설정 `backend`)
  - shell 로그인 화면에서 6번째 시도에 A003 메시지가 보이는지
  - `Retry-After` 헤더가 붙는지(네트워크 요청)
  - 15분을 기다리지 않도록, 확인에 쓴 이메일은 존재하지 않는 주소로 한다. 실제 계정을 잠그지 않는다. 주소 한도(30회)는 브라우저로 확인하지 않는다(내 PC 주소가 15분 잠긴다)
- `critical-reviewer`(설계명세 + 전체 diff + 1차 검토 결과) → 커밋·PR

## 위험 영역

1. **공유 테스트 컨텍스트의 누적 실패**: 의도된 실패가 쌓여 무관한 테스트가 429로 깨질 수 있다. 테스트 설정으로 한도를 높이고, 제한 자체는 L5에서 기본값으로 검증한다
2. **주소 출처 위조**: `X-Forwarded-For`를 믿으면 주소 한도를 우회할 수 있다. 프록시를 두게 되면 그때 신뢰 프록시 설정과 함께 바꾼다
3. **계정 존재 노출**: 없는 이메일도 똑같이 세고, 잠금 확인을 사용자 조회보다 앞에 둔다. 잠김 응답의 시간이 짧아지는 것은 모든 이메일에 같으므로 존재를 드러내지 않는다
4. **경쟁 조건**: 횟수 갱신은 `compute` 안에서만 한다. `get` 뒤 `put` 같은 두 단계 갱신을 쓰지 않는다
5. **메모리 상한**: 없는 이메일을 무작위로 넣으면 키가 계속 늘어난다. 한도(10,000)와 정리 규칙을 L3로 고정한다
6. **커버리지**: `user.service`의 새 클래스가 70% 기준에 들어간다
