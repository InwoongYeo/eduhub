# 구현계획: 회차 명단·수료 처리 화면 (FR-08 UI, course-mfe)

- 설계: `docs/design/roster-ui.md` (2026-12-02 승인, D-48)
- 브랜치: `feature/fr-08-roster-ui`
- 상태: **완료** (2026-12-02 승인·구현. T1~T4 implementer → reviewer, 경고 수정 1회씩)

| 작업 | 담당 | 완료 명령 |
|---|---|---|
| T1 local 초기 데이터: 시작한 회차 + 명단 확인용 신청 (Q7) | implementer → reviewer | `.\gradlew.bat test`(전체: 초기 데이터에 기대는 테스트가 많음), `.\gradlew.bat spotlessCheck` |
| T2 API 인스턴스·인증 오류(403)·순수 함수 | implementer → reviewer | `npm test -w apps/course-mfe`, `npm run typecheck -w apps/course-mfe` (`frontend/`에서) |
| T3 훅 `useRoster`·`useCompletion` | implementer → reviewer | 같음 |
| T4 화면: `RosterDialog`, `ConfirmDialog` 확장, 상세 대화상자 [명단] | implementer → reviewer | 같음 + `npm run build -w apps/course-mfe`, `npm test`(전체) |
| T5 문서 | 메인 | — |
| T6 실제 화면 확인 | 메인 + **개발자** | 백엔드 9080, course-mfe 3001(`EDUHUB_API_TARGET=http://localhost:9080`) |

순서: T1 → T2 → T3 → T4 → T5 → T6. T1(백엔드)과 T2~T4(프론트)는 파일이 겹치지 않지만 T6에 둘 다 필요하다.

---

## T1. local 초기 데이터 (백엔드, Q7)

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/eduhub/global/init/LocalDataInitializer.java` | 생성자에 `EnrollmentRepository` 추가. `run` 끝에 `addStartedSessionWithRoster(leadership)` 호출 |

`addStartedSessionWithRoster(Course leadership)`:
1. 회차: `CourseSession.create(leadership, 2, 어제 09:00, 어제 18:00, "연수원 B동", 3)` 저장 (팩토리는 시작 시각을 검사하지 않음, D-45)
2. 명단 확인용 임직원 4명: `User.create("roster1@eduhub.local" … "roster4@eduhub.local", passwordEncoder.encode(UUID.randomUUID().toString()), "박명단"/"최명단"/"정명단"/"한명단", Role.EMPLOYEE)` — **무작위 비밀번호라 로그인할 수 없다**(비밀 값 아님, 설정·환경 변수 추가 없음)
3. 앞의 3명: `session.reserveSeat()`가 true인지 확인 후 `Enrollment.create(user, session, EnrollmentStatus.CONFIRMED)` 저장 → `confirmedCount` 3 = 정원
4. 4번째: `Enrollment.create(user, session, EnrollmentStatus.WAITING)` 저장 (시작 이후 남은 대기 → 화면 "대기 마감")
5. 저장 순서대로 `appliedAt`이 커지게 한다(`create`가 `Instant.now()`를 쓰므로 순서대로 저장하면 충분. 같은 값이 걱정되면 `appliedAt` 인자를 받는 기존 생성 경로가 있는지 보고 쓴다)

- 클래스 Javadoc에 "명단 확인용 시작한 회차(리더십 2회차)와 로그인 불가 임직원 4명" 한 줄 추가. **기존 두 임직원(김사원·이사원)에게는 신청을 만들지 않는다** — `EnrollmentControllerTest`가 seed 임직원의 내 신청 내역 건수(예: 1건)를 기대한다
- 과정 수(3)·자바 기초 회차 수(2)는 바뀌지 않는다(`CourseControllerTest`)
- 테스트: 새 테스트는 만들지 않는다(초기 데이터). 대신 **전체 테스트 통과**로 기존 테스트가 깨지지 않음을 확인한다. 깨지는 테스트가 있으면 테스트를 고치지 말고 보고한다(초기 데이터 설계를 다시 정한다)
- 확인: 리더십 1회차 남은 자리·리더십 과정 목록 건수 등 기존 단언이 영향을 받지 않는지 `grep -rn "리더십" backend/src/test`로 확인

## T2. API 인스턴스·인증 오류·순수 함수 (`frontend/apps/course-mfe/src`)

| 파일 | 변경 |
|---|---|
| `api/courseApi.ts` | `import { AdminEnrollmentApi, … }`, `export const adminEnrollmentApi = new AdminEnrollmentApi(new Configuration({ basePath: '', accessToken: () => getToken() ?? '' }))` + 주석 "명단·수료 (D-44, `/api/v1/admin/**`)" |
| `api/apiError.ts` | `isUnauthorized` → **`isAuthError(e) = status === 401 \|\| status === 403`** (주석: D-48, 403도 로그인 화면) |
| `hooks/useAdminCourses.ts`, `hooks/useCourseDetail.ts`, `hooks/useCourseMutations.ts` | import·호출을 `isAuthError`로. 동작: 403이면 토큰 삭제 + `unauthorized` |
| `api/apiError.test.ts` (새) | `isAuthError` 401·403 true, 409·500·undefined·response 없음 false. `messageOf` 메시지 있음/없음/빈 문자열 |
| 기존 훅 테스트 1곳 이상 | 403이면 `unauthorized`가 true이고 토큰이 지워진다 (`useCourseDetail.test.ts`에 1건 추가) |
| `domain/rosterView.ts` (새) | 아래 순수 함수 |
| `domain/rosterView.test.ts` (새) | 아래 케이스 |

`domain/rosterView.ts` (타입은 `@eduhub/api-client`의 `RosterResponse`, `RosterEntry`, `CompletionResponse`):

| 함수 | 동작 |
|---|---|
| `parseLocalDateTime(value: string): Date` | `"2026-12-01T09:00:00"`(초·소수 있거나 없음)을 정규식으로 나눠 `new Date(y, m-1, d, h, mi, s)`(브라우저 로컬 = 서울 가정, D-47). 형식이 틀리면 `NaN` 날짜 |
| `isStarted(startsAt: string \| undefined, now: Date): boolean` | `startsAt` 없거나 잘못되면 false. `now >= 시작`이면 true(정각 = 시작, E007 경계와 같음) |
| `selectableIds(roster): number[]` | `confirmed` 중 `status === 'CONFIRMED'`인 `employeeId`, 표 순서 |
| `MAX_COMPLETIONS = 200` | |
| `failureReasonLabel(reason: string): string` | `NOT_ENROLLED` 신청 내역 없음, `WAITING` 대기자, `CANCELLED` 취소된 신청, `ALREADY_COMPLETED` 이미 수료됨, 그 밖은 원문 |
| `entryStatusLabel(entry, started): string` | CONFIRMED 확정, COMPLETED 수료, WAITING → 시작 전 `대기 {waitingNo}번`, 시작 이후 `대기 마감` |
| `summarizeCompletion(result, roster): { severity: 'success' \| 'warning'; message: string; failures: string[] }` | 실패 0 → success `"{n}명을 수료 처리했습니다."`. 있으면 warning `"{n}명 수료, {m}명 실패"`, `failures` = `"{이름}({사번}): {사유 라벨}"`(이름은 roster의 confirmed+waiting에서 사번으로 찾고, 없으면 `"사번 {id}: {사유}"`) |
| `formatInstant(value?: string)` | `appliedAt`(UTC Instant, `Z`)을 브라우저 로컬 `YYYY-MM-DD HH:mm`로. 없거나 잘못되면 `''` |
| `formatDateTime(value?: string)` | 기존 `CourseDetailDialog`의 것과 같은 동작. 여기로 옮기고 `CourseDetailDialog`는 이것을 import |

테스트(`rosterView.test.ts`): 시작 1초 전 false / 정각 true / 이후 true / undefined·잘못된 형식 false, 초 없는 형식 파싱, `selectableIds`가 COMPLETED 제외·순서 유지·대기 제외, 사유 라벨 4종 + 모르는 값, `entryStatusLabel` 4종(대기 시작 전·후), `summarizeCompletion` 전원 성공·부분 실패(이름 있음/없음)·`completed` 0건 전원 실패.

## T3. 훅 (`src/hooks`)

| 파일 | 입력 → 출력 |
|---|---|
| `useRoster.ts` | `(sessionId: number \| undefined, onAuthError: () => void)` → `{ data, loading, error, reload }`. `adminEnrollmentApi.roster(sessionId)`. `useCourseDetail`과 같은 모양: `ignore` 플래그로 늦은 응답 무시, `reloadKey`로 재조회. **sessionId가 바뀌면 이전 `data`를 즉시 숨긴다**(`useState`로 `loadedFor` 보관, `data`는 `loadedFor === sessionId`일 때만 반환). 인증 오류(`isAuthError`)면 `clearToken()` 후 `onAuthError()`. 오류 메시지 `messageOf(e, '명단을 불러오지 못했습니다.')`. 재조회 중에는 기존 `data`를 유지한다(표가 깜빡이지 않게, 대신 화면이 `loading`으로 막음) |
| `useCompletion.ts` | `(onAuthError)` → `{ complete(sessionId, employeeIds): Promise<CompletionResponse | null | undefined>, pending, error, clearError }` (성공 응답, 실패 `null`, 진행 중 무시 `undefined`)\| undefined>, pending, error, clearError }`. `adminEnrollmentApi.complete(sessionId, { employeeIds })`. **`useRef` inFlight 가드**: 진행 중 재호출은 `undefined`를 즉시 돌려주고 API를 부르지 않는다. 실패: `messageOf(e, '수료 처리하지 못했습니다.')`, 인증 오류면 `clearToken()` + `onAuthError()`. 시작 시 `error` 비움 |
| `onAuthError`는 effect 의존성에 넣지 않는다 | 호출부가 매 렌더 새 함수를 넘겨도 재조회가 반복되지 않게 `useRef`로 최신 콜백을 보관 |

테스트(`useRoster.test.ts`, `useCompletion.test.ts`, `jest.mock('../api/courseApi')`): 
- useRoster: sessionId 전달, 성공 data, undefined면 호출 안 함, 실패 메시지, 401·403 → 토큰 삭제 + onAuthError 1회, sessionId 1 → 2로 바꾸면 1의 늦은 응답 무시·이전 data 숨김, reload 시 재호출
- useCompletion: 인자 `{ employeeIds }` 그대로·응답 반환, 409 메시지(E007), 403 처리, 첫 요청 미완료 중 두 번째 호출은 API 1회만, 끝나면 다시 호출 가능, pending 전환

## T4. 화면 (`src/components`)

| 파일 | 내용 |
|---|---|
| `ConfirmDialog.tsx` | 선택 prop `cancelLabel = '취소'`, `confirmColor: 'error' \| 'primary' = 'error'`. **`pending` 중 `onClose` 무시**(`onClose={pending ? undefined : onCancel}`). 기존 사용처 동작 그대로 |
| `RosterDialog.tsx` (새) | props `{ sessionId: number; onAuthError: () => void; onClose: () => void }`. 렌더링하면 열린다. `useRoster`, `useCompletion`, `rosterView` 함수만 사용 |
| `CourseDetailDialog.tsx` | 회차 행 버튼 순서 [명단] [수정] [종료]. [명단]은 **항상 활성**. `const [rosterSessionId, setRosterSessionId] = useState<number>()`, `{rosterSessionId !== undefined && <RosterDialog key={rosterSessionId} sessionId={rosterSessionId} onAuthError={onUnauthorized} onClose={() => setRosterSessionId(undefined)} />}`. `formatDateTime`은 `domain/rosterView`에서 import |

`RosterDialog` 상세 (설계 3·4장):
- `now`는 렌더 때 `new Date()` (실시간 타이머 없음). `started = isStarted(data?.startsAt, now)`
- 상태: `selected: Set<number>`, `confirming: boolean`, `outcome?: ReturnType<typeof summarizeCompletion>`
- `busy = completion.pending || roster.loading`
- 제목 `"{courseTitle} {sessionNo}회차 명단"`(data 없으면 "회차 명단"). 로딩·첫 데이터 없음이면 `CircularProgress`, 오류는 error Alert
- 요약 한 줄: 일정 `formatDateTime(startsAt) ~ formatDateTime(endsAt)` · 장소 · 상태 칩(OPEN 운영중 / CLOSED 종료) · `확정 {confirmedCount}/{capacity}명` · `대기 {waiting.length}명`
- 시작 전: info Alert "회차 시작 후 수료 처리할 수 있습니다."
- `outcome`이 있으면 Alert(severity) + 실패 목록 `<ul>`
- 확정·수료자 표: 첫 열 체크박스. 머리글 체크박스 = `selectable` 전체 선택·해제, `checked = selectable.length > 0 && 모두 선택`, `indeterminate = 일부`. 행 체크박스는 CONFIRMED만(`inputProps aria-label="{이름} 선택"`), COMPLETED 행은 빈 칸. `disabled = !started || busy`. 열: 사번·이름·이메일·신청 일시(`formatInstant`: `appliedAt`이 Instant(Z)면 `new Date(...).toLocaleString('ko-KR')` 대신 `YYYY-MM-DD HH:mm` 로컬 포맷 — rosterView에 함수 추가)·상태 칩(확정 primary / 수료 success)
- 대기자 표: 순번(`waitingNo`)·사번·이름·이메일·신청 일시·상태(`entryStatusLabel`)
- 빈 표: "확정된 신청자가 없습니다." / "대기자가 없습니다." (colSpan 행)
- 하단 버튼: `[선택한 {k}명 수료 처리]` `disabled = k === 0 || !started || busy || k > MAX_COMPLETIONS`, k > 200이면 그 위에 "한 번에 200명까지 처리할 수 있습니다." 텍스트. `[닫기]`
- 수료 처리 클릭: `completion.clearError()`, `setConfirming(true)`
- 확인 대화상자: `ConfirmDialog title="수료 처리" message="{k}명을 수료 처리합니다. 수료는 취소할 수 없습니다." confirmLabel="수료 처리" cancelLabel="닫기" confirmColor="primary" pending={completion.pending} error={completion.error}`
- 확인: `ids = selectable.filter(id => selected.has(id))`(표 순서) → `result = await completion.complete(sessionId, ids)`. `result`가 있으면 `setConfirming(false)`, `setOutcome(summarizeCompletion(result, data))`. **성공·실패 모두** `setSelected(new Set())`(성공 시), `roster.reload()`. 실패(undefined이고 error 있음)면 확인 대화상자는 열린 채 오류 표시, 명단 재조회. inFlight로 무시된 호출(undefined, error 없음)은 아무것도 하지 않는다 → `complete`가 무시 여부를 구분할 수 있게 `useCompletion`이 무시 시 `undefined`, 실패 시 `null`을 돌려주도록 T3에서 정한다(반환 타입 `Promise<CompletionResponse \| null \| undefined>`, 주석 명시)
- 재조회 뒤 `selected`에 선택 불가가 된 사번이 남지 않게, 계산 시 `selectable`과 교집합만 쓴다

테스트:
- `RosterDialog.test.tsx` (`jest.mock('../hooks/useRoster')`, `useCompletion`, `Date`는 `jest.useFakeTimers().setSystemTime`): 제목·요약·두 표, 빈 표 문구, COMPLETED 행 체크박스 없음, 시작 전 안내·체크박스·버튼 비활성, 머리글 전체 선택 → 버튼 "선택한 2명", 일부 선택 indeterminate, 확인 → `complete(sessionId, [표 순서 ids])`, 결과 success Alert, 부분 실패 warning + "최명단(12): 이미 수료됨", 실패 시 확인 대화상자 안 오류 Alert + reload 호출, 성공 시 reload 호출·선택 비움, `loading` 중 버튼 비활성, 대기 시작 이후 "대기 마감"·시작 전 "대기 1번", 201명 선택 시 안내·비활성(가짜 데이터 201명)
- `CourseDetailDialog.test.tsx`에 추가: [명단] 클릭 → `RosterDialog`(mock 또는 `useRoster` mock) 열림, 종료 회차에서도 [명단] 활성
- `ConfirmDialog`: pending 중 Esc로 닫히지 않음, `cancelLabel` 표시 (RosterDialog 테스트 안에서 확인해도 됨)

## T5. 문서 (메인)

- `docs/design/roster-ui.md` 상태 → 완료(구현·확인 날짜)
- `docs/plans/roster-ui.md` 상태 → 완료
- `docs/requirements.md`: D-38 후속 과제 중 "403이면 로그인 화면으로"에 "(D-48에서 처리)" 표시, 개요(21행) 문구에 FR-08 화면 반영
- 루트 `CLAUDE.md` 진행 상태: course-mfe에 관리자 명단·수료 화면(FR-08 UI, D-48) 추가, "아직 없다"에서 FR-08 UI 제거
- `frontend/CLAUDE.md`: course-mfe 구조에 `domain/`이 생겼으면 한 줄

## T6. 실제 화면 확인 (메인 + 개발자)

1. 백엔드 `backend-local`(9080) 재시작(T1 초기 데이터 반영, H2 메모리라 재시작이면 충분)
2. course-mfe: `.claude/launch.json`(커밋 안 함)에 `EDUHUB_API_TARGET=http://localhost:9080`을 넣은 `course` 구성 추가 후 3001 실행
3. 관리자 로그인 → 과정 관리 → 신임 팀장 리더십 → 2회차 [명단]: 확정 3명·대기 1명("대기 마감"), 체크박스 활성
4. 2명 선택 → 수료 처리 → success Alert, 재조회 뒤 "수료" 칩·체크박스 없음
5. 1회차(시작 전) [명단]: 안내·비활성, 빈 표 문구
6. 403 확인: 개발자 도구로 sessionStorage 토큰을 임직원 토큰으로 바꾸고 명단 열기 → 로그인 화면 (선택, 어려우면 단위 테스트로 갈음)
7. 스크린숏을 개발자에게 공유

## 위험 영역

| 위험 | 대응 | 작업 |
|---|---|---|
| 초기 데이터 추가로 기존 컨트롤러 테스트가 깨짐 | 기존 임직원·과정 수·자바 회차 수를 건드리지 않음. 전체 테스트를 완료 명령으로 | T1 |
| `isUnauthorized` 이름 변경 누락 | `npm run typecheck`가 잡는다. `grep -rn isUnauthorized src`가 0건 | T2 |
| `appliedAt`(Instant, UTC `Z`)과 `startsAt`(로컬, 오프셋 없음) 형식 혼동 | 서로 다른 함수(`formatInstant`, `formatDateTime`)를 쓰고 테스트로 고정 | T2·T4 |
| 무시된 클릭과 실패 구분 | `useCompletion` 반환값 `undefined`(무시)·`null`(실패)·응답(성공) 명시, 테스트 | T3·T4 |
| 중첩 대화상자 3겹의 Esc·포커스 | 확인 대화상자만 닫히고 명단은 유지되는지 테스트 | T4 |
| 확정 인원(`confirmedCount`)이 수료 뒤 줄어든다고 오해 | 줄지 않는다(D-44). 요약은 서버 값 그대로 표시 | T4 |
