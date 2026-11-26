# 설계명세: 정원 증가 시 대기자 자동 승급 (D-37 후속 과제)

- 상태: **승인** (2026-11-17 작성, 2026-11-19 승인, Q1~Q4 제안대로. 구현계획 작성 중 8장 P2·P3 기대값 정정)
- 브랜치: `feature/d41-capacity-promotion`
- 구현계획: `docs/plans/d-41.md`
- 관련: FR-03(회차 수정), FR-06, NFR-01, D-02(기한), D-21(확정 인원), D-35(잠금 순서), D-36(대기 순번·스냅숏 전제), D-37(후속 과제로 남긴 항목)

## 1. 문제

관리자가 회차 정원을 늘려도(`PUT /api/v1/sessions/{id}`) 대기자는 그대로 `WAITING`이다. 그래서 두 가지 문제가 생긴다.

- 빈자리가 생겨도 대기자는 그대로이고, 그 뒤에 신청한 사람이 확정된다 (대기열 역전)
- 대기자가 취소하고 다시 신청하면 확정되어, 앞 순번의 대기자를 건너뛴다

**목표 불변식**: 회차에 `WAITING`이 한 명이라도 있으면 `confirmed_count = capacity`이다. 신청(FR-04)과 취소(FR-06)는 이미 이 불변식을 지킨다. 깨지는 경로는 회차 수정 하나뿐이다.

## 2. 범위

| 포함 | 제외 |
|---|---|
| 회차 수정 뒤 빈자리만큼 대기 1순위부터 확정 | 비활성 사용자의 승급 처리 (D-37의 다른 후속 과제, 비활성화 기능이 생길 때) |
| 동시 신청·취소·수정에서 정원·순번 정합성 | 승급 알림 (FR-09) |
| | 프론트 변경 (관리 화면은 응답의 남은 자리를 그대로 표시) |

## 3. 규칙

- 회차 수정이 성공하면, 같은 트랜잭션 안에서 **빈자리 수 = `capacity − confirmed_count`** 만큼 대기자를 `applied_at, id` 오름차순(D-36, 화면의 대기 순번 순)으로 `CONFIRMED`로 바꾸고, 한 명마다 `confirmed_count +1`
  - 대기자가 빈자리보다 적으면 대기자 전원 확정, 나머지는 빈자리로 남는다
  - 승급된 신청의 `applied_at`은 바꾸지 않는다 (FR-06과 같음)
- 정원을 줄이는 수정: 지금처럼 `capacity < confirmed_count`이면 409 C005. 그 밖에는 빈자리가 줄 뿐이라 승급할 대상이 생기지 않는다
- **회차 시작 뒤 수정 (Q3)**: 승급하지 않는다. 취소·신청과 같이 시작 시각 전까지만 신청 상태가 바뀐다 (D-02)
- 종료된 회차: 지금처럼 수정 자체가 409 (C004)

## 4. 구조 (Q1)

계층 규칙상 `course`는 `enrollment`를 참조할 수 없다(backend/CLAUDE.md). 그런데 회차 수정은 `course`의 `CourseAdminService.updateSession`이고, 승급은 `enrollment` 테이블을 바꾼다.

→ **같은 트랜잭션 안의 동기 이벤트**로 잇는다.

```text
course.service.CourseAdminService.updateSession
  1. session = findByIdForUpdate(id)          -- 회차 행 잠금이 첫 쿼리 (지금과 같음)
  2. session.update(...)                      -- C004·C005·시각 검증 (지금과 같음)
  3. events.publishEvent(new SessionUpdatedEvent(session))   ← 추가
  4. SessionResponse.from(session)            -- 승급 뒤의 확정 인원·남은 자리가 담김

course.domain.SessionUpdatedEvent  (record, course 패키지 — enrollment를 모름)

enrollment.service.WaitlistPromotionListener  (@EventListener, 동기 · 같은 스레드 · 같은 트랜잭션)
  if now >= session.startsAt: return                          (Q3)
  free = session.getRemainingSeats(); if free <= 0: return
  waiters = findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(id, WAITING, Limit.of(free))
  각 w: w.promote(); session.reserveSeat()
```

- `@TransactionalEventListener`(커밋 뒤)는 쓰지 않는다. 회차 잠금을 놓은 뒤라 정합성이 깨진다. `@EventListener`는 `publishEvent` 호출 안에서 바로 실행되므로 잠금과 트랜잭션을 그대로 공유한다. 리스너가 실패하면 수정 전체가 롤백된다
- 다른 안과 비교

| 안 | 장점 | 단점 |
|---|---|---|
| **A. 동기 이벤트 (제안)** | 계층 방향 유지, 수정 API·컨트롤러 그대로 | 흐름이 이벤트로 한 번 건너뛰어 읽기가 조금 어렵다 → 양쪽에 주석 |
| B. 회차 수정을 `enrollment` 서비스로 옮김 | 흐름이 한 메서드에 보인다 | `course` 컨트롤러가 `enrollment`를 호출해야 해 계층 규칙 위반, 또는 API 위치 이동 |
| C. `course`가 `enrollment` 저장소를 직접 호출 | 가장 짧다 | 계층 규칙 위반 (순환 의존) |

## 5. 언제 채우나 (Q2)

정원이 **늘었을 때만**이 아니라 **회차 수정이 성공할 때마다** 빈자리를 채운다.

- 이유: 이 변경 전에 정원을 늘려 이미 "빈자리 + 대기자"가 된 회차도, 다음 수정 때 바로잡힌다. 규칙도 "빈자리와 대기자가 함께 있으면 채운다" 하나로 단순해진다
- 빈자리가 없거나 대기자가 없으면 아무것도 하지 않는다 (조회 1번)

## 6. 동시성

- 같은 회차의 신청·취소·수정(=승급)은 모두 **회차 행 잠금을 먼저** 잡으므로 한 줄로 선다 (D-35). 잠그는 행은 회차 하나라 교착이 없다
  - `updateSession`은 과정 잠금 없이 회차만 잠근다(지금과 같음). 과정 종료(`closeCourse`, 과정 → 회차 순)와도 순서가 어긋나지 않는다
- **스냅숏 전제 (D-36)**: `updateSession`의 첫 쿼리는 이미 회차 잠금이다. 리스너의 대기자 조회는 잠금 뒤 첫 일반 SELECT라 앞선 신청·취소의 커밋을 본다. 잠금 앞에 일반 조회를 넣으면 안 된다는 주석을 남긴다
- `ck_course_session_seats`(0 ≤ 확정 ≤ 정원)가 마지막 방어선. 스키마 변경 없음

## 7. 변경 파일

| 위치 | 변경 |
|---|---|
| `course/domain/SessionUpdatedEvent.java` | 새 record (`CourseSession session`) |
| `course/service/CourseAdminService.java` | `ApplicationEventPublisher` 주입, `updateSession`에서 발행 |
| `enrollment/service/WaitlistPromotionListener.java` | 새 클래스 (`Clock` 주입) |
| `enrollment/repository/EnrollmentRepository.java` | `List<Enrollment> findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(Long, EnrollmentStatus, Limit)` |
| `docs/requirements.md` | D-41 추가, D-37 후속 과제 문구 갱신 |

API·DTO·스키마·프론트 변경 없음.

## 8. 테스트

### 단위 (Mockito)
- `WaitlistPromotionListenerTest`: 빈자리 2·대기 3 → 앞 2명 승급, 확정 인원 +2 / 빈자리 3·대기 1 → 1명 / 빈자리 0 → 조회 안 함 / 시작 뒤 → 승급 안 함 / `Limit`에 빈자리 수 전달
- `CourseAdminServiceTest`: `updateSession`이 수정 성공 시에만 이벤트를 발행 (C004·C005면 발행 안 함)

### Repository (H2)
- `Limit` 조회: 대기 3명 중 2명, 정렬은 `applied_at` → `id` (재신청 행이 뒤로)

### 통합 (`@SpringBootTest`, H2)
- 정원 2 가득 + 대기 3 → 정원 4로 수정 → 응답 남은 자리 0, 대기 1·2순위가 확정, 3순위는 대기 순번 1
- 정원 그대로 수정(장소만 변경)이어도 빈자리 + 대기자가 있으면 채운다 (Q2)

### 동시성 (`EnrollmentConcurrencyTest` 또는 새 클래스, MySQL)
| # | 시나리오 | 기대 |
|---|---|---|
| P1 | 정원 5 가득 + 대기 10. 정원 10으로 수정 1건 + 새 임직원 10명 신청 동시 | 예외 0. 확정 행 수 = `confirmed_count` = 10. **기존 대기 1~5순위는 반드시 확정**(수정이 먼저면 승급, 신청이 먼저면 새 신청은 대기 뒤). 불변식: 대기 있으면 확정 = 정원. 대기 순번 1~N 중복·누락 없음 |
| P2 | 정원 5 가득 + 대기 10. 정원 10으로 수정 + 확정자 5명 취소 동시 | 예외 0. 확정 10, **대기 0**: 취소마다 1명, 정원 증가로 5명이 승급되어 원래 대기 1~10순위 전원 확정(실행 순서와 무관). 취소한 5명은 CANCELLED. 불변식 유지 |
| P3 | 정원 5 가득 + 대기 10. 정원 7·8·9·10으로 수정 4건 동시 | 실패는 **C005만** 허용(정원 10이 먼저 커밋되면 확정 10이 되어, 뒤에 오는 더 작은 정원은 "확정 인원보다 작은 정원" 규칙에 걸림). 정원 10 수정은 항상 성공하므로 최종 정원 = `confirmed_count` = 확정 행 수 = 10, 확정자는 원래 확정 5 + 대기 1~5순위, 남은 대기 순번 1~5 |

> 정정 (2026-11-19, 구현계획 작성 중): 처음 기대값은 P2 "대기 5", P3 "예외 0, 확정 = 마지막에 커밋된 정원"이었으나, 위 근거로 실행 순서와 관계없이 성립하지 않아 고쳤다. 규칙(3장)과 구조(4장)는 바뀌지 않는다.

- 테스트의 테스트 (개발자): 리스너를 `@TransactionalEventListener(AFTER_COMMIT)`로 바꾸거나 회차 `@Lock`을 빼면 P1~P3가 실패하는지 확인

## 9. 질문

| # | 질문 | 제안 |
|---|---|---|
| Q1 | 구조 | **A. 같은 트랜잭션 동기 이벤트** (`course` → 이벤트 → `enrollment` 리스너) |
| Q2 | 채우는 시점 | **회차 수정이 성공할 때마다** (정원 증가에 한정하지 않음, 기존 어긋난 회차도 바로잡힘) |
| Q3 | 회차 시작 뒤 정원을 늘리면 | **승급하지 않음** (D-02: 시작 뒤에는 신청 상태가 바뀌지 않음) |
| Q4 | 수정 응답 | **지금의 `SessionResponse` 그대로** (승급 뒤 남은 자리 반영). 누가 승급됐는지는 돌려주지 않음 |

## 10. 결정 사항 기록 (승인 시)
- D-41: 정원 증가(회차 수정) 시 자동 승급 규칙, 동기 이벤트 구조, Q2~Q4
- D-37: 후속 과제 문구 중 "정원 증가 시 자동 승급"을 "D-41로 해결"로 고치고, 비활성 사용자 처리만 남김
