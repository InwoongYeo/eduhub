# 설계명세: 회차 명단 조회와 수료 처리 (FR-08)

- 상태: **완료** (2026-11-27 승인, 2026-11-30 구현. 결정 D-44. 명단 쿼리는 JPQL 그대로(네이티브 전환 없음), 명단 SQL 2개·수료 SQL 2 SELECT + N UPDATE를 Hibernate 통계로 고정. 동시 수료는 MySQL 테스트 P1로 고정(잠금 제거 시 5회 모두 실패). 테스트 시각은 가변 Clock 대신 과거 시작 회차로 준비(7장). 마이그레이션 없음. 계획 밖 변경: OpenAPI의 `minItems`를 맞추려고 `CompletionRequest`를 `@Size(min = 1, max = 200)`로)
- 구현계획: `docs/plans/fr-08.md`
- 브랜치: `feature/fr-08-roster-completion` (main f612544에서 시작)
- 관련: FR-08, NFR-01(동시성), NFR-02(N+1 없음), NFR-03(로그에 개인정보 없음), NFR-04(OpenAPI), D-14(역할), D-22·D-24(경로·인증), D-35(잠금 순서), D-36(대기 순번 정의·스냅숏 전제), D-43(페이지 없는 목록 예외의 선례)

## 1. 범위

| 포함 | 제외 |
|---|---|
| 관리자의 회차 명단 조회(회차 정보 + 확정·수료자 + 대기자와 대기 순번) | 화면(관리자 MFE, 6장) |
| 관리자의 일괄 수료 처리(CONFIRMED → COMPLETED), 사람별 성공·실패 결과 | 알림(FR-09). 수료 알림은 기록하지 않는다 |
| `/api/v1/admin/**` 관리자 경로 규칙 | 수료 취소(COMPLETED → CONFIRMED), 수료 일시 저장(스키마 변경 없음) |
| | 사번 컬럼 추가 |

## 2. 결정 (2026-11-27 개발자 선택, 계획 단계 Q1~Q6 제안대로)

| # | 내용 |
|---|---|
| Q1 | 경로는 D-24에 맞춰 **`/api/v1/admin/`** 아래. `SecurityConfig`에 `/api/v1/admin/**` → `ADMIN` 규칙을 추가하고, 앞으로 관리자 전용 API는 이 아래에 둔다. 요청에 있던 `/api/admin/**`(Step 9-1 규칙)은 이 프로젝트에 없으므로 쓰지 않는다 |
| Q2 | 사번 컬럼이 없으므로 **사원 ID(`users.id`)를 사번으로** 쓴다. 명단에 `employeeId`·`name`·`email`을 넣는다 |
| Q3 | **종료(CLOSED)된 회차도 수료 처리할 수 있다.** 시각 조건은 **회차 시작 시각** 이후(요청대로). 회차 종료는 운영을 마친 뒤의 정리이므로 수료를 막지 않는다. D-03의 "종료된 회차는 수정할 수 없다"는 회차 자체(일정·정원)의 변경이고 신청 상태 변경은 아니다 |
| Q4 | 수료해도 **`confirmedCount`는 그대로**. 수료자는 그 회차의 자리를 쓴 사람이다. 시작 이후에는 신청·취소가 막혀(E003, E006) 남은 자리 계산에 영향이 없다 |
| Q5 | 수료 처리는 **회차 행을 `PESSIMISTIC_WRITE`로 먼저 잠근다**(`findByIdForUpdate`). 수량은 바꾸지 않지만 두 관리자가 같은 사람을 동시에 처리할 때 한쪽만 `completed`로 보고되게 하고, 정원 수정 등 회차 단위 관리 작업과 직렬화한다 |
| Q6 | 명단은 **페이지 없이 전체**(크기는 정원 + 대기자 수로 제한, D-43과 같은 예외). `employeeIds`는 **1~200개**, 넘거나 비면 400. 같은 ID가 여러 번 오면 한 번만 처리한다 |

## 3. API

공통: Bearer JWT, `ROLE_ADMIN`. 임직원 토큰은 403(G003), 토큰 없음·만료는 401(G002). 컨트롤러 `AdminEnrollmentController`, `@Tag(name = "Admin Enrollment")`.

### 3-1. `GET /api/v1/admin/sessions/{sessionId}/roster`

응답 200 `RosterResponse`

| 필드 | 타입 | 설명 |
|---|---|---|
| `sessionId` | long | 회차 ID |
| `courseTitle` | string | 과정 제목 |
| `sessionNo` | int | 회차 번호 |
| `startsAt` / `endsAt` | date-time (LocalDateTime) | 회차 시작·종료 일시 |
| `location` | string | 장소 |
| `sessionStatus` | enum | 회차 상태(OPEN·CLOSED) |
| `capacity` | int | 정원 |
| `confirmedCount` | int | 확정 인원(수료자 포함, D-21의 값 그대로) |
| `confirmed` | `RosterEntry[]` | `CONFIRMED`·`COMPLETED` 신청. 신청순(`applied_at` 오름차순, 같으면 `id`) |
| `waiting` | `RosterEntry[]` | `WAITING` 신청. 대기 순번순(= 신청순) |

`RosterEntry`

| 필드 | 타입 | 설명 |
|---|---|---|
| `enrollmentId` | long | 신청 ID |
| `employeeId` | long | 사원 ID(사번으로 사용, Q2) |
| `name` | string | 이름 |
| `email` | string | 이메일 |
| `status` | enum | `CONFIRMED`·`COMPLETED`·`WAITING` |
| `appliedAt` | date-time (Instant) | 신청 일시(재신청이면 마지막 신청 시각) |
| `waitingNo` | integer, nullable | `WAITING`일 때만 대기 순번(1부터), 그 밖은 `null` |

- `CANCELLED`는 명단에 넣지 않는다.
- 모든 필드는 `@Schema(requiredMode = REQUIRED)`. `waitingNo`는 `nullable = true`(D-43과 같은 처리).

| 상태 | 코드 | 경우 |
|---|---|---|
| 401 | G002 | 토큰 없음·만료 |
| 403 | G003 | 임직원 토큰 |
| 404 | C002 | 회차 없음 |

### 3-2. `POST /api/v1/admin/sessions/{sessionId}/completions`

요청 `CompletionRequest`

```json
{ "employeeIds": [12, 15, 21] }
```

- `@NotEmpty @Size(min = 1, max = 200) List<@NotNull @Positive Long> employeeIds` (`min = 1`은 OpenAPI `minItems`를 맞추려고 구현 중 추가, 동작은 `@NotEmpty`와 같음)

응답 200 `CompletionResponse`

```json
{
  "completed": [12, 15],
  "failed": [ { "employeeId": 21, "reason": "WAITING" } ]
}
```

- `completed`: 이번 요청으로 `COMPLETED`가 된 사원 ID. 요청 순서(중복 제거 후)
- `failed`: 처리하지 않은 사원과 사유. 요청 순서(중복 제거 후)
- 일부가 실패해도 성공한 건은 반영하고 200을 돌려준다(부분 성공). 전부 실패해도 200

`reason` (`CompletionFailureReason` enum)

| 값 | 경우 |
|---|---|
| `NOT_ENROLLED` | 이 회차에 신청이 없음(없는 사원 ID, 다른 회차만 신청한 사원 포함) |
| `WAITING` | 대기 중 |
| `CANCELLED` | 취소한 신청 |
| `ALREADY_COMPLETED` | 이미 수료 |

| 상태 | 코드 | 경우 |
|---|---|---|
| 400 | G001 | `employeeIds` 없음·빈 목록·200개 초과·`null`·0 이하 원소, 본문 없음·JSON 오류 |
| 401 | G002 | 토큰 없음·만료 |
| 403 | G003 | 임직원 토큰 |
| 404 | C002 | 회차 없음 |
| 409 | **E007** (새로 추가) | 회차 시작 전 (`COMPLETION_BEFORE_START`, "회차 시작 전에는 수료 처리할 수 없습니다.") |

- 판정 순서: 404(회차) → 409(시작 전) → 사람별 처리. 400은 Bean Validation이라 서비스보다 먼저.

## 4. 조회·처리 방식

### 4-1. 명단: SQL 2개 고정 (행 수와 무관)

1. 회차 + 과정: `CourseSessionRepository`에 `join fetch s.course`로 회차를 읽는 메서드(잠금 없음). 없으면 C002.
2. 명단 행: `EnrollmentRepository.findRoster(sessionId)` JPQL 한 문장, 프로젝션 record `RosterRow`로 바로 만든다.

```sql
select new com.eduhub.enrollment.repository.RosterRow(
         e.id, u.id, u.name, u.email, e.status, e.appliedAt,
         case when e.status = WAITING then
           (select count(w) + 1 from Enrollment w
             where w.session = e.session and w.status = WAITING
               and (w.appliedAt < e.appliedAt or (w.appliedAt = e.appliedAt and w.id < e.id)))
         end)
from Enrollment e join e.employee u
where e.session.id = :sessionId and e.status in (CONFIRMED, COMPLETED, WAITING)
order by e.appliedAt asc, e.id asc
```

- 대기 순번 비교식은 D-36(`countWaitingAhead`)·FR-07(`findMyEnrollments`)과 같다.
- 서비스가 결과를 `status`로 `confirmed`(CONFIRMED·COMPLETED)와 `waiting`으로 나눈다. 정렬이 신청순이므로 `waiting`은 그대로 대기 순번순이다.
- 인덱스: 기존 `idx_enrollment_session_status (session_id, status)`가 바깥 조건과 서브쿼리 모두에 쓰인다. 새 인덱스·마이그레이션 없음.
- `RosterService`(`@Transactional(readOnly = true)`)는 잠그지 않는다. 읽기 전용이고 한 시점의 일관성은 문장 단위로 충분하다.

### 4-2. 수료 처리: 회차 잠금 → 시각 확인 → 일괄 조회 → 사람별 판정

`CompletionService.complete(sessionId, employeeIds)` (`@Transactional`)

1. `courseSessionRepository.findByIdForUpdate(sessionId)` — **트랜잭션의 첫 쿼리**(D-36 스냅숏 전제: 잠금 전에 일반 SELECT를 하지 않는다). 없으면 C002.
2. `session.checkCompletable(LocalDateTime.now(clock))` — 시작 시각 전이면 E007. `CLOSED`는 막지 않는다(Q3).
3. 요청 ID를 순서 유지 중복 제거(`LinkedHashSet`).
4. `enrollmentRepository.findBySessionIdAndEmployeeIdIn(sessionId, ids)` 한 번으로 해당 신청을 모두 읽어 `employeeId → Enrollment` 맵을 만든다.
5. ID마다: 신청 없음 → `NOT_ENROLLED`. 있으면 `enrollment.complete()`가 반환한 결과로 성공·실패를 나눈다.
6. 변경 감지로 UPDATE(최대 200건). `confirmedCount`는 건드리지 않는다(Q4).
7. INFO 로그: `sessionId`, 성공 수, 실패 수만(사원 ID·이름 없음, NFR-03).

엔티티 `Enrollment.complete()`

- `CONFIRMED`면 `COMPLETED`로 바꾸고 성공을 반환한다.
- 그 밖에는 상태를 바꾸지 않고 실패 사유(`WAITING`·`CANCELLED`·`ALREADY_COMPLETED`)를 반환한다.
- 일괄 처리의 실패는 정상 결과이므로 예외를 쓰지 않는다(예외는 롤백 표시를 남길 수 있고, 사람마다 try/catch가 필요해진다).
- 반환형은 `Optional<CompletionFailureReason>`(비었으면 성공). `CompletionFailureReason`은 `enrollment.domain`에 둔다.

엔티티 `CourseSession.checkCompletable(LocalDateTime now)`

- `now.isBefore(startsAt)`면 `BusinessException(COMPLETION_BEFORE_START)`.

### 4-3. 동시성

| 상황 | 결과 |
|---|---|
| 두 관리자가 같은 회차·같은 사원을 동시에 수료 처리 | 회차 잠금으로 직렬화. 먼저 끝난 쪽만 `completed`, 나중 쪽은 `ALREADY_COMPLETED`. 잠금이 없으면 둘 다 CONFIRMED를 읽고 둘 다 `completed`로 보고할 수 있다 |
| 수료와 임직원 취소·신청 | 시작 이후 취소(E006)·신청(E003)은 막혀 있어 겹치지 않는다. 시작 시각 경계에서도 둘 다 회차 잠금을 먼저 잡으므로 직렬화된다 |
| 수료와 과정 종료(`closeCourse`) | 종료는 과정 → 회차 순서로 잠근다(D-35). 수료는 회차 하나만 잠그므로 순환 대기가 없다. 종료 뒤에도 수료는 허용(Q3) |
| 수료와 명단 조회 | 조회는 잠그지 않는다. 커밋 전 상태 또는 후 상태 중 하나를 본다 |

## 5. 보안

- `SecurityConfig`에 `.requestMatchers("/api/v1/admin/**").hasRole("ADMIN")`를 `anyRequest()` 앞에 둔다. 주석 `// FR-08: 관리자 API는 /api/v1/admin 아래, ADMIN만 (D-44)`.
- 명단 응답에는 이름·이메일이 있지만 관리자 전용이다. 로그에는 남기지 않는다.

## 6. 코드 구조

| 파일 | 내용 |
|---|---|
| `enrollment/controller/AdminEnrollmentController` | 3장의 두 API, `@Tag`·`@Operation`·`@ApiResponses` |
| `enrollment/service/RosterService` | 명단 조회 (readOnly) |
| `enrollment/service/CompletionService` | 수료 처리 (`Clock` 주입) |
| `enrollment/repository/RosterRow` | 명단 프로젝션 record |
| `enrollment/repository/EnrollmentRepository` | `findRoster`, `findBySessionIdAndEmployeeIdIn` 추가 |
| `course/repository/CourseSessionRepository` | 회차 + 과정 `join fetch` 조회 추가 |
| `enrollment/domain/Enrollment` | `complete()` |
| `enrollment/domain/CompletionFailureReason` | enum |
| `course/domain/CourseSession` | `checkCompletable(now)` |
| `enrollment/dto/RosterResponse`, `RosterEntry`, `CompletionRequest`, `CompletionResponse`, `CompletionFailure` | DTO record |
| `global/error/ErrorCode` | `COMPLETION_BEFORE_START` (409, E007) |
| `global/config/SecurityConfig` | `/api/v1/admin/**` 규칙 |

- 의존 방향: `enrollment` → `course`·`user`(기존과 같음). `course`는 `enrollment`를 참조하지 않는다.
- 스키마 변경 없음(마이그레이션 없음).

## 7. 테스트

### 단위 (Mockito)
- `EnrollmentTest`(기존 파일에 추가): `complete()` — CONFIRMED → COMPLETED 성공, WAITING·CANCELLED·COMPLETED는 상태 그대로 + 사유
- `CourseSessionTest`(기존 파일에 추가): `checkCompletable` — 시작 전 E007, 시작 시각 정각과 이후는 통과, CLOSED도 통과
- `CompletionServiceTest`: 잠금 조회를 첫 호출로 쓰는지(`InOrder`), 회차 없음 C002, 시작 전 E007(신청 조회를 하지 않음), 중복 ID 한 번만, 섞인 결과의 순서, 신청 없음 `NOT_ENROLLED`

### Repository (`@DataJpaTest`, H2)
- `findRoster`: 다른 회차·CANCELLED 제외, 정렬, 대기 순번(동률 `id`, 앞선 대기자 취소 시 당겨짐), 이름·이메일
- `findBySessionIdAndEmployeeIdIn`: 해당 회차의 요청 사원만

### SQL 수 (`@SpringBootTest`, `hibernate.generate_statistics=true`)
- 명단 조회가 행 3건·6건 모두 SQL 2개

### 컨트롤러 (`AdminEnrollmentControllerTest`, local 초기 데이터 + 실제 로그인 토큰 + `@Transactional`)
- 시각 준비(계획 작성 때 정정): 가변 `Clock` 빈 대신 **시작 시각이 과거인 회차를 리포지토리로 저장**하고 신청 행은 `reserveSeat()` + `Enrollment.create(…, CONFIRMED)`로 준비한다. 시작 전 상황은 기존처럼 2099년 회차. 실제 Clock을 쓰므로 Spring 컨텍스트가 늘지 않는다
- 명단: 정상(확정·수료·대기 구분과 대기 순번), 임직원 403, 익명 401, 없는 회차 404
- 수료 정상: CONFIRMED 사원 → `completed`, 이후 명단·내 신청 내역(FR-07)에서 `COMPLETED`
- 상태 오류: 대기(`WAITING`), 신청 없음(`NOT_ENROLLED`), 이미 수료(`ALREADY_COMPLETED`, 같은 요청을 두 번), 취소(`CANCELLED`)
- 성공·실패가 섞인 요청, 중복 ID
- 시작 전 409 E007, 빈 목록 400, 201개 400, `employeeIds` 없음 400, 임직원 403, 익명 401, 없는 회차 404
- `confirmedCount`가 수료 뒤에도 그대로

### 동시성 (`EnrollmentConcurrencyTest`, Testcontainers MySQL)
- 두 스레드가 같은 회차·같은 사원 목록을 동시에 수료 처리 → 각 사원이 정확히 한쪽의 `completed`에만 있다(합집합 = 요청 집합, 교집합 = 없음). 회차는 시작 시각이 과거인 것으로 저장한다

### 전체
- `./gradlew test` 통과

## 8. 위험과 확인할 점

- **잠금 전 SELECT 금지:** `CompletionService`가 검증 목적으로 회차·신청을 먼저 읽으면 D-36 스냅숏 전제가 깨진다. 서비스 단위 테스트의 `InOrder`로 지킨다.
- **과거 회차로 준비한 데이터의 정합성:** 리포지토리로 CONFIRMED 행을 만들 때 `reserveSeat()`를 함께 불러야 `confirmedCount`와 행 수가 맞는다. 테스트 헬퍼 하나로만 만든다.
- **부분 성공 의미:** 클라이언트가 200만 보고 전원 처리됐다고 오해하지 않도록 OpenAPI 설명에 `failed`를 명시한다.
- **COMPLETED의 `confirmedCount` 포함:** D-41(정원 증가 자동 승급)이 들어올 때 "남은 자리 = 정원 − confirmedCount"에 수료자가 포함된다는 점을 그대로 유지해야 한다(시작 이후에는 승급도 없어야 함 — D-41 설계에서 확인).
- **시작 이후 회차 수정(최종 검토 W1):** 시작 이후에도 회차 일정·정원을 바꿀 수 있어 위 전제가 깨질 수 있다. 이번 범위에서는 고치지 않고 **D-45**(재검토, D-41의 선행 조건)로 기록했다.
- **시작 이후 남은 대기(최종 검토 W2):** 수료도 취소도 안 되어 WAITING으로 남는다. 그대로 두기로 하고 D-44에 기록했다.

## 9. 결정 사항 기록 (승인 시)

`docs/requirements.md`에 **D-44** 추가: 회차 명단·수료 처리(FR-08) — 경로 `/api/v1/admin/**`(ADMIN, 관리자 API 공통 규칙), 사원 ID를 사번으로 사용, 시작 시각 이후·CLOSED 허용, `confirmedCount` 유지, 회차 잠금, 부분 성공 응답과 사유 enum, 1~200개·중복 제거, 명단은 페이지 없는 전체 목록(D-43과 같은 예외), E007. `backend/CLAUDE.md`의 `SecurityConfig` 줄과 목록 API 예외 줄에도 반영한다.
