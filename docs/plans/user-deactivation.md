# 구현계획: 사용자 비활성화

- 설계명세: `docs/design/user-deactivation.md` (2026-12-09 승인, Q1~Q6 제안대로). **계획과 설계가 다르면 설계를 따르고 보고한다**
- 브랜치: `feat/user-deactivation` (main `e47c0fc`에서 시작)
- 상태: **완료** (2026-12-09)
- 공통: 루트·`backend/CLAUDE.md`를 따른다. 명령은 `backend/`에서 실행한다(PowerShell이면 `.\gradlew.bat`). 커밋 전에 `spotlessApply`(D-34). 테스트 메서드 이름은 한글 문장으로 쓴다
- **테스트 실행 충돌 주의**: 서브에이전트는 자기 작업의 완료 명령만 돌린다. 전체 `gradlew test`는 메인이 돌린다(동시에 돌리면 Gradle 결과 파일이 충돌한다)
- 이번 PR은 백엔드만 한다(Q4). 프론트·스키마는 바꾸지 않는다

| 작업 | 담당 | 완료 명령 |
|---|---|---|
| T1 사용자 오류 코드·관리자 목록·재활성화 API | implementer → reviewer | `gradlew test --tests "*AdminUserControllerTest" --tests "*UserAdminServiceTest"`, `spotlessCheck` |
| T2 요청마다 사용자 활성·역할 확인 (토큰 즉시 반영) | implementer → reviewer | `gradlew test --tests "com.eduhub.global.security.*" --tests "*AuthControllerTest"`, `spotlessCheck` |
| T3 비활성화 서비스·API와 신청 정리, `enroll` 사용자 공유 잠금 | implementer → reviewer | `gradlew test --tests "*EmployeeDeactivation*" --tests "*EnrollmentServiceTest" --tests "*InactiveWaitlistIntegrationTest"`, `spotlessCheck` |
| T4 MySQL 동시성 테스트 UC1·UC2 | implementer → reviewer | `gradlew test --tests "*DeactivationConcurrencyTest" --tests "*EnrollmentConcurrencyTest"` (Docker 필요), `spotlessCheck` |
| T5 문서·전체 검사 | 메인 | `gradlew spotlessCheck test jacocoTestCoverageVerification`, 그다음 `critical-reviewer` |

순서: T1 → T2 → T3 → T4 → T5. T3은 T1의 오류 코드와 저장소 메서드를 쓴다.

## T1. 오류 코드, 관리자 사용자 목록·재활성화

| 파일 | 변경 |
|---|---|
| `global/error/ErrorCode.java` | `// 사용자` 묶음을 추가한다: `USER_NOT_FOUND(NOT_FOUND, "U001", "사용자를 찾을 수 없습니다.")`, `SELF_DEACTIVATION(CONFLICT, "U002", "자기 계정은 비활성화할 수 없습니다.")` |
| `user/domain/User.java` | `activate()`를 추가한다(`active = true`) |
| `user/repository/UserRepository.java` | `JpaSpecificationExecutor<User>`를 추가한다. 다음 두 메서드는 T3이 쓴다: `@Lock(PESSIMISTIC_WRITE) @Query("select u from User u where u.id = :id") findByIdForUpdate`, `@Lock(PESSIMISTIC_READ) @Query(같은 식) findByIdForShare` |
| `user/repository/UserSpecifications.java` (신규) | `search(keyword, active)`: 이름 **또는** 이메일 부분 일치, `active`가 null이 아니면 일치. LIKE 이스케이프는 `CourseSpecifications`와 같게 한다(`!`, D-66) |
| `user/dto/AdminUserResponse.java` (신규) | record `{Long id, String email, String name, String role, boolean active, Instant createdAt}`, 정적 메서드 `from(User)` |
| `user/service/UserAdminService.java` (신규) | 클래스에 `@Transactional(readOnly = true)`. `Page<AdminUserResponse> search(keyword, active, pageable)`, `@Transactional AdminUserResponse activate(Long userId)`(없으면 U001, 이미 활성이어도 200) |
| `user/controller/AdminUserController.java` (신규) | `@Tag(name = "AdminUser")`, `@RequestMapping("/api/v1/admin/users")` |

**`AdminUserController` 엔드포인트**
- `GET`: `@RequestParam(required=false) @Size(max=100) String keyword`, `Boolean active`, `@PageableDefault(size = 20, sort = "id", direction = ASC)`. `SORTABLE = Set.of("id", "name", "email")` 밖의 정렬은 `BusinessException(INVALID_INPUT)`(`CourseController`와 같은 방식). 반환은 `PageResponse.from(...)`
- `POST /{userId}/activate`: 재활성화
- 경로는 이미 `/api/v1/admin/**` ADMIN 규칙에 걸리므로 `SecurityConfig`는 바꾸지 않는다

**테스트**
- `UserAdminServiceTest`(Mockito): 재활성화 성공, 없으면 U001
- `AdminUserControllerTest`(`@SpringBootTest` + MockMvc + `@Transactional`, 관리자 토큰은 `/auth/login`으로 받는다), 설계 UD9·UD10 일부:
  - 목록 전체가 3명(`local` 초기 데이터, roster 데이터가 있으면 실제 수로 맞춘다)
  - `keyword`로 이름 검색, 이메일 검색
  - `active=false` 필터
  - `sort=password`는 400 G001
  - 101자 `keyword`는 400 G001
  - EMPLOYEE 토큰은 403 G003
  - 없는 id 재활성화는 404 U001
  - 응답에 `password` 필드가 없다

## T2. 요청마다 사용자 활성·역할 확인

| 파일 | 변경 |
|---|---|
| `global/security/ActiveUserJwtAuthenticationConverter.java` (신규) | `Converter<Jwt, AbstractAuthenticationToken>`. 동작은 아래 목록 |
| `global/config/SecurityConfig.java` | 정적 `jwtAuthenticationConverter()`를 지우고 새 변환기 빈을 주입해 `.jwt(jwt -> jwt.jwtAuthenticationConverter(converter))`로 쓴다 |

**`ActiveUserJwtAuthenticationConverter` 동작**
- `subject`를 Long으로 바꾼다. 숫자가 아니면 `InvalidBearerTokenException`
- `userRepository.findById(id)`로 사용자를 읽는다. 없거나 `!isActive()`면 `InvalidBearerTokenException("inactive")`
- 권한은 `ROLE_` + **DB 역할**로 만든다. 토큰의 `role` 클레임은 쓰지 않는다
- 반환은 `new JwtAuthenticationToken(jwt, authorities, jwt.getSubject())`. `CurrentUser.from(jwt)`는 그대로 동작한다

`InvalidBearerTokenException`은 기존 `unauthorized` 진입점에서 401 G002가 된다. **확인할 것**: 진입점이 이 예외를 G002로 쓰는지 테스트로 고정한다.

**기존 테스트 영향(위험)**
- 위조 토큰을 만드는 테스트(`CookieAuthenticationTest`, `CsrfProtectionTest`)는 `subject("1")` + `role=EMPLOYEE`를 쓴다. 그런데 DB에서 id 1은 **관리자**다. 이제 권한이 DB 역할(ADMIN)로 바뀌므로 EMPLOYEE 전용 경로 기대가 깨질 수 있다
  - 고치는 방법: subject를 local 임직원의 실제 id(`userRepository.findByEmail(employeeEmail)`)로 바꾼다
  - 기대값(상태 코드)은 바꾸지 않는다. 바꿔야 하면 이유를 보고한다

**테스트** (`global/security/ActiveUserJwtAuthenticationConverterTest` 단위 + 통합)
- 활성 사용자는 DB 역할 권한
- 없는 사용자, 비활성 사용자, 숫자가 아닌 subject는 예외
- 통합 UD7: `/auth/session`으로 받은 쿠키, `/auth/login`으로 받은 Bearer 토큰 모두, 그 사용자를 비활성화(`User.deactivate()` + `flush`)한 뒤 `/api/v1/me/enrollments`를 부르면 401 G002
- 통합 UD8: 임직원 id로 `role=ADMIN` 토큰을 위조(같은 키의 `JwtEncoder`)하면 `/api/v1/admin/users`가 403 G003

## T3. 비활성화 서비스·API와 신청 정리

| 파일 | 변경 |
|---|---|
| `enrollment/repository/EnrollmentRepository.java` | `@Query("select distinct e.session.id from Enrollment e where e.employee.id = :employeeId and e.status in :statuses order by e.session.id") List<Long> findSessionIdsByEmployeeIdAndStatusIn(...)` |
| `enrollment/service/DeactivationSteps.java` (신규, `@Component`) | `@Transactional void markInactive(Long adminId, Long userId)`, `@Transactional(propagation = REQUIRES_NEW) SessionCleanup cleanUpSession(Long sessionId, Long userId)`. 동작은 아래 목록 |
| `enrollment/service/EmployeeDeactivationService.java` (신규) | **클래스 트랜잭션 없음**(트랜잭션을 나누는 조정자라서, Javadoc에 이유를 적는다). 동작은 아래 목록 |
| `enrollment/dto/DeactivationResponse.java` (신규) | `{Long userId, boolean active, int cancelledConfirmed, int cancelledWaiting, int keptStarted}` |
| `enrollment/controller/AdminDeactivationController.java` (신규) | `POST /api/v1/admin/users/{userId}/deactivate` → `deactivate(CurrentUser.from(jwt).employeeId(), userId)`. `@Tag(name = "AdminUser")`로 T1과 같은 문서 묶음에 넣는다. user 패키지가 enrollment를 참조하지 않게 enrollment에 둔다 |
| `enrollment/service/EnrollmentService.enroll` | 사용자 조회를 `userRepository.findById` → `findByIdForShare`로 바꾼다. 위치(회차 잠금 직후)는 그대로. 이유 주석은 설계 4-2 |

**`DeactivationSteps.markInactive(adminId, userId)`**
- `adminId.equals(userId)`면 U002
- `findByIdForUpdate`로 읽고 없으면 U001
- `deactivate()`

**`DeactivationSteps.cleanUpSession(sessionId, userId)`** (첫 쿼리는 반드시 회차 잠금이다. 앞에 일반 SELECT를 두지 않는다, D-36)
1. `courseSessionRepository.findByIdForUpdate(sessionId)`
2. `enrollmentRepository.findBySessionIdAndEmployeeId(sessionId, userId)`
3. 상태에 따라 처리한다
   - `CONFIRMED`·`WAITING`이 아니면 `NONE`
   - 회차가 `CLOSED`이거나 `!now.isBefore(startsAt)`(`Clock` 주입)면 `KEPT`
   - `CONFIRMED`면 `cancel()` → `session.releaseSeat()` → `waitlistPromoter.fillVacancies(session)` → `CANCELLED_CONFIRMED`
   - `WAITING`이면 `cancel()` → `CANCELLED_WAITING`
4. `saveAndFlush`

결과는 enum `SessionCleanup`으로 돌려준다. `checkCancellable`의 예외를 쓰지 말고 같은 조건을 직접 본다. 예외가 나면 트랜잭션이 롤백되기 때문이다.

**`EmployeeDeactivationService.deactivate(adminId, userId)`**
1. `steps.markInactive(adminId, userId)`를 부른다. 이 호출이 커밋된다
2. 후보 회차 ID를 조회한다(`CONFIRMED`·`WAITING`)
3. 회차마다 `steps.cleanUpSession`을 부르고 결과를 센다
4. INFO 로그를 쓴다: `userId`·건수만
5. `DeactivationResponse`를 돌려준다

- 호출은 반드시 **다른 빈**(`DeactivationSteps`)을 거친다. 자기 호출은 프록시를 거치지 않아 트랜잭션이 걸리지 않는다
- `fillVacancies`는 `MANDATORY`이므로 `cleanUpSession`의 트랜잭션 안에서 부른다

**테스트**
- `EmployeeDeactivationServiceTest`·`DeactivationStepsTest`(Mockito): 설계 UD1~UD5
  - `cleanUpSession`의 네 결과(확정 취소 시 `releaseSeat`·`fillVacancies` 호출 확인, 대기 취소 시 미호출)
  - 시작한 회차, `CLOSED` 회차, 이미 `CANCELLED`·`COMPLETED`
  - 자기 자신 U002, 없는 사용자 U001
  - 조정자가 회차마다 `cleanUpSession`을 부르고 건수를 합산하는지
- `EmployeeDeactivationIntegrationTest`(`@SpringBootTest`, H2) UD6: 비활성화 뒤 `flush`·`clear` + JDBC로 실제 DB 상태를 확인한다(`InactiveWaitlistIntegrationTest` 방식)
  - 준비: 정원 1 회차(미래)에 대상 확정 + 다른 임직원 대기, 시작한 회차에 대상 확정
  - 기대: 미래 회차는 대상 `CANCELLED`, 대기자 `CONFIRMED`, `confirmed_count` 1 유지, 승급 알림 1건, 대상 알림 0건. 시작한 회차는 그대로. 응답 `1/0/1`
  - **주의**: 조정자는 트랜잭션을 나누므로 `@Transactional` 테스트 롤백에 기대지 말고, 데이터를 직접 만들고 지운다(`InactiveWaitlistIntegrationTest`·`WaitlistPromotionIntegrationTest`의 정리 방식을 따른다)
- API 통합(MockMvc): 200 응답 형식, 자기 자신 409 U002, 없는 사용자 404 U001, EMPLOYEE 403. 비활성화 뒤 그 사용자의 로그인은 401 A001
- `EnrollmentServiceTest`: `findById` 스텁을 `findByIdForShare`로 바꾼다(기대값은 그대로)

## T4. MySQL 동시성 테스트

| 파일 | 변경 |
|---|---|
| `src/test/java/com/eduhub/enrollment/DeactivationConcurrencyTest.java` (신규) | `EnrollmentConcurrencyTest`와 같은 Testcontainers MySQL 8.4 구성과 정리 방식. 시작은 `CountDownLatch`로 맞추고, 각 시나리오를 여러 번(예: 20회) 반복한다 |

- **UC1**: 정원 3 회차에 임직원 6명이 동시에 신청하고, 같은 순간 그중 대상 1명을 비활성화한다
  - 그 사람의 `CONFIRMED`·`WAITING` 행이 0개
  - `confirmed_count`가 실제 `CONFIRMED` 행 수와 같고 정원 이하
  - 대상의 신청이 성공했다면 이후 정리됐어야 한다
- **UC2**: 정원 1 회차에서 확정자 A가 취소하고, 동시에 대기 1순위 B를 비활성화한다
  - B가 `CONFIRMED`인 결과가 없다
  - 대기 2순위 C가 있으면 C가 `CONFIRMED`
  - `confirmed_count`가 실제 확정 행 수와 같다
- 교착(`CannotAcquireLockException`·`DeadlockLoserDataAccessException`)이 한 번이라도 나면 실패로 본다. 설계상 순환이 없어야 한다
- 회귀: `EnrollmentConcurrencyTest` 전체(N·C·P·G)가 통과해야 한다(`enroll`의 FOR SHARE 영향)

## T5. 문서와 전체 검사 (메인)

- `docs/requirements.md`: 다음을 반영한다
  - D-68 추가: 규칙, API, 트랜잭션 분리, 동시성 처리, 토큰 반영, 검증 결과
  - D-46 범위 밖 Q2·Q3을 "D-68로 해결"로 고친다
  - D-66 미결 중 토큰 반영은 해결, 로그인 제한은 남김으로 고친다
- `backend/CLAUDE.md`: 다음을 반영한다
  - 인증 절: 요청마다 DB 확인, 권한은 DB 역할
  - 오류 접두어 `U`
  - `enroll`의 사용자 FOR SHARE 전제
  - 비활성화의 트랜잭션 분리(조정자는 클래스 트랜잭션 없음)
- 루트 `CLAUDE.md` 진행 상태: NFR-03(D-66)·동시 부하(D-67)·사용자 비활성화(D-68, 화면은 후속)
- 설계명세의 상태를 완료로 바꾸고 결과를 적는다
- 전체 검사 → `critical-reviewer`(설계명세 + 전체 diff + 1차 검토 결과) → 커밋·PR

## 위험 영역

1. **트랜잭션 경계**: 조정자에 `@Transactional`을 달거나 자기 호출하면 T1과 회차 정리가 한 트랜잭션이 되어, 설계의 FOR SHARE 경쟁 처리와 부분 실패 재시도가 깨진다
2. **D-36 스냅숏 전제**: `cleanUpSession`과 `enroll`에서 회차 잠금 앞에 일반 SELECT를 두지 않는다
3. **기존 토큰 위조 테스트**: id 1이 관리자라서 생기는 권한 변화(T2). 기대값을 바꾸지 말고 subject를 바꾼다
4. **H2와 MySQL의 잠금 차이**: `PESSIMISTIC_READ`가 H2에서는 다르게 번역될 수 있다. 동시성 검증은 T4(MySQL)로만 판단한다
5. **커버리지**: 새 서비스 계층(`user.service`, `enrollment.service`)이 70% 기준에 들어간다
