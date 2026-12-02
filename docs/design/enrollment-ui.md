# 설계명세: 임직원 수강 신청 화면 (FR-04~07 UI, enrollment-mfe)

- 상태: **완료** (2026-12-02 승인·구현, Q1~Q6 제안대로. 결정 D-47. 프론트 테스트 enrollment-mfe 103건·course-mfe 51건, 백엔드 전체 통과. 브라우저 확인(M1): 관리자 로그인 거부, 확정 → 취소 → 재신청, 정원 1 회차에서 임직원 2 대기 1번 → 임직원 1 취소 → 임직원 2 확정. 계획 밖 변경: Windows 예약 포트(8001~8800)로 8080을 쓸 수 없어 두 앱의 프록시 대상을 `EDUHUB_API_TARGET`으로 바꿀 수 있게 함. 검토 반영: 종료 회차는 취소 버튼 없음(3.1 메모), 과정 전환 시 대화상자 재마운트, 필터 변경 시 이전 결과 숨김. 최종 검토(critical-reviewer) 반영: 재조회가 끝날 때까지 버튼 비활성(W1), `.env.example`·프록시 환경 변수 설명 정정(W2), 요청 중 대화상자 닫기 막음(S4), 시간대 가정 기록(S1). S2·S3·S5·S6·S8은 후속)
- 브랜치: `feature/enrollment-mfe`
- 관련: FR-02(과정 상세·회차), FR-04(신청·중복 방지), FR-05(대기·순번), FR-06(취소·자동 승급), FR-07(내 신청 내역), NFR-03(본인만), NFR-04(생성 클라이언트), NFR-07(화면은 MFE로 분리)
- 관련 결정: D-02(취소 기한·재신청), D-06(JWT), D-25(프록시·생성 클라이언트), D-29(신청은 EMPLOYEE만), D-30(신청 기한), D-36(대기 순번), D-37(취소·승급), D-38(관리 화면 구조·토큰 보관·후속 과제), D-43(내 신청 내역), D-44 W2(시작 이후 남은 대기)

## 1. 현재 상태

- 백엔드 API는 모두 있다. 이번 작업은 **화면만** 만든다 (Q6 제외)

  | API | 생성 클라이언트 | 용도 |
  |---|---|---|
  | `GET /api/v1/courses?keyword&category&status&page&size` | `CourseApi.getCourses` | 과정 목록 (공개) |
  | `GET /api/v1/courses/{id}` | `CourseApi.getCourse` | 과정 상세 + 회차(`remainingSeats`, `status`) (공개) |
  | `POST /api/v1/auth/login` | `DefaultApi.login` | 로그인 → JWT(`role` 클레임) |
  | `POST /api/v1/sessions/{id}/enrollments` | `EnrollmentApi.enroll` | 신청 → `{status: CONFIRMED\|WAITING, waitingNo}` (201) |
  | `POST /api/v1/sessions/{id}/enrollments/me/cancel` | `EnrollmentApi.cancel` | 취소 → `{status: CANCELLED}` (200) |
  | `GET /api/v1/me/enrollments?status` | `EnrollmentApi.myEnrollments` | 내 신청 내역 전체(페이지 없음, `waitingNo` 포함) |

- 회차별 내 상태 API(`GET /sessions/{id}/enrollments/me`)는 회차마다 1번씩 불러야 하므로 쓰지 않는다. 과정 상세에서는 **내 신청 내역을 한 번 불러 `sessionId`로 맞춘다** (요청 2개 고정, 회차 수와 무관)
- 프론트는 `course-mfe` 하나(과정 조회 + 관리자 과정 관리). 임직원 로그인·신청 화면 없음. 임직원용 과정 상세(회차 표) 화면도 없다
- 오류 응답은 `{code, message, timestamp}`. 화면에 쓰는 코드:

  | 코드 | 상태 | 뜻 | 화면 처리 |
  |---|---|---|---|
  | E001 | 409 | 이미 신청한 회차 | 메시지 + 다시 불러오기 |
  | E002 / E003 | 409 | 종료된 회차 / 신청 기간 지남 | 메시지 + 다시 불러오기 |
  | E004 | 404 | 신청 내역 없음 | 메시지 + 다시 불러오기 |
  | E005 / E006 | 409 | 취소할 수 없는 신청 / 취소 기간 지남 | 메시지 + 다시 불러오기 |
  | C001 / C002 | 404 | 과정·회차 없음 | 메시지 |
  | G002 | 401 | 토큰 없음·만료 | 토큰 삭제 → 로그인 화면 |
  | G003 | 403 | 임직원 아님 | 토큰 삭제 → 로그인 화면 (D-38 후속 과제를 여기서는 처음부터 반영) |

## 2. 범위

| 포함 | 제외 |
|---|---|
| 새 앱 `apps/enrollment-mfe` (단독 실행, 포트 3002) | shell·Module Federation 연결 (다음 작업) |
| 임직원 로그인·로그아웃 | 운영 인증 방식(쿠키·BFF), 회원가입 |
| 과정 찾기: 과정명 검색·페이지, 과정 상세의 회차 표 | 분류 필터 (course-mfe에 있음, Q2) |
| 회차 신청(확정/대기 결과 표시), 신청 취소 | 알림 조회 (FR-09는 DB·로그 기록만) |
| 내 신청 내역: 상태 필터, 대기 순번, 취소 | 관리자 명단·수료 화면 (FR-08 UI, 다음 작업) |

## 3. 화면 구조 (Q1)

`enrollment-mfe` 안에 상단 탭 두 개 (course-mfe와 같이 라우터 없이 상태로 전환, D-38).

```text
로그인 전 → EmployeeLoginForm (탭 없음)
로그인 후 → [과정 찾기] [내 신청 내역]                                    [로그아웃]
 ├ 과정 찾기: CourseSearchPage
 │   ├ 과정명 검색, 표(과정명 · 분류 · 상태 칩 · 회차 수), 페이지 (운영 중 과정만, status=OPEN)
 │   └ 행 클릭 → SessionEnrollDialog: 과정 설명 + 회차 표
 │        번호 · 일정 · 장소 · 정원 · 남은 자리 · 내 상태 · [동작]
 └ 내 신청 내역: MyEnrollmentsPage
     ├ 상태 필터: 전체 / 확정 / 대기 / 취소 / 수료
     └ 표: 과정명 · 회차 시작 · 장소 · 상태 · 신청 일시 · [취소]
```

### 3.1 회차 행의 내 상태와 동작

`started` = 현재 시각 ≥ 회차 `startsAt` (브라우저 시각, 안내용. 최종 판단은 서버, D-30·D-02). **브라우저 시간대가 서버와 같은 Asia/Seoul이라고 가정한다**: `startsAt`(시간대 없는 LocalDateTime)은 브라우저 현지 시각으로 해석하고, `appliedAt`(Instant)도 현지 시각으로 표시한다. 다른 시간대의 브라우저에서는 시작 판단과 표시가 시차만큼 어긋난다(최종 검토 S1, 서버가 막으므로 안내 문제. 해외 사용이 생기면 `Asia/Seoul` 고정 계산으로 바꾼다).

| 내 신청 | 회차 조건 | 내 상태 칩 | 동작 |
|---|---|---|---|
| 없음 또는 CANCELLED | OPEN, 시작 전, 남은 자리 > 0 | (없음) / 취소함 | **[신청]** |
| 없음 또는 CANCELLED | OPEN, 시작 전, 남은 자리 0 | (없음) / 취소함 | **[대기 신청]** |
| 없음 또는 CANCELLED | 종료(CLOSED) 또는 시작 후 | (없음) / 취소함 | 버튼 없음, "신청 마감" |
| CONFIRMED | 시작 전 | 확정 | **[취소]** |
| WAITING | 시작 전 | 대기 n번 | **[취소]** |
| CONFIRMED | 시작 후 | 확정 | 없음 |
| WAITING | 시작 후 | 대기 마감 (D-44 W2) | 없음 |
| COMPLETED | — | 수료 | 없음 |

- 종료된 회차에 남은 확정·대기 신청은 취소할 수 없다(E006, D-37). 버튼을 숨기고 상태 칩만 보인다. 표의 "시작 후" 행은 **"종료(CLOSED) 또는 시작 후"**로 읽는다: 확정은 "확정", 대기는 "대기 마감"(종료 회차는 승급도 없다, D-41 리스너는 OPEN만). (T2 검토 반영)
- 내 신청 내역 응답에는 회차 상태가 없다(D-43). 내역 화면은 시작 여부로만 [취소]를 보이고, 시작 전에 종료된 회차라면 서버 E006 메시지를 보여 준 뒤 재조회한다. 회차 표(과정 상세)에서는 회차 상태까지 보므로 이런 경우가 없다 (알려진 한계, 내역 API를 바꾸지 않음)
- `startsAt`이 비어 있으면 시작 전으로 본다(서버가 항상 주는 값이고 최종 판단은 서버)
- 재신청(D-02): CANCELLED 행은 다시 [신청]/[대기 신청]을 보인다. 이전 순번은 되돌리지 않는다는 안내 문구는 취소함 행의 [대기 신청] 버튼 아래 캡션으로 보인다(신청에는 확인 대화상자가 없다, 3.2. 판단은 `sessionView`의 `rejoin`)

### 3.2 신청·취소 흐름

- **신청**: 확인 대화상자 없이 바로 요청(되돌릴 수 있으므로). 성공하면 결과를 `Alert`로 보여 준다
  - CONFIRMED → "신청이 확정되었습니다"
  - WAITING → "정원이 차서 대기 {waitingNo}번으로 등록되었습니다"
- **취소**: 확인 대화상자(`ConfirmDialog`) 후 요청
  - 확정 취소: "취소하면 자리가 다음 대기자에게 넘어가며 되돌릴 수 없습니다. 다시 신청하면 새 신청으로 처리됩니다"
  - 대기 취소: "취소하면 대기 순번을 잃습니다. 다시 신청하면 대기 맨 뒤로 갑니다"
- **성공·실패 모두** 뒤에 과정 상세와 내 신청 내역을 다시 불러온다 (남은 자리·순번이 바뀌므로. D-38 후속 과제 "409 뒤 재조회"를 반영)
- **중복 제출 방지**: 요청 중과 그 뒤 재조회가 끝날 때까지 그 화면의 모든 신청·취소 버튼을 비활성화하고, 요청 중에는 대화상자를 닫지 못하게 한다 (D-38 후속 과제, 최종 검토 W1·S4)
- 401·403이면 토큰을 지우고 로그인 화면으로

### 3.3 내 신청 내역

- 상태 필터 값은 그대로 `status` 파라미터로 보낸다. 전체는 생략
- 상태 표시: 확정 / 대기 n번 / 대기 마감(시작 후 WAITING) / 취소 / 수료
- [취소]는 CONFIRMED·WAITING이고 시작 전일 때만. 흐름은 3.2와 같고 끝나면 목록을 다시 불러온다
- 빈 목록이면 "신청 내역이 없습니다"
- 일시 표시: course-mfe와 같은 `YYYY-MM-DD HH:mm` (`appliedAt`은 `Instant`라 브라우저 현지 시각으로 바꿔 표시, `sessionStartsAt`은 `LocalDateTime` 문자열 그대로)

## 4. 인증 (Q3)

- `EmployeeLoginForm` → `DefaultApi.login` → 토큰의 `role`이 `EMPLOYEE`가 아니면 "임직원만 사용할 수 있습니다", 저장 안 함 (D-29)
- 토큰은 `sessionStorage`(D-38과 같은 방식, 키 `eduhub.employeeToken`). 포트가 다르면 출처가 달라 course-mfe 관리자 토큰과 섞이지 않는다
- 인증이 필요한 `EnrollmentApi`는 `Configuration({ basePath: '', accessToken: () => 토큰 })`. 공개 `CourseApi`는 토큰 없이
- 로그인 화면이 먼저 나온다(과정 찾기도 로그인 뒤). 이유: 회차 표에 내 상태를 함께 보여 주므로 (Q1)
- 보안 메모: D-38과 같다. 운영 인증 방식은 shell·MFE 연결 작업에서 다시 정한다

## 5. 백엔드 변경

- **없음**. 스키마·API 변경 없음
- (Q6 선택 시) `LocalDataInitializer`에 local 전용 두 번째 임직원 계정 추가 — 대기·승급을 화면에서 직접 확인하려면 확정자가 한 명 더 필요하다

## 6. 프론트 구조 (frontend/CLAUDE.md 규칙)

```text
frontend/apps/enrollment-mfe/
  package.json, vite.config.ts(포트 3002, /api → 8080 프록시), tsconfig.json, jest.config.cjs, jest.setup.ts, index.html
  src/
    main.tsx, App.tsx                      로그인 여부 + 탭 전환
    api/enrollmentApi.ts                   courseApi(공개), authApi, enrollmentApi(Bearer). 인스턴스는 여기서만
    api/apiError.ts                        statusOf, isAuthError(401·403), messageOf  (course-mfe에서 복사, Q4)
    auth/employeeSession.ts                토큰 저장·조회·삭제, roleOf            (course-mfe에서 복사, Q4)
    domain/enrollmentView.ts               순수 함수: 회차 행의 동작 결정(3.1 표), 상태 라벨, 일시 포맷
    hooks/useEmployeeLogin.ts              { login, pending, error }
    hooks/useOpenCourses.ts                과정 목록 (keyword, page, size, status=OPEN)
    hooks/useCourseSessions.ts             과정 상세 + 내 신청 내역 → 회차별 내 신청 Map. reload()
    hooks/useMyEnrollments.ts              내 신청 내역 (status 필터). reload()
    hooks/useEnrollmentActions.ts          (onAuthError) → { enroll(sessionId), cancel(sessionId), pending, error, result, clear }. 요청 중 재호출 무시(useRef)
    components/ConfirmDialog.tsx           (course-mfe에서 복사, pending 중 닫기 막음)
    components/ActionAlerts.tsx            신청·취소 결과·오류 Alert (두 화면 공용)
    components/SessionEnrollDialog.tsx
    pages/EmployeeLoginForm.tsx, CourseSearchPage.tsx, MyEnrollmentsPage.tsx
```

- 화면 컴포넌트는 훅만 쓰고 API를 직접 부르지 않는다. 회차 행의 동작 판단(3.1)은 `domain/enrollmentView.ts`의 순수 함수 하나로 모아 단위 테스트한다
- 훅은 `useCourses`처럼 늦게 도착한 응답을 버린다(`ignore` 플래그)
- 인증 오류(401·403)는 훅이 `onAuthError` 콜백으로 알리고, `App`이 토큰을 지우고 로그인 화면으로 바꾼다
- 루트 `frontend/package.json`: `dev`는 그대로 두고 `dev:enrollment`(= `npm run dev -w apps/enrollment-mfe`) 추가. `npm test`는 workspaces 전체라 자동 포함
- 새 의존성 없음 (course-mfe와 같은 버전 고정)
- `CLAUDE.md`·`frontend/CLAUDE.md` 디렉터리 지도와 실행 명령에 enrollment-mfe 추가

## 7. 테스트 시나리오

| ID | 종류 | 내용 |
|---|---|---|
| V1~V9 | 순수 함수 (`enrollmentView`) | 3.1 표의 각 행: 신청 / 대기 신청 / 신청 마감(종료·시작 후) / 확정 취소 / 대기 취소 / 시작 후 확정 / 대기 마감 / 수료 / 취소함 재신청 |
| S1~S3 | 인증 (`employeeSession`) | 저장·조회·삭제, `roleOf` 정상·깨진 토큰, 저장소 접근 실패 시 null |
| H1 | 훅 (API mock) | `useEmployeeLogin`: EMPLOYEE면 저장·true, ADMIN이면 저장 안 함·안내, 401이면 서버 메시지 |
| H2 | 훅 | `useOpenCourses`: keyword·page·`status=OPEN`을 그대로 전달, 늦은 응답 무시 |
| H3 | 훅 | `useCourseSessions`: 상세·내 신청 내역 요청 2개, 회차별 Map 생성, `reload` 시 둘 다 다시 요청 |
| H4 | 훅 | `useMyEnrollments`: status 전달(전체면 생략), 401·403이면 `onAuthError` |
| H5 | 훅 | `useEnrollmentActions`: 신청 성공 결과(CONFIRMED·WAITING+순번), 409면 서버 메시지·false(재조회는 화면이 `reload()`), 예상 밖 응답 status는 안내 문구, 요청 중 재호출 무시, 403이면 `onAuthError` |
| P1 | 화면 (훅 mock) | 로그인 전 폼, 관리자 계정 안내, 로그인 후 탭 2개·로그아웃 |
| P2 | 화면 | 회차 표: 상태별 버튼(신청/대기 신청/취소/없음)과 칩(확정·대기 n번·대기 마감·수료) |
| P3 | 화면 | 신청 성공 Alert(확정·대기 n번), 실패 Alert(E001 메시지), 요청 중 버튼 비활성 |
| P4 | 화면 | 취소: 확인 대화상자(확정·대기 문구 다름) → 확인 시 cancel 호출, 닫기 시 호출 안 함 |
| P5 | 화면 | 내 신청 내역: 필터 변경 시 status 전달, 빈 목록 문구, 취소 버튼 노출 조건 |
| M1 | 직접 확인 | 백엔드(8080)·enrollment-mfe(3002): 임직원 로그인 → 과정 상세 → 신청(확정) → 내 신청 내역 → 취소 → 재신청. 관리자 계정 로그인 거부. (Q6 선택 시) 정원 1 회차에서 두 번째 임직원 대기 등록 → 첫 임직원 취소 → 두 번째가 확정으로 바뀌는지 |
| — | 회귀 | `npm test`(course-mfe 포함 전체), `npm run typecheck -w apps/enrollment-mfe`, `npm run build -w apps/enrollment-mfe` |

## 8. 위험과 대응

| 위험 | 대응 |
|---|---|
| 화면의 "시작 전" 판단과 서버 판단이 어긋남(브라우저 시각·시간대 차이, Asia/Seoul 가정) | 버튼 표시는 안내일 뿐, 서버 409(E003·E006) 메시지를 보여 주고 재조회 |
| 신청 직후 남은 자리·순번이 오래된 값 | 성공·실패 모두 상세와 내 신청 내역 재조회 |
| 빠른 두 번 클릭 | 요청 중과 재조회가 끝날 때까지(`pending || loading`) 버튼 비활성, 훅도 요청 중 재호출 무시. 서버도 E001·E005로 막는다 |
| 토큰 노출 | 토큰을 콘솔·URL에 남기지 않는다. sessionStorage 위험은 D-38 메모대로 다음 작업에서 다시 결정 |
| course-mfe와 코드 중복(apiError, 세션, ConfirmDialog) | Q4: 지금은 복사, shell 연결 때 공용 패키지로 모은다 |

## 9. 질문과 결정 (2026-12-02 개발자 승인: 모두 제안대로)

| # | 질문 | 제안 |
|---|---|---|
| Q1 | 과정 찾기를 enrollment-mfe에 둘까, course-mfe 상세에 신청 버튼을 붙일까 | **enrollment-mfe 안에 최소한의 과정 찾기(검색·상세 회차 표)를 둔다.** MFE 간 연결이 아직 없어 course-mfe에서 신청 기능을 부를 수 없다. shell 연결 때 course-mfe 상세가 enrollment-mfe의 `SessionEnrollDialog`를 원격 모듈로 쓰는 구조로 옮길지 다시 정한다 |
| Q2 | 과정 찾기 범위 | **과정명 검색 + 운영 중(OPEN) 과정만**, 분류 필터 없음 (course-mfe 조회 화면과 중복을 줄임) |
| Q3 | 인증 방식 | **D-38과 같은 sessionStorage + Bearer**, 로그인 화면 먼저. 401·403 모두 로그인 화면으로 |
| Q4 | course-mfe와 겹치는 코드 | **지금은 복사**(약 80줄). 공용 패키지(`packages/web-common` 등)는 shell 연결·인증 재설계 때 만든다 |
| Q5 | 포트·실행 | **3002**, 루트 스크립트 `dev:enrollment` 추가 (`dev`는 course-mfe 그대로) |
| Q6 | 대기·승급 직접 확인용 두 번째 임직원 | **local 초기 데이터에 임직원 1명 추가**(local 프로필만, 기존 관리자·임직원과 같은 설정 키 방식, `.env.example`에 키 추가). 추가하지 않으면 M1의 대기·승급 확인은 자동 테스트로만 한다 |

## 10. 결정 사항 기록 (승인 시)

- D-47: 임직원 수강 신청 화면 (enrollment-mfe 구조, 과정 찾기 범위, 인증·토큰, 재조회·중복 제출 규칙, 코드 복사 방침, 포트) — Q1~Q6 결과
