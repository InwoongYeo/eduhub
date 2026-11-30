# 설계명세: 시작 이후 회차 수정 금지 (D-45)

- 상태: **완료** (2026-11-30 승인·구현, Q1~Q5 권장안대로. 결정 D-45 완료. 판정 순서 회귀는 시작한 회차에 C006·C008·C005 위반 값을 함께 넣는 테스트로, 서비스의 `Clock` 사용은 고정 Clock 기준 "1분 뒤 시작" 회차 수정 성공 테스트로 고정(둘 다 변이 확인). 계획과 다른 점: 회차 종료 API는 204라 A4를 204로 검증, `AdminCourseController`에 `@ApiResponses`가 원래 없어 성공 응답(201·200)도 함께 적음 — `openapi.json`에서 `SessionResponse` 스키마 유지 확인)
- 구현계획: `docs/plans/d-45.md`
- 브랜치: `feature/d45-session-update-after-start` (main d32141c에서 시작)
- 관련: D-45(이 문서가 해소), FR-03(회차 관리), FR-08·D-44(수료, `confirmedCount` 유지 전제), D-21(남은 자리), D-30(신청 기한), D-02·D-37(취소 기한), D-03(종료된 회차 수정 불가), D-35(잠금), D-41(정원 증가 자동 승급, 이 작업이 선행 조건)

## 1. 배경과 범위

`CourseSession.update`(`PUT /api/v1/sessions/{sessionId}`)는 종료(CLOSED) 여부와 `capacity >= confirmedCount`만 검사하고 **시작 시각은 보지 않는다.** 그래서 OPEN 회차는 시작한 뒤에도 일정·정원을 바꿀 수 있다. FR-08로 COMPLETED가 생기면서 다음이 가능해졌다(FR-08 최종 검토 W1).

1. 어제 시작한 회차에서 A를 수료 처리한다.
2. 관리자가 `startsAt`을 다음 주로 바꾼다 → 200.
3. "시작 전인데 수료자가 있는" 회차가 된다. 다른 임직원의 신청·취소가 다시 열리고, 남은 수료 처리는 E007로 막힌다. D-44의 "시작 이후 신청·취소가 막혀 있으니 수료자를 `confirmedCount`에 둬도 안전하다"는 전제가 깨진다.

또 D-41(정원 증가 시 대기자 자동 승급)이 들어오면 시작 이후 정원 증가가 시작 이후 대기자를 확정으로 올린다.

| 포함 | 제외 |
|---|---|
| 시작한 회차의 수정 금지(409) | 회차 종료(`close`)의 시각 제한 — 시작 이후 종료는 정상 운영이므로 그대로 허용 |
| 회차 추가·수정 시 시작 시각이 과거인 값 거절(400, Q3) | 과정(`Course`) 수정 — 일정·정원이 없어 영향 없음 |
| 관리 화면에서 서버 오류 메시지 표시 확인(변경 없음 예상, Q5) | D-41 구현(이 작업 뒤) |
| `AdminCourseControllerTest`의 가까운 미래 날짜 정리 | 시작 이후 남은 WAITING 처리(D-44에서 그대로 두기로 함) |

## 2. 결정할 점 (권장안)

| # | 질문 | 권장안 | 다른 선택 |
|---|---|---|---|
| Q1 | 시작 이후 무엇을 막는가 | **수정 전체를 막는다**(일정·장소·정원 모두). 규칙이 하나라 신청 기한(D-30)·취소 기한(D-37)과 같은 모양이 되고, 시작 이후 고칠 일(장소 오타 등)은 드물다 | `startsAt` 변경과 정원 증가만 막고 장소·종료 시각·정원 감소는 허용. 검사가 필드별로 갈라지고 테스트가 늘어난다 |
| Q2 | "시작"의 기준 시각 | **저장된 현재 `startsAt`**(요청 값이 아님). `now >= startsAt`이면 시작한 회차. 정각부터 막는다(E003·E006·E007과 같은 경계) | — |
| Q3 | 시작 전 회차를 **과거 시각으로 옮기는 것**(또는 과거 시각으로 회차를 추가하는 것) | **막는다(400 C008).** 막지 않으면 시간이 흐르지 않고도 "시작한 회차"를 만들 수 있어 Q1 규칙을 다른 길로 우회하게 된다. 추가·수정 모두 `request.startsAt > now`여야 한다 | 수정만 막고 추가는 허용 / 둘 다 허용(이번 범위에서 제외) |
| Q4 | 오류 판정 순서 | **CLOSED(C004) → 시작 이후(C007) → 입력 값(C006 시각 순서, C008 과거 시각, C005 정원 < 확정 인원)**. 상태 오류를 먼저, 요청 값 오류를 나중에 본다(D-30의 E002 → E003과 같은 방식) | — |
| Q5 | 관리 화면(`course-mfe`) | **코드 변경 없음.** `useCourseMutations`가 서버 오류 메시지(`messageOf`)를 그대로 보여 주므로 409·400 문구가 그대로 뜬다. 시작한 회차의 [수정] 버튼 비활성화는 이번 범위에서 제외 | 시작한 회차는 [수정] 버튼을 숨기거나 비활성화(목록 응답에 시각만 있으면 클라이언트에서 판단 가능) |

## 3. API 변화

### 3-1. `PUT /api/v1/sessions/{sessionId}` (기존, ADMIN)

요청·응답 모양은 그대로. 오류만 추가된다.

| 상태 | 코드 | 경우 | 변화 |
|---|---|---|---|
| 400 | G001 | Bean Validation | 기존 |
| 400 | C006 | 종료 시각이 시작 시각보다 앞이거나 같음 | 기존 |
| 400 | **C008** | 요청한 시작 시각이 현재 이전(같은 시각 포함) | **신규 (Q3)** |
| 404 | C002 | 회차 없음 | 기존 |
| 409 | C004 | 종료된 회차 | 기존 |
| 409 | **C007** | 이미 시작한 회차(저장된 `startsAt` ≤ 현재) | **신규 (Q1)** |
| 409 | C005 | 정원 < 확정 인원 | 기존 |

### 3-2. `POST /api/v1/courses/{courseId}/sessions` (기존, ADMIN)

| 상태 | 코드 | 경우 | 변화 |
|---|---|---|---|
| 400 | **C008** | 요청한 시작 시각이 현재 이전(같은 시각 포함) | **신규 (Q3)** |

그 밖은 그대로.

### 3-3. 새 오류 코드 (`ErrorCode`)

| 이름 | 상태 | 코드 | 메시지 |
|---|---|---|---|
| `SESSION_ALREADY_STARTED` | 409 | C007 | 시작한 회차는 수정할 수 없습니다. |
| `SESSION_START_IN_PAST` | 400 | C008 | 회차 시작 시각은 현재 이후여야 합니다. |

- OpenAPI: `AdminCourseController`의 두 메서드 `@ApiResponses`에 해당 응답을 추가한다.

## 4. 처리 방식

### 4-1. 엔티티 (`CourseSession`)

```java
public void update(LocalDateTime startsAt, LocalDateTime endsAt, String location, int capacity, LocalDateTime now) {
    checkOpen();                                  // C004
    if (!now.isBefore(this.startsAt)) throw new BusinessException(SESSION_ALREADY_STARTED);  // C007
    validateTime(startsAt, endsAt);               // C006
    validateFutureStart(startsAt, now);           // C008
    if (capacity < confirmedCount) throw ...;     // C005
    ...
}

/** 회차 시작 시각이 현재 이후인지 (C008). 추가·수정 요청 값 검사용. */
public static void validateFutureStart(LocalDateTime startsAt, LocalDateTime now) {
    if (!startsAt.isAfter(now)) throw new BusinessException(SESSION_START_IN_PAST);
}
// create(...)는 시그니처·동작 그대로 (아래 설명)
```

- 시각은 엔티티가 직접 읽지 않고 **서비스가 `LocalDateTime.now(clock)`을 넘긴다**(`checkEnrollable(now)`·`checkCompletable(now)`과 같은 방식, 테스트에서 고정 가능).
- `create`에 `now`가 들어가면 테스트·초기 데이터가 과거 시각 회차를 만들 길이 막힌다. **과거 시작 회차는 FR-08 테스트(`startedSession`, P1 동시성, 측정 테스트)가 반드시 필요하다.** 그래서:
  - 시각 검사 없는 기존 `create(...)`는 그대로 두고(테스트·`LocalDataInitializer`·리포지토리 테스트용), 서비스는 검사를 거치는 경로를 쓴다.
  - 구체적으로는 `CourseSession.create`(검사 없음)를 유지하고, `CourseAdminService.addSession`이 `create` 전에 `CourseSession.validateFutureStart(request.startsAt(), now)`(static)를 부른다. 엔티티 팩토리 시그니처를 바꾸지 않아 기존 호출 23곳(운영·테스트)이 그대로다.
  - `update`는 `now` 인자를 추가한다(호출은 서비스 한 곳과 엔티티 테스트뿐).

### 4-2. 서비스 (`CourseAdminService`)

- 생성자에 `Clock` 주입(`ClockConfig` 빈, Asia/Seoul). `EnrollmentService`·`CompletionService`와 같다.
- `updateSession`: `findSession`(회차 `PESSIMISTIC_WRITE`, 기존) → `session.update(..., LocalDateTime.now(clock))`.
- `addSession`: `findCourse`(과정 잠금, 기존, D-35) → `CourseSession.validateFutureStart(request.startsAt(), now)` → 기존 흐름. **검사는 과정 잠금 뒤**에 둔다(잠금 전 일반 조회 금지 원칙과 무관한 순수 계산이지만, 판정 순서를 404 → 400으로 맞추기 위해).

### 4-3. 동시성

| 상황 | 결과 |
|---|---|
| 회차 수정과 수강 신청이 시작 시각 경계에서 겹침 | 둘 다 회차 행을 먼저 잠그므로 직렬화된다. 시각은 각자 잠금 뒤에 읽는다 |
| 회차 수정과 수료 처리 | 수료는 시작 이후에만, 수정은 시작 전에만 성공하므로 같은 시점에 둘 다 성공할 수 없다. 회차 잠금으로 직렬화 |
| 회차 수정과 과정 종료 | 기존과 같음(D-35, 과정 → 회차 순서) |

새 잠금은 없다. 기존 잠금 범위 안에서 검사 하나가 늘어날 뿐이다.

## 5. 기존 데이터·테스트 영향

- **스키마 변경 없음.**
- **이미 시작했고 이미 옮겨진 회차**: 운영 데이터에 "시작 전인데 수료자가 있는" 회차가 있을 수 있는지 — FR-08은 오늘(2026-11-30) 머지되어 운영 배포 전이므로 없다고 본다. 확인 SQL(배포 전 1회): `select s.id from course_session s join enrollment e on e.session_id = s.id where e.status = 'COMPLETED' and s.starts_at > CONVERT_TZ(UTC_TIMESTAMP(), '+00:00', '+09:00')` → 0건이어야 한다. `starts_at`은 서울 로컬 시각이라 `now()`(DB 세션 시간대)를 쓰면 운영 DB가 UTC일 때 9시간 안에 시작하는 회차를 놓친다(최종 검토 R6).
- **`AdminCourseControllerTest`의 `SESSION_JSON`이 `2026-12-10`**(오늘로부터 10일 뒤)이다. Q3 규칙이 들어가면 12월 10일 이후 이 테스트가 C008로 깨진다. **2099년으로 바꾼다**(다른 컨트롤러 테스트와 같은 관례).
- `LocalDataInitializer`는 `LocalDate.now().plusWeeks(2)` 기준이고 엔티티 `create`를 직접 부르므로 영향 없다.
- FR-08 테스트의 과거 시작 회차는 리포지토리로 `CourseSession.create`를 직접 저장하므로 영향 없다.
- `CourseAdminServiceTest`는 `@InjectMocks`로 서비스를 만든다. 생성자에 `Clock`이 추가되면 Mockito가 `null`을 넣어 `now(clock)`에서 NPE가 나므로, 고정 `Clock`으로 서비스를 직접 생성하도록 바꾼다(`EnrollmentServiceTest`와 같은 방식).

## 6. 테스트

### 단위
- `CourseSessionTest`
  - 시작 1분 전 수정 성공, 시작 정각 C007, 시작 후 C007
  - CLOSED + 시작 후 → C004(순서, Q4)
  - 시작 전 회차를 과거 시각으로 옮기면 C008, 정각(=now)도 C008
  - `validateFutureStart`: 1분 뒤 통과, 지금 C008, 과거 C008
- `CourseAdminServiceTest`(Mockito, 고정 Clock): `updateSession`이 Clock 시각을 넘기는지, `addSession`이 과정 잠금 뒤 C008을 던지고 저장하지 않는지

### 컨트롤러 (`AdminCourseControllerTest`, 실제 Clock)
- 시작 전 회차 수정 200(기존 회귀)
- **시작한 회차 수정 409 C007**: 과거 시작 회차를 리포지토리로 저장해 준비(FR-08과 같은 방식)
- 과거 시각으로 수정 400 C008, 과거 시각으로 추가 400 C008
- 시작한 회차도 종료(`POST /sessions/{id}/close`)는 200 (Q1 범위 밖 확인)
- `SESSION_JSON`을 2099년으로

### 회귀
- `./gradlew test` 전체(FR-08 수료 테스트, 동시성 테스트 포함)
- 프론트: 코드 변경이 없으면 `npm test`만(Q5). OpenAPI 갱신 시 `openapi.json` diff는 두 메서드의 응답 설명 추가뿐이어야 한다

## 7. 위험

| 위험 | 대응 |
|---|---|
| 테스트의 가까운 미래 날짜가 시간이 지나 깨짐 | 5장의 `SESSION_JSON` 수정. 새 테스트는 2099년 또는 리포지토리 저장 과거 회차만 쓴다 |
| 운영자가 시작 직후 장소 오타를 고칠 수 없음 | Q1에서 받아들인 제약. 필요해지면 장소만 허용하는 예외를 새 결정으로 |
| Clock 시간대(Asia/Seoul)와 `startsAt`(LocalDateTime, 시간대 없음)의 해석 | 기존 신청·취소·수료와 같은 전제(서울 기준 로컬 시각). 새로 생기는 문제는 없음 |

## 8. 결정 사항 기록 (승인 시)

- `docs/requirements.md` **D-45** 행을 "재검토" → **완료**로 바꾸고, 내용에 정한 규칙(Q1~Q4)과 오류 코드 C007·C008을 적는다.
- D-41 행(브랜치 `feature/d41-capacity-promotion`)에는 D-41을 진행할 때 "시작 이후 정원 증가는 D-45로 막힘 → 승급은 시작 전에만 일어난다"를 반영한다.
- `backend/CLAUDE.md` 도메인 규칙의 "상태 규칙" 목록에 "시작한 회차 수정 불가(D-45)"를 추가한다.
