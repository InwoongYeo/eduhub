# 설계명세: 자동 승급 시 비활성 대기자 처리 (D-37 후속 과제)

- 상태: **완료** (2026-12-01 작성·승인, Q1~Q4 제안대로. 결정 D-46. 구현 결과는 아래와 같다)
  - 테스트
    - 단위: PR1~PR7. 리뷰에서 PR7을 추가해 `Limit`을 반복마다 다시 계산하는지 고정했다
    - 취소 경로: X5
    - Repository: WL4
    - 통합: IA1~IA4. 리뷰에서 `flush`·`clear` 뒤 JDBC로 실제 DB 상태를 보도록 고쳤다
    - 기존 단위·통합 테스트는 기대값을 바꾸지 않고 통과했다
    - MySQL 동시성 회귀를 포함해 전체 256개가 통과했다
  - 변이 확인 결과
    - `isActive` 분기 제거: IA1~IA3, X5, PR2~PR4, PR7 실패
    - 재조회 생략: IA1, IA2, X5, PR2~PR4, PR7 실패
    - `@EntityGraph` 제거: WL4 실패
  - 계획과 다른 점: 알림 집계를 회차 신청자의 `employee_id` 기준으로 했다. `notification`에 `session_id`가 없기 때문이다(D-41 I5와 같은 방식)
- 브랜치: `feature/d37-inactive-promotion` (main 732d811에서 분기)
- 구현계획: 승인 뒤 `docs/plans/d-37.md`
- 관련: FR-06(취소 승급), FR-09, NFR-01, D-02(기한), D-21(확정 인원), D-35(잠금 순서), D-36(대기 순번·스냅숏 전제), D-37(이 후속 과제), D-41(정원 증가 승급), D-42(알림 기록 방식)

## 1. 문제

대기자를 승급하는 경로는 두 개다. 두 경로 모두 대기자의 계정 상태를 보지 않는다.

| 경로 | 위치 | 하는 일 |
|---|---|---|
| 확정자 취소 (FR-06, D-37) | `EnrollmentService.cancel` | 대기 1순위를 `CONFIRMED`로 바꾸고 `WAITLIST_PROMOTED`를 기록한다 |
| 회차 수정 (D-41) | `WaitlistPromotionListener` | 빈자리만큼 앞에서부터 `CONFIRMED`로 바꾸고, 사람마다 알림을 기록한다 |

`users.active = false`인 임직원도 대기 중이면 승급된다. 그래서 다음 문제가 생긴다.
- 로그인할 수 없는 사람이 자리를 하나 차지한다. 그 사람은 그 자리를 스스로 취소할 수도 없다.
- 그 뒤의 활성 대기자는 승급 기회를 잃는다.
- 그 사람에게 `WAITLIST_PROMOTED`가 기록된다. 발송 기능이 붙으면 퇴사자 등에게 알림이 나간다 (D-37의 "발송이 붙기 전에 정할 것").

**현재 상태**: `User.active`와 `User.deactivate()`는 있다. 로그인(`AuthService`)과 신청(`EnrollmentService.enroll`)은 비활성 사용자를 거절한다. 하지만 **비활성화하는 API나 화면은 없다.** 지금 비활성 사용자는 DB를 직접 고쳐야만 생긴다. 앞으로 인사 연동이나 관리자 기능으로 생길 수 있다.

## 2. 범위

| 포함 | 제외 |
|---|---|
| 두 승급 경로에서 비활성 대기자를 건너뛰는 규칙 (Q1) | 사용자 비활성화 API와 화면 (Q2) |
| 승급 로직을 한 곳으로 모으기 (취소와 회차 수정이 같은 규칙을 쓰도록) | 이미 `CONFIRMED`인 비활성 사용자의 처리 (Q3) |
| 건너뛴 대기자에게 알림을 남기지 않기 | 대기 순번 계산에서 비활성 대기자 빼기 (Q4) |
| | 실제 알림 발송 (D-42) |

## 3. 규칙

- 승급 차례가 된 대기자(`applied_at, id` 순, D-36)가 **비활성이면, 그 신청을 `CANCELLED`로 바꾸고 다음 대기자로 넘어간다** (Q1)
  - 확정 인원과 남은 자리는 바뀌지 않는다. 자리는 다음 활성 대기자에게 간다
  - 건너뛴 사람에게는 알림을 남기지 않는다. D-42가 "그 밖의 취소에는 남기지 않는다"고 정했으므로 그대로 따른다. 대신 INFO 로그를 쓴다(`employeeId`, `sessionId`만. 개인정보 없음, D-42와 같은 형식)
  - 활성 대기자가 없으면 빈자리로 남는다. 취소 경로에서는 확정 인원이 1 줄어든다(지금과 같음)
- 승급 차례가 오지 않은 비활성 대기자(빈자리보다 뒤에 있는 사람)는 그대로 `WAITING`이다. 차례가 오면 그때 취소된다
- 승급 시점은 지금과 같다. 회차가 OPEN이고 시작 전일 때만 승급한다(D-02). 시작한 뒤에는 비활성 대기자도 그대로 남는다
- 자동 취소된 신청은 일반 취소와 같은 `CANCELLED` 행이다. 다시 활성화되어 재신청하면 D-02대로 새 신청처럼 처리된다(대기 맨 뒤)

**불변식 유지**: D-41의 "대기자가 있으면 `confirmed_count = capacity`"는 그대로 지켜진다. 건너뛴 사람이 `WAITING`으로 남으면 "빈자리 + 대기자"가 되어 이 불변식이 깨진다. 그래서 건너뛰기만 하지 않고 취소한다 (Q1에서 B를 고르지 않는 이유).

## 4. 구조

승급 로직을 `enrollment/service/WaitlistPromoter`(신규 `@Component`) 하나로 모은다. 지금은 같은 일을 두 곳에서 따로 하고 있다.

```java
/** 빈자리만큼 활성 대기자를 순서대로 확정한다. 호출자가 회차를 잠근 트랜잭션 안에서만 부른다. */
@Transactional(propagation = MANDATORY)
public int fillVacancies(CourseSession session)
```

1. `free = capacity − confirmedCount`. 0 이하면 0을 돌려준다
2. 대기자를 `Limit.of(free)`만큼, 임직원과 함께(`JOIN FETCH`) `applied_at, id` 순으로 읽는다. 읽은 행이 없으면 끝낸다
3. 행마다 처리한다
   - 비활성이면 `cancel()`하고 로그를 쓴다
   - 활성이면 `reserveSeat()`(false면 `IllegalStateException`) → `promote()` → `record(WAITLIST_PROMOTED)`
4. 이번 묶음에서 한 명이라도 취소했고 빈자리가 남았으면 2로 돌아간다
   - 취소한 행은 이미 `WAITING`이 아니므로 다시 읽히지 않는다(쿼리 전에 자동 flush)
   - 묶음마다 대기자가 줄어들므로 반복은 반드시 끝난다
5. 승급한 인원을 돌려준다

호출하는 쪽:
- **`EnrollmentService.cancel`**: 확정자가 취소하면 `session.releaseSeat()` 뒤 `fillVacancies(session)`를 부른다
  - D-41 불변식이 지켜진 회차에서는 지금의 "대기 1순위로 자리를 그대로 넘기기"와 결과가 같다(확정 인원 −1, +1)
  - **동작 변화 (최종 검토 W1):** 불변식이 깨진 기존 회차("빈자리 + 대기자")에서는 빈자리 전체를 채운다. 예전에는 1명만 승급했다. 승급자마다 알림이 기록된다. D-41 Q2처럼 첫 확정 취소 때 회차가 바로잡히는 방향이다. 확정 인원이 정원을 넘은 회차는 −1만 하고 승급하지 않는다
  - 활성 대기자가 없으면 확정 인원이 1 줄어든 채로 끝나 지금과 같다
  - `findFirstBySessionIdAndStatusOrderByAppliedAtAscIdAsc`는 더 쓰지 않으므로 지운다
- **`WaitlistPromotionListener`**: 기존 검사(OPEN, 시작 전)만 남기고, 실제 승급은 `fillVacancies`에 맡긴다
- 회차 잠금, D-35 잠금 순서, D-36의 "잠금 앞 일반 SELECT 금지"는 호출자가 지금처럼 보장한다. `WaitlistPromoter`는 잠금을 잡지 않는다

**Repository**: `findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(Long, EnrollmentStatus, Limit)`에 `@EntityGraph(attributePaths = "employee")`를 붙인다. 활성 여부를 보려고 사람마다 사용자 조회가 하나씩 더 나가지 않게 하기 위해서다. 다른 곳은 바꾸지 않는다.

## 5. 동시성

- 새로 동시에 쓰는 경로는 없다. 비활성화 API가 없고(Q2), 승급은 지금처럼 회차 잠금 안에서만 일어난다
- **알려진 틈**: `users.active`는 회차 잠금으로 보호되지 않는다. 승급 트랜잭션의 스냅숏(D-36, 잠금 뒤 첫 일반 읽기)이 만들어진 뒤에 비활성화가 커밋되면, 그 사람은 이번에는 활성으로 보여 승급된다
  - 결과: 비활성 확정자가 한 명 생긴다(Q3과 같은 상태). 수량 정합성은 깨지지 않는다
  - 비활성화 기능을 만들 때(Q2) 그쪽에서 열린 신청을 정리하면 이 틈이 닫힌다. 여기서는 기록만 해 둔다

## 6. 변경 파일

| 파일 | 변경 |
|---|---|
| `enrollment/service/WaitlistPromoter.java` (신규) | 4장의 `fillVacancies` |
| `enrollment/service/EnrollmentService.java` | `cancel`의 승급 부분을 `releaseSeat` + `fillVacancies`로 바꾼다 |
| `enrollment/service/WaitlistPromotionListener.java` | 승급 반복문을 `fillVacancies` 호출로 바꾼다 |
| `enrollment/repository/EnrollmentRepository.java` | `Limit` 조회에 `@EntityGraph(employee)`를 붙인다. 쓰지 않게 된 `findFirst…`를 지운다 |
| 테스트 | 7장 |
| `docs/requirements.md` | D-46 추가. D-37 후속 과제 문구 갱신 |
| `backend/CLAUDE.md` | 알림 줄: "새 승급 경로는 `WaitlistPromoter`를 거친다" |

스키마는 바뀌지 않는다(마이그레이션 없음). API 응답도 바뀌지 않는다.

## 7. 테스트

### 단위 (Mockito) — `WaitlistPromoterTest` (신규)
- PR1 빈자리 2, 대기 [활성 A, 활성 B, 활성 C] → A·B 확정, C 대기, 확정 +2, 알림 A·B
- PR2 빈자리 1, 대기 [비활성 X, 활성 A] → X 취소, A 확정, 확정 +1. 알림은 A만, X에게는 없음
- PR3 빈자리 2, 대기 [비활성 X, 비활성 Y, 활성 A, 활성 B] → 묶음을 두 번 읽음. X·Y 취소, A·B 확정
- PR4 빈자리 1, 대기 [비활성 X]만 → X 취소, 확정 그대로, 알림 없음
- PR5 빈자리 0 → 조회·알림 없음
- PR6 저장소가 limit보다 많은 행을 돌려줘 `reserveSeat`가 false → `IllegalStateException` (최종 검토 D-41 S5의 방어선 고정)
- PR7 빈자리 2, 1차 `Limit.of(2)` → [활성 A, 비활성 X], 2차 `Limit.of(1)` → [활성 B] → `Limit`을 반복마다 다시 계산하는지 고정 (T1 리뷰)

### 기존 단위 테스트 조정
- `EnrollmentServiceTest`, `WaitlistPromotionListenerTest`: `WaitlistPromoter`는 목으로 만들지 않는다. 목 저장소·알림을 넘긴 **실제 객체**를 쓴다(구현계획에서 정함). 그래야 기존 X1~X3, S4·S5, L1~L5가 최종 결과(누가 확정됐는지, 확정 인원, 알림)를 계속 검증한다. 바뀌는 것은 스텁뿐이다(`findFirst…` → `Limit` 조회)
  - 취소 경로에 X5를 추가한다. 1순위가 비활성이면 취소되고 2순위가 확정된다
  - X6 (최종 검토 W1): 불변식이 깨진 회차(정원 3, 확정 2, 대기 2)에서 확정자가 취소하면 빈자리 2가 모두 채워진다

### Repository (H2)
- WL4 `@EntityGraph`: 대기자 3명을 읽고 `employee.isActive()`를 볼 때 SQL이 1개(Hibernate 통계)

### 통합 (`@SpringBootTest`, H2) — `InactiveWaitlistIntegrationTest` (신규)
- IA1 정원 1 가득 + 대기 [X, A], X를 `deactivate` → 확정자 취소 → X `CANCELLED`, A `CONFIRMED`, 확정 1, 알림은 A만
- IA2 정원 2 가득 + 대기 [X, A, B], X 비활성 → 정원 4로 수정 → X 취소, A·B 확정, 확정 4
- IA3 정원 1 가득 + 대기 [X]만, X 비활성 → 확정자 취소 → X 취소, 확정 0, 알림 0
- IA4 X가 1순위가 아닐 때(빈자리 1, 대기 [A, X]) → A만 확정, X는 `WAITING`이고 대기 순번 1

### 회귀
- 기존 `EnrollmentServiceTest`, `WaitlistPromotionIntegrationTest`(I1~I5), `EnrollmentConcurrencyTest`(N1~N7·C1~C4·G1~G3)는 모두 그대로 통과해야 한다
- 동시성 시나리오는 새로 추가하지 않는다. 새 동시 쓰기 경로가 없기 때문이다(5장)

### 변이 확인
- `isActive` 검사를 지우면 PR2~PR4와 IA1~IA3이 실패해야 한다
- 4단계 반복을 지우면 PR3이 실패해야 한다
- `@EntityGraph`를 지우면 WL4가 실패해야 한다

## 8. 질문

| # | 질문 | 선택지 | 제안 |
|---|---|---|---|
| Q1 | 승급 차례가 된 비활성 대기자 | A. 그 신청을 **취소**하고 다음 사람으로 넘어간다 / B. `WAITING`으로 두고 건너뛴다 / C. 지금처럼 승급한다(알림만 막는다) | **A**. B는 "빈자리 + 대기자"를 만들어 D-41 불변식을 깨고 대기 순번도 어긋난다. C는 쓰지 못하는 자리를 차지한다 |
| Q2 | 사용자 비활성화 API | A. **이번 범위 밖** (승급 규칙만) / B. 관리자 비활성화 API를 함께 만들고, 비활성화할 때 열린 신청도 정리한다 | **A**. 비활성화는 인사 연동 방식이 정해져야 결정할 수 있다. 승급 규칙은 어떤 방식이 와도 필요한 안전망이다. B는 나중에 따로 결정한다(5장의 틈도 그때 닫는다) |
| Q3 | 이미 `CONFIRMED`인 비활성 사용자 | A. **이번 범위 밖** (자리 유지) / B. 승급이 일어날 때 함께 취소한다 | **A**. 확정자를 바꾸는 일은 승급 규칙이 아니라 비활성화 정책(Q2-B)이 할 일이다 |
| Q4 | 대기 순번 계산(`countWaitingAhead`, 내 신청 내역, 명단)에서 비활성 대기자 | A. **지금처럼 센다** / B. 빼고 센다 | **A**. 차례가 오면 취소되므로 순번은 줄기만 하고 늘지 않는다. B를 하려면 세 쿼리 모두에 사용자 조인이 필요하고, D-36의 "세 비교식은 같아야 한다"를 함께 바꿔야 한다 |

## 9. 결정 사항 기록 (승인 시)
- **D-46**: 자동 승급 시 비활성 대기자 처리 — Q1~Q4 결과, `WaitlistPromoter`로 일원화, 5장의 알려진 틈
- **D-37**: 후속 과제 문구 "비활성 대기자 처리"를 "D-46으로 해결"로 고친다. 확정자 처리와 비활성화 기능은 후속 과제로 남긴다(Q2, Q3)
- **D-42**: 기록하지 않는 경우에 "비활성 대기자 자동 취소"를 추가한다
