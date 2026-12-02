# 설계명세: 회차 명단·수료 처리 화면 (FR-08 UI)

- 상태: **완료** (2026-12-02 승인, 구현·브라우저 확인)
- 브랜치: `feature/fr-08-roster-ui`
- 관련: FR-08(관리자 회차별 명단 조회·수료 처리), NFR-03(권한), NFR-04, D-03, D-22, D-24, D-38(관리 화면·인증·후속 과제), D-44(명단·수료 API), D-45(시작 이후 회차 수정 금지), D-47(임직원 화면에서 검증한 패턴)

## 1. 현재 상태

- 백엔드는 끝났다 (D-44). 이번 작업에 **백엔드·스키마 변경 없음**
  - `GET /api/v1/admin/sessions/{sessionId}/roster` → `RosterResponse`
    - 회차 정보: `sessionId`, `courseTitle`, `sessionNo`, `startsAt`, `endsAt`, `location`, `sessionStatus`, `capacity`, `confirmedCount`
    - `confirmed[]`(CONFIRMED·COMPLETED, 신청순), `waiting[]`(WAITING, 대기 순번순). CANCELLED는 없음
    - 항목 `RosterEntry`: `enrollmentId`, `employeeId`(사번으로 씀), `name`, `email`, `status`, `appliedAt`, `waitingNo`
  - `POST /api/v1/admin/sessions/{sessionId}/completions` `{ employeeIds }` → 200 `CompletionResponse { completed: number[], failed: [{ employeeId, reason }] }` (부분 성공)
    - 사유: `NOT_ENROLLED`, `WAITING`, `CANCELLED`, `ALREADY_COMPLETED`
    - 오류: 400 G001(0개 또는 200개 초과), 404 C002(회차 없음), 409 E007(회차 시작 전), 401·403
  - 서버가 회차 행을 `PESSIMISTIC_WRITE`로 잠가 두 관리자가 동시에 처리해도 한쪽만 `completed`에 들어간다
- 생성 클라이언트: `AdminEnrollmentApi.roster(sessionId)`, `AdminEnrollmentApi.complete(sessionId, completionRequest)`
- `course-mfe` 관리 탭(D-38): 과정 목록 → 과정 상세 대화상자(`CourseDetailDialog`)의 회차 표에 [수정] [종료]가 있다. 명단·수료 화면은 없다
- `course-mfe`의 인증 오류 처리는 **401만** 로그인 화면으로 보낸다(`isUnauthorized`). 403은 D-38 후속 과제로 남아 있다

## 2. 범위

| 포함 | 제외 |
|---|---|
| 과정 상세 회차 표의 [명단] → 명단 대화상자 | 백엔드·API 변경 |
| 명단: 회차 정보 요약, 확정·수료자 표, 대기자 표 | 수료 취소, 수료 일시·수료증 (D-44 범위 밖) |
| 확정자 선택 → 수료 처리(확인 대화상자) → 결과 표시 | 명단 내보내기(CSV), 검색·페이지 |
| course-mfe 전체에서 **403도 로그인 화면으로** (D-38 후속, Q5) | D-38의 다른 후속 과제(분류 Select 보정, 마지막 페이지 보정 등) |
| | shell·Module Federation 연결 (다음 작업) |

## 3. 화면 구조 (Q1)

```text
과정 상세 대화상자 (기존)
 └ 회차 표: 번호 · 일정 · 장소 · 정원 · 남은 자리 · 상태 · [명단] [수정] [종료]
              └ [명단] → 명단 대화상자 (회차가 종료돼도 열 수 있다)

명단 대화상자 (새로 만듦, maxWidth="md")
 ├ 제목: "{과정 제목} {n}회차 명단"
 ├ 요약: 일정 · 장소 · 상태 칩 · 확정 {confirmedCount}/{capacity}명 · 대기 {waiting.length}명
 ├ 안내(시작 전): "회차 시작 후 수료 처리할 수 있습니다." (info Alert)
 ├ 처리 결과 Alert (수료 처리 뒤, 4장)
 ├ 확정·수료자 표: [☐ 전체] · 사번 · 이름 · 이메일 · 신청 일시 · 상태 칩(확정/수료)
 │   └ 체크박스는 CONFIRMED 행만. COMPLETED 행은 체크박스 자리를 비운다
 ├ 대기자 표: 순번 · 사번 · 이름 · 이메일 · 신청 일시 · 상태 칩
 │   └ 시작 전 "대기 n번", 시작 이후 "대기 마감" (D-44 W2, D-47과 같은 표기)
 └ 하단: [선택한 {k}명 수료 처리] [닫기]
```

- 표가 비면 "확정된 신청자가 없습니다." / "대기자가 없습니다."
- 회차 일시(서울 로컬 시각 문자열)는 `formatDateTime`(`value.replace('T', ' ').slice(0, 16)`), 신청 일시(`appliedAt`, UTC Instant)는 `formatInstant`로 브라우저 로컬 시각 `yyyy-MM-dd HH:mm`으로 표시한다
- 명단 대화상자는 `key={sessionId}`로 마운트해 다른 회차를 열면 상태(선택·결과)가 남지 않게 한다

## 4. 수료 처리 흐름 (Q2·Q3·Q4)

1. 관리자가 CONFIRMED 행을 체크한다. 머리글 체크박스는 "선택 가능한 행 전체" 선택·해제(일부 선택이면 indeterminate)
2. [선택한 k명 수료 처리] → 확인 대화상자: "{k}명을 수료 처리합니다. 수료는 취소할 수 없습니다." [닫기] [수료 처리]
3. 확인 → `complete(sessionId, { employeeIds: 선택한 사번 })` (선택 순서가 아닌 표 순서)
4. 응답(200)이면 확인 대화상자를 닫고, 선택을 비우고, 결과 Alert를 표시한다
   - 실패 0건: success "{n}명을 수료 처리했습니다."
   - 실패 있음: warning "{n}명 수료, {m}명 실패" + 실패 목록 "{이름}({사번}): {사유}"
   - 사유 표시: `NOT_ENROLLED` 신청 내역 없음, `WAITING` 대기자, `CANCELLED` 취소된 신청, `ALREADY_COMPLETED` 이미 수료됨. 모르는 값은 원문 그대로
   - 이름은 처리 전 명단에서 찾고, 없으면 사번만
5. 오류(4xx·5xx)면 확인 대화상자 안에 서버 메시지를 Alert로 표시한다 (E007 "…시작 전…" 등 `ErrorResponse.message` 그대로)
6. **성공·실패 모두 명단을 다시 불러온다** (다른 관리자가 먼저 처리했을 수 있음, D-38 후속 "409 뒤 재조회"를 처음부터 반영)

버튼 상태:
- 수료 버튼은 `선택 0명`, `시작 전`, `busy`이면 비활성. `busy = pending || loading` — 처리 뒤 재조회가 끝날 때까지 체크박스·버튼을 막는다 (D-47 W1과 같음)
- 시작 판단은 `startsAt`(서울 로컬 시각 문자열)과 브라우저 현재 시각 비교. **안내일 뿐 최종 판단은 서버**(E007). 브라우저 시간대가 Asia/Seoul이라는 가정은 D-47과 같다
- 대화상자를 연 채 시작 시각이 지나면 다시 열거나 명단을 다시 불러올 때 반영된다(실시간 타이머 없음. 시작 전에 눌러도 서버가 E007로 막는다)
- 200명 초과 선택은 정원이 200을 넘는 회차에서만 생긴다. 이때 버튼을 비활성화하고 "한 번에 200명까지 처리할 수 있습니다." 안내 (Q6)
- 확인 대화상자는 요청 중 닫히지 않는다(`onClose` 막음, 버튼 비활성)

## 5. 인증 (Q5)

- 명단·수료 API는 `/api/v1/admin/**`(ADMIN만, D-44). 토큰은 기존 관리자 토큰(`eduhub.adminToken`, D-38)
- `api/apiError.ts`의 `isUnauthorized`를 **401 또는 403**으로 넓힌다 → 기존 훅(`useAdminCourses`, `useCourseDetail`, `useCourseMutations`)과 새 훅이 모두 토큰을 지우고 로그인 화면으로 보낸다 (D-38 후속 "403이면 로그인 화면으로" 처리). 이름은 의미에 맞게 `isAuthError`로 바꾸고 호출부를 함께 고친다(enrollment-mfe와 같은 이름)
- 로그인 화면은 ADMIN이 아닌 역할을 이미 거부하므로(D-38) 403은 "토큰은 있지만 관리자가 아님"(역할이 바뀐 경우)뿐이다
- **가정**: 백엔드의 403은 보안 계층의 G003뿐이다. 업무 규칙 위반에 403을 쓰는 API가 생기면 `isAuthError`를 오류 코드(G003) 기준으로 바꿔야 한다

## 6. 프론트 구조 (frontend/CLAUDE.md 규칙)

| 위치 | 내용 |
|---|---|
| `src/api/courseApi.ts` | `adminEnrollmentApi = new AdminEnrollmentApi(new Configuration({ basePath: '', accessToken: () => getToken() ?? '' }))` 추가 (인스턴스는 여기서만) |
| `src/api/apiError.ts` | `isUnauthorized` → `isAuthError`(401·403) |
| `src/domain/rosterView.ts` (새) | 순수 함수: `isStarted(startsAt, now)`, `selectableIds(roster)`(CONFIRMED 사번), `failureReasonLabel(reason)`, `entryStatusLabel(entry, started)`, `summarizeCompletion(result, roster)`, `parseLocalDateTime(value)`, `formatDateTime(value)`, `formatInstant(value)`, 상수 `MAX_COMPLETIONS = 200` |
| `src/hooks/useRoster.ts` (새) | `(sessionId, onAuthError)` → `{ data, loading, error, reload }`. 늦은 응답 무시, `sessionId`가 바뀌면 이전 데이터 숨김 |
| `src/hooks/useCompletion.ts` (새) | `(onAuthError)` → `{ complete(sessionId, ids): Promise<CompletionResponse \| null \| undefined>, pending, error, clearError }` — 성공이면 응답, 실패면 `null`, 진행 중이라 무시하면 `undefined`. `useRef` 진행 중 가드로 빠른 두 번 클릭 무시 |
| `src/components/RosterDialog.tsx` (새) | 3·4장 화면. 훅만 쓰고 API를 직접 부르지 않는다 |
| `src/components/CourseDetailDialog.tsx` | 회차 행에 [명단] 버튼, `RosterDialog` 열기·닫기 상태 |
| `src/components/ConfirmDialog.tsx` | `cancelLabel`(기본 "취소") 선택 prop과 `confirmColor` 추가 — 수료 확인은 "닫기" / 기본 색 버튼. `confirmDisabled`(확인 버튼만 비활성) 추가 — 명단 재조회 중에는 [수료 처리]만 막고 [닫기]·Esc는 허용(최종 검토 W1-b) |

- 새 의존성 없음 (MUI·생성 클라이언트만)
- 생성 클라이언트를 다시 만들 필요 없음 (`AdminEnrollmentApi`가 이미 있다. `npm run generate:api` 결과에 포함)

## 7. 데이터 정합성·동시성

- 수량 변경 없음(수료해도 `confirmedCount` 그대로, D-44). 잠금은 서버 몫이고 화면은 다음만 지킨다
  - 중복 제출 방지: `useRef` 가드 + `pending` 동안 버튼 비활성
  - 처리 뒤 항상 재조회, 재조회가 끝날 때까지 `busy`
  - 두 관리자가 같은 사원을 처리하면 나중 쪽은 `ALREADY_COMPLETED` 실패로 보이고 재조회로 "수료" 칩이 된다
- 선택 상태는 **수료 성공 뒤 비운다**. 실패 뒤에는 유지하되 재조회한 명단의 선택 가능 행(CONFIRMED)과 교집합만 쓴다. 재조회로 선택이 0명이 되면 확인 대화상자를 닫는다(T4 검토 W1)
- 처리·재조회 중(`busy`)에는 확인 대화상자의 [수료 처리]를 막는다(T4 검토 W1·W2). 명단 대화상자의 닫기([닫기]·Esc)는 **수료 요청 중에만** 막고, 명단을 불러오는 중에는 막지 않는다(최종 검토 W1: 첫 조회가 멈추면 빠져나갈 수 없음). 새 처리를 시작하면 이전 결과 Alert를 지운다(W3)

## 8. 테스트

| 종류 | 대상 |
|---|---|
| 순수 함수 | `isStarted` 경계(정각 = 시작), `selectableIds`가 CONFIRMED만, 사유 라벨·모르는 값, `entryStatusLabel` 시작 전/후, `summarizeCompletion` 이름 찾기·없으면 사번 |
| `useRoster` (API mock) | sessionId 전달, 성공 데이터, 실패 메시지, 401·403이면 토큰 삭제 + `onAuthError`, sessionId 변경 시 늦은 응답 무시, `reload` |
| `useCompletion` | `employeeIds` 그대로 전달·응답 반환, 오류 메시지(E007), 401·403 처리, 진행 중 재호출 무시 |
| `apiError` | `isAuthError` 401·403 true, 409·undefined false |
| `RosterDialog` (훅 mock) | 요약·두 표 표시, 빈 표 문구, COMPLETED 행 체크박스 없음, 시작 전 안내·버튼 비활성, 전체 선택/해제·indeterminate, 확인 → `complete` 호출 인자, 결과 Alert(성공·부분 실패 사유 라벨), 오류 Alert, 처리 후 reload 호출, busy 동안 비활성, 대기 마감 표시, 200명 초과 안내 |
| `CourseDetailDialog` | [명단] 클릭 → 명단 대화상자 열림, 종료 회차도 열림 |
| 기존 테스트 | `isUnauthorized` 이름 변경 반영, 403 시 로그인 화면 이동 1건 추가 |
| 직접 확인 | 백엔드(9080)·course-mfe(3001, `EDUHUB_API_TARGET`)에서 관리자 로그인 → 과정 상세 → [명단]. local 초기 데이터에 시작 이후 회차가 없으면 확인용 회차가 필요하다(8-1) |

### 8-1. 직접 확인용 데이터

- D-45로 API에서는 과거 시작 회차를 만들 수 없다. local H2 초기 데이터(`LocalDataInitializer`)에 시작 이후·확정자가 있는 회차가 있는지 계획 단계에서 확인한다
- 없으면 두 가지 중 하나: (a) 초기 데이터에 "이미 시작한 회차 + 임직원 확정 신청"을 추가(local 전용, 백엔드 소폭 변경), (b) 시작 전 회차로 "시작 전 안내·버튼 비활성"과 E007만 확인하고, 수료 성공은 화면 테스트로만 확인. **제안: (a)** — 수료 흐름을 실제로 한 번은 봐야 한다 (Q7)
- 확인 결과(계획 단계): 초기 데이터는 미래 회차만 있고 신청이 없다. 컨트롤러 테스트가 과정 3개·자바 기초 회차 2개·기존 두 임직원의 "신청 없음"에 의존하므로, **신임 팀장 리더십 2회차(어제 시작)**를 추가하고 신청은 **로그인할 수 없는 명단 확인용 임직원**(무작위 비밀번호)으로만 만든다

## 9. 위험과 확인할 점

| 위험 | 대응 |
|---|---|
| 브라우저 시각과 서버 시각 차이로 버튼 상태가 틀림 | 안내일 뿐, 서버 E007이 최종. 오류 메시지 표시 + 재조회 |
| `isUnauthorized` → `isAuthError` 이름 변경이 여러 파일에 걸침 | 호출부 3곳(훅) + 테스트. 타입체크로 누락 확인 |
| 대화상자 3겹(상세 → 명단 → 확인) 포커스·Esc 동작 | MUI 중첩 Dialog는 맨 위만 Esc로 닫힘. 테스트에서 확인 대화상자 닫기 후 명단 유지 확인 |
| 명단이 커서 표가 길어짐 | 정원 + 대기자 수로 제한(D-44). 대화상자 스크롤로 충분, 페이지 없음 |

## 10. 질문과 결정 (2026-12-02 개발자 승인: 모두 제안대로)

| # | 질문 | 제안 |
|---|---|---|
| Q1 | 명단 화면 위치 | **과정 상세 회차 행의 [명단] → 명단 대화상자**. 별도 탭·라우팅은 shell 연결 때 |
| Q2 | 선택 방식 | **CONFIRMED 행 체크박스 + 머리글 전체 선택**, 확인 대화상자 뒤 처리 (수료는 되돌릴 수 없음) |
| Q3 | 결과 표시 | **명단 위 Alert**(성공 수, 실패 목록과 한국어 사유) + 명단 재조회 |
| Q4 | 시작 전 회차 | 명단은 보이고 **체크박스·수료 버튼 비활성 + 안내**. 서버 E007도 처리 |
| Q5 | D-38 후속 과제 | **403 → 로그인 화면만 이번에 반영**(새 API도 403을 쓰므로). 분류 Select·페이지 보정 등은 별도 |
| Q6 | 200명 제한 | 초과 선택 시 버튼 비활성 + 안내 (나눠 보내지 않음) |
| Q7 | 직접 확인 데이터 | **local 초기 데이터에 시작 이후 회차 + 확정 신청 추가** (8-1 (a)) |

## 11. 결정 사항 기록 (승인 시)

- D-48: 회차 명단·수료 처리 화면 (Q1~Q7), D-38 후속 과제 중 "403이면 로그인 화면" 완료 표시
