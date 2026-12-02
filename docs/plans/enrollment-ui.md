# 구현계획: 임직원 수강 신청 화면 (FR-04~07 UI, enrollment-mfe)

- 설계명세: `docs/design/enrollment-ui.md` (2026-12-02 승인, D-47). **계획과 설계가 다르면 설계를 따르고 보고한다**
- 브랜치: `feature/enrollment-mfe`
- 상태: **완료** (2026-12-02. T1~T6 완료, 각 작업 reviewer 통과. T2·T3·T4는 수정 후 재검토, T4는 수정 2회)
- 공통: 루트·`backend/CLAUDE.md`·`frontend/CLAUDE.md`. 백엔드 명령은 `backend/`, 프론트는 `frontend/`에서. 프론트 패키지 버전은 course-mfe와 똑같이 고정(새 의존성 없음)

| 작업 | 담당 | 완료 명령 |
|---|---|---|
| T1 local 두 번째 임직원 (Q6) | implementer → reviewer | `.\gradlew.bat test`(전체: 초기 데이터에 기대는 테스트가 많음), `spotlessCheck` |
| T2 앱 골격·인증·API·순수 함수 | implementer → reviewer | `npm install`(frontend), `npm test -w apps/enrollment-mfe`, `npm run typecheck -w apps/enrollment-mfe` |
| T3 훅 | implementer → reviewer | 같음 |
| T4 화면 (로그인·탭·과정 찾기·신청 대화상자·내 신청 내역) | implementer → reviewer | 같음 + `npm run build -w apps/enrollment-mfe`, `npm test`(전체) |
| T5 문서 | 메인 | — |
| T6 실제 화면 확인 | 메인 + **개발자** | 백엔드 8080·enrollment-mfe 3002 (M1) |

순서: T1과 T2는 서로 독립. T3은 T2 뒤, T4는 T3 뒤. T6은 T1·T4 뒤.

## T1. local 두 번째 임직원 (백엔드, Q6)

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/application-local.yml` | `eduhub.employee2.email: ${EMPLOYEE2_EMAIL:employee2@eduhub.local}`, `password: ${EMPLOYEE2_PASSWORD:local-employee2-only}` (기존 키와 같은 방식, local만) |
| `global/init/LocalDataInitializer.java` | 생성자에 `@Value("${eduhub.employee2.email}")`·`password` 추가, `run`에서 `User.create(employee2Email, encode(...), "이사원", Role.EMPLOYEE)` 저장 (기존 임직원 바로 뒤) |
| `.env.example` | local 초기 계정 설명 근처에 `EMPLOYEE2_EMAIL=`·`EMPLOYEE2_PASSWORD=` (값 비움). 기존 `EMPLOYEE_*` 키도 없으면 함께 추가 |

- 다른 프로필(`dev`·`prod`)과 테스트 설정에 `eduhub.employee2.*`가 필요한지 확인한다. `LocalDataInitializer`가 local 프로필에서만 빈이면 다른 프로필은 손대지 않는다. 테스트 프로필이 local을 쓰면 기본값으로 동작해야 한다
- 비밀번호 기본값은 local 전용 문자열(기존과 같은 형식). 실제 비밀 값을 쓰지 않는다

**테스트**
- 사용자 수·임직원 목록·명단 크기 등 초기 데이터 개수에 기대는 기존 테스트가 깨지지 않는지 전체 실행으로 확인. 깨지면 기대값을 고치지 말고 원인을 보고한다(테스트가 두 번째 임직원을 우연히 포함하는지 판단 필요)
- 새 테스트: 기존 초기 데이터 테스트가 있으면 거기에 "두 번째 임직원으로 로그인하면 EMPLOYEE 토큰" 1건 (예: `EnrollmentControllerTest` 또는 인증 컨트롤러 테스트의 로그인 방식 그대로)

## T2. 앱 골격·인증·API·순수 함수 (`frontend/apps/enrollment-mfe`)

| 파일 | 내용 |
|---|---|
| `package.json` | `name: enrollment-mfe`, scripts·dependencies·devDependencies는 course-mfe와 같은 버전 |
| `vite.config.ts` | 포트 **3002**, `/api` → `http://localhost:8080` 프록시 (D-25 주석) |
| `tsconfig.json`, `jest.config.cjs`, `jest.setup.ts` | course-mfe와 같음 |
| `index.html` | `lang="ko"`, 제목 "EduHub 수강 신청" |
| `src/main.tsx` | `CssBaseline` + `App` (T4 전까지는 빈 `App` 자리표시) |
| `src/api/enrollmentApi.ts` | `courseApi = new CourseApi(new Configuration({ basePath: '' }))`(공개), `authApi = new DefaultApi(...)`, `enrollmentApi = new EnrollmentApi(new Configuration({ basePath: '', accessToken: () => getToken() ?? '' }))`. **인스턴스는 이 파일에서만** |
| `src/api/apiError.ts` | course-mfe에서 복사: `statusOf`, `messageOf`. 추가: `isAuthError(e)` = 401 또는 403 |
| `src/auth/employeeSession.ts` | course-mfe `adminSession.ts` 복사, 키 `eduhub.employeeToken`. `getToken`·`saveToken`·`clearToken`·`roleOf` |
| `src/domain/enrollmentView.ts` | 순수 함수 (아래) |
| 루트 `frontend/package.json` | scripts에 `"dev:enrollment": "npm run dev -w apps/enrollment-mfe"` |

**`domain/enrollmentView.ts`** — 설계 3.1 표를 그대로 옮긴다. 생성 타입(`SessionResponse`, `MyEnrollmentResponse`)을 입력으로 받는다.

```ts
export type SessionAction = 'ENROLL' | 'WAITLIST' | 'CANCEL' | 'NONE';
export interface SessionView { action: SessionAction; chip?: string; note?: string } // chip: 확정 / 대기 n번 / 대기 마감 / 취소함 / 수료, note: 신청 마감
export function sessionView(session: SessionResponse, mine: MyEnrollmentResponse | undefined, now: Date): SessionView
export function isStarted(startsAt: string, now: Date): boolean   // LocalDateTime 문자열을 브라우저 현지 시각으로 해석
export function statusLabel(e: { status: string; waitingNo?: number | null; sessionStartsAt: string }, now: Date): string // 내 신청 내역용: 확정 / 대기 n번 / 대기 마감 / 취소 / 수료
export function canCancel(status: string, startsAt: string, sessionOpen: boolean, now: Date): boolean
export function formatDateTime(value?: string): string            // 'YYYY-MM-DD HH:mm' (LocalDateTime 문자열)
export function formatInstant(value?: string): string             // Instant → 현지 시각 'YYYY-MM-DD HH:mm'
```

- 내 신청 내역 행에는 회차 상태(OPEN·CLOSED)가 없다. 그래서 내역 화면의 [취소]는 "CONFIRMED·WAITING이고 시작 전"으로만 보이고, 종료 회차면 서버 E006 메시지를 보여 준 뒤 재조회한다(설계 8장 위험 1과 같은 처리). `canCancel`의 `sessionOpen`은 회차 표에서만 넘기고 내역에서는 `true`
- `now`는 인자로 받아 테스트에서 고정한다 (`Date.now()`를 함수 안에서 읽지 않음)

**테스트**
- `domain/enrollmentView.test.ts`: V1~V9 (설계 7장). 경계: `startsAt`이 `now`와 같으면 시작한 것으로 본다(서버 D-30 "starts_at 전"과 같은 기준)
- `auth/employeeSession.test.ts`: S1~S3
- `api/apiError.test.ts`: `isAuthError` 401·403·409·네트워크 오류(응답 없음)

## T3. 훅 (`src/hooks`)

| 파일 | 입력 → 출력 |
|---|---|
| `useEmployeeLogin.ts` | `login(email, password): Promise<boolean>`. `role !== 'EMPLOYEE'`면 저장하지 않고 error "임직원만 사용할 수 있습니다". 실패는 `messageOf(e, '로그인하지 못했습니다.')`. `{ login, pending, error }` |
| `useOpenCourses.ts` | `{ keyword, page, size }` → `courseApi.getCourses(keyword \|\| undefined, undefined, 'OPEN', page, size)` (생성된 인자 순서를 `api.ts`에서 확인). `{ data, loading, error }`, 늦은 응답 무시 |
| `useCourseSessions.ts` | `(courseId \| undefined, onAuthError)` → `courseApi.getCourse(courseId)`와 `enrollmentApi.myEnrollments()`를 **병렬로 한 번씩**. 출력 `{ course, mineBySession: Map<number, MyEnrollmentResponse>, loading, error, reload }`. 인증 오류면 `onAuthError()`. `courseId`가 바뀌면 이전 응답 무시 |
| `useMyEnrollments.ts` | `(status \| undefined, onAuthError)` → `enrollmentApi.myEnrollments(status)`. `{ data, loading, error, reload }` |
| `useEnrollmentActions.ts` | `(onAuthError)` → `{ enroll(sessionId), cancel(sessionId), pending, error, result, clear }`. `enroll` 성공 시 `result = { kind: 'CONFIRMED' }` 또는 `{ kind: 'WAITING', waitingNo }`, `cancel` 성공 시 `{ kind: 'CANCELLED' }`. 실패 시 `error = messageOf(e, …)`, 인증 오류면 `onAuthError()`. 반환값 `Promise<boolean>`. **`pending` 중 재호출은 무시**(중복 제출 방지) |

- 화면은 훅만 쓴다. 재조회(성공·실패 모두)는 화면이 액션 완료 뒤 `reload()`를 부르는 방식으로 한다(훅끼리 서로 부르지 않음)

**테스트 (API mock, course-mfe `useCourses.test.ts`·`useCourseMutations.test.ts` 방식)**
- H1 `useEmployeeLogin.test.ts`: EMPLOYEE 토큰 → 저장·true / ADMIN 토큰 → 저장 안 함·안내 / 401 → 서버 메시지
- H2 `useOpenCourses.test.ts`: 인자 전달(`'OPEN'` 포함), 빈 keyword는 undefined, 늦은 응답 무시
- H3 `useCourseSessions.test.ts`: 요청 2개, Map이 `sessionId`로 만들어짐, `reload` 시 둘 다 다시 요청, 403 → `onAuthError`
- H4 `useMyEnrollments.test.ts`: status 전달(undefined면 생략), 401 → `onAuthError`
- H5 `useEnrollmentActions.test.ts`: 확정·대기(순번) 결과, 409 → 서버 메시지·false, 요청 중 두 번째 호출 무시(API 1회), 403 → `onAuthError`

## T4. 화면

| 파일 | 내용 |
|---|---|
| `src/App.tsx` | `loggedIn = getToken() !== null`(초기값). 로그인 전 `EmployeeLoginForm`. 로그인 후 `Tabs` [과정 찾기] [내 신청 내역] + [로그아웃]. `handleAuthError = () => { clearToken(); setLoggedIn(false); }`를 페이지에 넘긴다 |
| `src/pages/EmployeeLoginForm.tsx` | course-mfe `AdminLoginForm`과 같은 모양, 제목 "임직원 로그인", `useEmployeeLogin` |
| `src/pages/CourseSearchPage.tsx` | 제목 "과정 찾기", 과정명 입력, 표(과정명·분류·상태 칩·회차 수), `TablePagination`(0부터, 표시만 +1), 행 클릭 → `SessionEnrollDialog` |
| `src/components/SessionEnrollDialog.tsx` | `useCourseSessions` + `useEnrollmentActions`. 과정 설명, 회차 표(번호·일정·장소·정원·남은 자리·내 상태 칩·동작 버튼, `sessionView`로 결정). 결과·오류 `Alert`. 신청은 바로 요청, 취소는 `ConfirmDialog`(확정·대기 문구 다름, 설계 3.2). 대기 신청 버튼 옆 또는 확인 문구에 "이전 순번은 되돌리지 않습니다". 액션이 끝나면(성공·실패) `reload()`. `pending` 중 모든 동작 버튼 비활성. **`CourseSearchPage`는 이 대화상자를 `key={courseId}`로 렌더**해 과정이 바뀌면 새로 마운트한다(이전 과정 표가 한 프레임 보이는 것 방지, T3 재검토 경고). `enroll`이 true를 반환해도 `error`가 있으면(예상 밖 응답 status) Alert로 보여 주고 `reload()`한다 |
| `src/components/ConfirmDialog.tsx` | course-mfe에서 복사 |
| `src/pages/MyEnrollmentsPage.tsx` | 제목 "내 신청 내역", 상태 `Select`(전체/확정/대기/취소/수료 → undefined/CONFIRMED/…), 표(과정명·회차 시작·장소·상태 `statusLabel`·신청 일시 `formatInstant`·[취소]), 빈 목록 문구, 취소 흐름은 대화상자와 같고 끝나면 `reload()` |

**테스트 (훅 mock, course-mfe `AdminCoursePage.test.tsx` 방식)**
- P1 `App.test.tsx`: 토큰 없음 → 로그인 폼, 토큰 있음 → 탭 2개·로그아웃, 로그아웃 → 로그인 폼, `onAuthError` 호출 → 로그인 폼
- P2·P3·P4 `SessionEnrollDialog.test.tsx`: 회차별 버튼·칩, 신청 성공 Alert(확정 / 대기 n번), 실패 Alert, `pending` 중 버튼 비활성, 취소 확인 대화상자(문구 차이, 확인 시 `cancel`, 닫기 시 호출 안 함), 액션 뒤 `reload` 호출
- P5 `MyEnrollmentsPage.test.tsx`: 필터 변경 시 status 전달, 빈 목록 문구, 취소 버튼 노출 조건(시작 후·취소·수료는 없음), 대기 마감 표시
- `CourseSearchPage.test.tsx`: 검색어 전달, 페이지 표시 +1, 행 클릭 시 대화상자

## T5. 문서 (메인)

- 루트 `CLAUDE.md`: 진행 상태에 enrollment-mfe(FR-04~07 화면), 디렉터리 지도에 `apps/enrollment-mfe`, 실행 명령에 `npm run dev:enrollment`(포트 3002)
- `frontend/CLAUDE.md`: 앱이 둘이라는 것과 앱마다 `src/api/`에서만 인스턴스 생성, 겹치는 코드는 복사(D-47) 메모
- 설계명세 상태 → 완료(결과), 이 계획 상태 → 완료
- `docs/requirements.md` D-47: 구현 결과에서 달라진 점이 있으면 고침. 기술 스택 아래 "프론트엔드는 아직 없다 (D-19)" 문구가 낡았으면 함께 고침

## T6. 실제 화면 확인 (M1)

- 백엔드 local(8080)과 enrollment-mfe(3002)를 띄워 브라우저 창에서:
  1. 관리자 계정으로 로그인 → "임직원만 사용할 수 있습니다"
  2. 임직원(`employee@eduhub.local`)으로 로그인 → 과정 찾기 → 과정 상세 → 회차 [신청] → "확정" → 내 신청 내역에 확정 → [취소] → 확인 → 취소 → 다시 [신청]
  3. 대기·승급: 관리자로 course-mfe(3001)에서 회차 정원을 1로 (또는 정원 1 회차 추가) → 임직원 1 신청(확정) → 임직원 2 신청(대기 1번) → 임직원 1 취소 → 임직원 2의 내 신청 내역이 확정
- 스크린샷을 남기고 개발자가 직접 확인. 비밀번호는 화면에 입력할 때 local 기본값을 쓰고 대화에 적지 않는다

## 위험 영역

| 위험 | 확인 |
|---|---|
| 화면이 API를 직접 부름 | `pages/`·`components/`에 `api/enrollmentApi` import가 없는지 (`grep`) |
| API 인스턴스가 여러 곳에서 생성 | `new CourseApi`·`new EnrollmentApi`·`new DefaultApi`가 `src/api/enrollmentApi.ts`에만 |
| 버튼 규칙이 화면 곳곳에 흩어짐 | 회차 행 판단은 `sessionView` 하나, 내역 상태는 `statusLabel` 하나 |
| 시각 해석 오류 | `startsAt`(LocalDateTime, 시간대 없음)은 현지 시각으로, `appliedAt`(Instant, `Z`)은 현지 시각으로 바꿔 표시. 테스트에서 둘을 구분 |
| 중복 제출 | 훅에서 `pending` 중 재호출 무시 + 버튼 비활성, 둘 다 테스트 |
| 재조회 누락 | 성공·실패 모두 `reload` 호출을 테스트로 고정 |
| 토큰 노출·정리 | 콘솔·URL에 토큰 없음, 로그아웃·401·403에서 삭제 |
| 두 번째 임직원이 기존 테스트를 바꿈 (T1) | 백엔드 전체 테스트. 기대값을 고쳐 맞추지 않는다 |
| course-mfe 회귀 | 루트 `npm test`로 두 앱 모두 |

## 규모

백엔드 3파일(+테스트 1건), 프론트 신규 약 25파일(테스트 포함), 문서 4. 여러 계층에 걸치므로 개발자 승인 후 진행(CLAUDE.md 개발 진행 절차 5번). 커밋은 하나로 하되 메시지 본문에 T1(백엔드)과 T2~T4(프론트)를 나눠 적는다
