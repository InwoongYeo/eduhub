# 설계명세: 사용자 비활성화 (D-46 Q2·Q3, D-66 미결)

- 상태: **완료** (2026-12-09 승인, Q1~Q6 제안대로. 결정 D-68)
  - 최종 검토 반영(설계에 더함): `markInactive`가 요청자·대상 행을 id 오름차순으로 잠그고 요청자가 활성 ADMIN인지 다시 본다(403 G003), `cleanUpSession`은 회차 잠금 뒤 대상이 다시 활성이면 건너뛴다, 조정자는 바깥 트랜잭션 안에서 호출하면 거절한다
  - 알려진 예외: 비활성화보다 먼저 커밋된 승급·확정은 대상에게 알림이 남는다(3절 "알림 없음"의 예외), `keptStarted`에 시작 전 `CLOSED` 회차 포함
  - 검증: `spotlessCheck test jacocoTestCoverageVerification` 통과, 테스트 443개 실패 0(건너뜀 1: 기존 심볼릭 링크 테스트). MySQL 동시성 UC1·UC2 각 40회 통과, 교착 0(UC1 실제 경합 5/40, UC2 세 순서 모두 관찰). 변이 확인(최종 검토): `enroll`의 FOR SHARE 제거 → UC1 실패, `cleanUpSession`의 신청 읽기를 회차 잠금 앞으로 → UC1·UC2 실패
- 브랜치: `feat/user-deactivation` (main e47c0fc에서 분기)
- 구현계획: 승인 뒤 `docs/plans/user-deactivation.md`
- 관련: D-02(취소 기한), D-21(확정 인원), D-35(잠금 순서), D-36(스냅숏 전제), D-37·D-41·D-46(승급, `WaitlistPromoter`), D-42(알림), D-44(관리자 API 경로), D-49(쿠키 세션), D-66(토큰 반영·로그인 제한 미결), NFR-01, NFR-03

## 1. 문제

`users.active`는 있지만 바꾸는 방법이 없다(`User.deactivate()`는 테스트·초기 데이터만 쓴다). 지금 `active`를 보는 곳은 로그인, `/auth/me`, 신청(`enroll`), 승급(`WaitlistPromoter`) 네 곳뿐이다.

| 남은 틈 | 결과 |
|---|---|
| 비활성화 API가 없다 (D-46 Q2) | 퇴사·휴직자를 막을 수 없다 |
| 비활성 사용자의 확정 신청이 남는다 (D-46 Q3) | 자리를 차지한 채 남고 대기자가 승급하지 못한다 |
| 발급된 토큰(1h)은 비활성화·역할 변경과 상관없이 통한다 (D-66) | 비활성화된 관리자가 만료 전까지 명단·수료·과정 수정을 할 수 있다 |
| 승급 트랜잭션의 스냅숏 뒤 비활성화는 보지 못한다 (D-46 알려진 틈) | 비활성 확정자가 생길 수 있다 |

## 2. 범위

| 이번에 한다 | 하지 않는다 |
|---|---|
| 관리자 사용자 목록·비활성화·재활성화 API | 인사 시스템 연동(일괄 동기화) — 방식이 정해지면 같은 서비스를 부른다 |
| 비활성화할 때 시작 전 회차의 열린 신청(확정·대기) 취소와 빈자리 승급 | 사용자 생성·수정·역할 변경 API |
| 인증된 요청마다 사용자 활성 여부·역할을 DB로 확인 (토큰 즉시 무효화) | 로그인 시도 횟수 제한 (Q5, 별도 작업 제안) |
| 관리자 사용자 관리 화면 (Q4에 따라 이번 또는 다음 PR) | 재활성화 때 취소된 신청 복구 |

## 3. API

모두 ADMIN 전용(`/api/v1/admin/**`, D-44). 응답 오류는 `{code, message, timestamp}`.

| 메서드·경로 | 요청 | 응답 | 오류 |
|---|---|---|---|
| `GET /api/v1/admin/users?keyword=&active=&page=&size=` | `keyword`(이름·이메일 부분 일치, 100자), `active`(생략하면 전체), 페이지(기본 20, 최대 100, 정렬 `id`·`name`·`email`만) | `PageResponse<AdminUserResponse>`: `{id, email, name, role, active, createdAt}` | 400 G001 |
| `POST /api/v1/admin/users/{userId}/deactivate` | 본문 없음 | 200 `DeactivationResponse`: `{userId, active:false, cancelledConfirmed, cancelledWaiting, keptStarted}` | 404 U001 사용자 없음, 409 U002 자기 자신 |
| `POST /api/v1/admin/users/{userId}/activate` | 본문 없음 | 200 `AdminUserResponse` | 404 U001 |

- 새 오류 접두어 `U`(사용자): `U001 USER_NOT_FOUND`(404), `U002 SELF_DEACTIVATION`(409, "자기 계정은 비활성화할 수 없습니다.")
- **멱등:** 이미 비활성인 사용자를 다시 비활성화하면 정리만 다시 돈다(남은 열린 신청이 있으면 취소). 중간 실패 뒤 다시 누르면 마저 정리된다
- `keptStarted`: 이미 시작했거나 종료된 회차의 확정·대기 신청 수(건드리지 않음, Q3)
- 비활성화된 사람에게 알림은 남기지 않는다(D-42). 승급된 대기자에게는 기존대로 승급 알림이 남는다

## 4. 동작

### 4-1. 비활성화 (`enrollment.service.EmployeeDeactivationService`)

트랜잭션을 나눈다. 한 트랜잭션에서 여러 회차를 잠그면 잠금 순서·시간이 길어지고, 회차 하나의 실패가 전체를 되돌린다.

1. **T1 (사용자):** `users` 행을 `PESSIMISTIC_WRITE`로 읽고 `active=false`로 커밋한다. 자기 자신이면 U002
2. **후보 조회 (T1 커밋 뒤):** 이 사용자의 `CONFIRMED`·`WAITING` 신청이 있는 회차 ID 목록(오름차순)
3. **T2…Tn (회차마다 하나씩, `REQUIRES_NEW`):** `findByIdForUpdate(sessionId)`로 회차를 잠근 뒤 그 사용자의 신청을 읽는다(잠금 뒤 첫 일반 읽기, D-36 스냅숏 전제)
   - 시작 전이고 `OPEN`이면: 확정이면 `cancel()` → `releaseSeat()` → `WaitlistPromoter.fillVacancies(session)`, 대기면 `cancel()`
   - 시작했거나 `CLOSED`면: 그대로 둔다(`keptStarted`, 수료 처리·명단 기록 유지)
   - 이미 `CANCELLED`·`COMPLETED`면 건너뛴다
4. INFO 로그: `userId`·취소 건수만(개인정보 없음)

잠그는 것은 회차 한 개씩이고 과정 행은 잠그지 않으므로 D-35 순서(과정 → 회차)와 교착하지 않는다.

### 4-2. 동시성 틈 닫기

| 경쟁 | 처리 |
|---|---|
| 신청(`enroll`)이 비활성화 커밋 직전에 활성으로 읽고, 후보 조회 뒤에 커밋 | `enroll`이 회차 잠금 뒤 사용자를 **`PESSIMISTIC_READ`(FOR SHARE)** 로 읽는다. T1이 먼저면 enroll은 T1 커밋을 기다려 비활성을 보고 401로 거절, enroll이 먼저면 T1이 enroll 커밋을 기다리므로 후보 조회가 그 신청을 본다. T1은 사용자 행만 잠그므로 회차 잠금과 순환이 없다 |
| 승급(`fillVacancies`)이 스냅숏에서 활성으로 보고 승급 (D-46 알려진 틈) | 그 사람의 `WAITING` 행은 이미 커밋돼 있어 후보에 들어간다. 해당 회차 Tn은 승급 트랜잭션이 끝날 때까지 기다린 뒤 `CONFIRMED`를 보고 취소·재승급한다 |
| 같은 사용자를 두 관리자가 동시에 비활성화 | T1의 사용자 행 잠금으로 직렬화, 회차 단계는 상태를 다시 보므로 두 번 취소하지 않는다 |

### 4-3. 토큰 즉시 반영 (`global.security`)

- `jwtAuthenticationConverter`를 바꿔 JWT 검증 뒤 `UserRepository.findById(subject)`(PK 조회 1개)로 사용자를 읽는다
  - 없거나 비활성이면 `InvalidBearerTokenException` → 기존 진입점이 401 G002
  - 권한은 토큰의 `role` 클레임 대신 **DB의 역할**로 만든다(역할 변경도 바로 반영)
- 공개 경로(과정 목록 등)에서 쿠키는 읽지 않으므로(D-49) 웹 화면의 요청은 SQL이 늘지 않는다. NFR-02 과정 목록 SQL 수는 그대로다. `Authorization: Bearer` 헤더는 공개 경로에서도 검증하므로(지금과 같음), 헤더를 붙인 요청은 PK 조회 1개가 늘고 비활성 사용자면 401이다(T2 검토 경고 2, 테스트로 고정)
- 로그아웃은 지금처럼 쿠키만 지운다. 탈취된 토큰의 강제 만료(토큰 버전)는 하지 않는다(Q6)

### 4-4. 재활성화

`active=true`만 바꾼다. 취소된 신청은 복구하지 않는다(다시 신청하면 D-02 재신청 규칙으로 맨 뒤).

## 5. 스키마

변경 없음. `users.active`가 이미 있다. 목록 검색용 인덱스는 사용자 수가 적어(사내) 두지 않는다.

## 6. 테스트 시나리오

| ID | 종류 | 시나리오 | 기대 |
|---|---|---|---|
| UD1 | 단위 | 시작 전 회차 확정 1건 + 대기 1건 | 둘 다 CANCELLED, 확정 회차는 `fillVacancies` 호출, 응답 `1/1/0` |
| UD2 | 단위 | 시작한 회차 확정, 종료 회차 대기 | 그대로, `keptStarted=2` |
| UD3 | 단위 | 자기 자신 | 409 U002, 아무것도 안 바뀜 |
| UD4 | 단위 | 없는 사용자 | 404 U001 |
| UD5 | 단위 | 이미 비활성 + 남은 확정 1건 | 정리만 다시 돌아 취소 |
| UD6 | 통합(H2) | 비활성화 → 그 회차 대기 1순위 승급, 승급 알림 1건, 비활성화된 사람 알림 0건, 확정 인원 유지 | JDBC로 실제 상태 확인 |
| UD7 | 통합 | 비활성화된 사용자의 기존 토큰(쿠키·Bearer)으로 보호 API | 401 G002 |
| UD8 | 통합 | DB 역할이 EMPLOYEE인데 토큰 `role=ADMIN` | 관리자 API 403 |
| UD9 | 통합 | 목록 검색(keyword·active), 정렬 허용 목록 밖 400, EMPLOYEE 403 | |
| UD10 | 통합 | 재활성화 뒤 로그인 성공, 취소된 신청은 CANCELLED 그대로 | |
| UC1 | MySQL 동시성 | 같은 회차에 신청 N건과 그중 한 사람 비활성화를 동시에 | 그 사람의 열린 신청 0건, 확정 인원 = 실제 확정 행 수, 정원 이하 |
| UC2 | MySQL 동시성 | 확정자 취소(승급 발생)와 1순위 대기자 비활성화를 동시에 | 비활성 확정자 0명, 확정 인원 일치 |
| 회귀 | | `EnrollmentConcurrencyTest` N·C·P·G, D-46 IA1~IA4, 과정 목록 SQL 수(`CourseListQueryCountTest`) | 기대값 그대로 |

## 7. 질문 (제안)

| # | 질문 | 선택지 | 제안 |
|---|---|---|---|
| Q1 | 비활성화 방식 | A. 관리자 API(인사 연동은 나중에 같은 서비스 사용) / B. 인사 연동 먼저 | **A** |
| Q2 | 이미 확정된 신청 (D-46 Q3) | A. 시작 전 회차만 취소·승급, 시작·종료 회차는 유지 / B. 모두 유지 / C. 모두 취소 | **A**. 시작한 회차는 출석·수료 기록이므로 건드리지 않는다 |
| Q3 | 토큰 반영 | A. 요청마다 DB 확인(PK 1개) / B. 토큰 만료 단축 + 토큰 버전 | **A**. 사내 규모에서 비용이 작고 역할 변경도 함께 해결된다 |
| Q4 | 관리자 화면 | A. 이번 PR은 백엔드만, 화면(course-mfe "사용자" 탭)은 다음 PR / B. 함께 | **A**. 한 PR이 여러 계층·1,000줄을 넘지 않게 |
| Q5 | 로그인 시도 제한 (D-66) | A. 별도 작업 / B. 이번에 함께 | **A**. 비활성화와 독립적이다 |
| Q6 | 자기 자신 비활성화 | A. 막는다(U002) / B. 허용 | **A**. 마지막 관리자 잠김 방지 |

## 8. 문서 변경 (구현 때)

- `docs/requirements.md`: 새 D-번호(D-68), D-46 Q2·Q3를 "D-68로 해결", D-66 미결 중 토큰 반영 해결 표시
- `backend/CLAUDE.md`: 인증 절(요청마다 DB 확인), 오류 접두어 `U`, `enroll`의 사용자 FOR SHARE 전제
- 루트 `CLAUDE.md` 진행 상태: NFR-03(D-66)·동시 부하(D-67)·비활성화
