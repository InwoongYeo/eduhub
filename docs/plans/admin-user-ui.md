# 구현계획: 관리자 사용자 관리 화면

- 설계명세: `docs/design/admin-user-ui.md` (2026-12-09 승인, Q1~Q5 제안대로). **계획과 설계가 다르면 설계를 따르고 보고한다**
- 브랜치: `feat/admin-user-ui` (main `5ded8ae`에서 시작)
- 상태: **완료** (2026-12-09)
- 공통: 루트·`frontend/CLAUDE.md`를 따른다. 명령은 `frontend/`에서 실행한다. 테스트는 Jest + Testing Library로, 기존 테스트처럼 `jest.mock('../api/courseApi', ...)`로 API를 대신한다
- 백엔드·스키마는 바꾸지 않는다. 서브에이전트는 자기 작업의 완료 명령만 돌리고, 전체 lint·test·build는 메인이 돌린다

| 작업 | 담당 | 완료 명령 |
|---|---|---|
| F1 OpenAPI 스냅숏 갱신·클라이언트 재생성 | 메인 | 백엔드 `local` 실행 → `npm run refresh:spec -w packages/api-client` → `npm run generate:api`, 생성물에 `AdminUserApi` 확인 |
| F2 course-mfe 사용자 관리 페이지(도메인·훅·페이지·노출·단독 실행 탭) | implementer → reviewer | `apps/course-mfe`에서 `npx jest`, `npm run lint` |
| F3 shell 경로·메뉴·원격 선언, 문서 | implementer → reviewer | `apps/shell`에서 `npx jest`, `npm run lint` |
| F4 전체 검사·브라우저 확인·문서 | 메인 | `npm run lint`, `npm test -- --ci`, `npm run build`, 브라우저 시나리오(설계 5절) |

순서: F1 → F2 → F3 → F4. F2·F3은 F1의 생성 클라이언트를 쓴다.

## F1. OpenAPI 스냅숏

- 백엔드를 `local` 프로필로 띄운다(`.claude/launch.json`의 서버를 쓰거나, Windows가 8080을 예약했으면 9080 + `API_DOCS_URL`)
- `npm run refresh:spec -w packages/api-client`로 `openapi.json`을 받는다. 바뀐 부분이 사용자 관리 API, D-66의 파라미터 제약(`maxLength`)뿐인지 diff로 확인한다
- `npm run generate:api` 뒤 생성물에서 메서드 이름과 인자 순서를 확인해 F2에 넘긴다
  - 예상: `AdminUserApi.search(keyword?, active?, page?, size?, sort?)`, `activate(userId)`, `deactivate(userId)`
  - 컨트롤러 태그가 `AdminUser` 하나라 두 컨트롤러(user·enrollment)가 한 클래스로 묶이는지 확인한다

## F2. course-mfe 사용자 관리 페이지

| 파일 | 변경 |
|---|---|
| `src/api/courseApi.ts` | `export const adminUserApi = new AdminUserApi(new Configuration({ basePath: '' }))` |
| `src/domain/userAdminView.ts` (신규) | 아래 순수 함수 세 개 |
| `src/hooks/useAdminUsers.ts` (신규) | `useAdminCourses`와 같은 모양. `{keyword, active?: boolean, page, size, reloadKey}` → `{data, loading, error, unauthorized}`. 빈 keyword는 undefined. 늦게 도착한 응답은 버린다 |
| `src/hooks/useUserActivation.ts` (신규) | 아래 동작 |
| `src/pages/AdminUserPage.tsx` (신규) | 설계 3절 화면. `export function AdminUserPage({ onUnauthorized })` + `export default`(노출용, 기존 페이지와 같은 방식). 확인 대화상자는 `components/ConfirmDialog` 재사용. 본인 id는 `useSession().user?.employeeId` |
| `vite.config.ts` | `exposes`에 `'./UserAdmin': './src/pages/AdminUserPage.tsx'` |
| `src/App.tsx` | 탭 "사용자 관리"(value `'users'`)를 추가한다. 로그인 판단·로그아웃 버튼은 과정 관리 탭과 같게 한다 |

**`userAdminView.ts` 함수**
- `actionOf(user, myId)`: 본인이면 `'self'`, 활성이면 `'deactivate'`, 비활성이면 `'activate'`
- `roleLabel(role)`: `ADMIN`은 "관리자", `EMPLOYEE`는 "임직원"
- `deactivationMessage(name, r)`: "{name}님을 비활성화했습니다. 확정 {r.cancelledConfirmed}건·대기 {r.cancelledWaiting}건 취소, 시작했거나 종료된 회차 {r.keptStarted}건은 그대로 둡니다."

**`useUserActivation` 동작**
- 상태: `pendingId?: number`, `error?: string`, `unauthorized`
- `deactivate(id): Promise<DeactivationResponse | undefined>`, `activate(id): Promise<AdminUserResponse | undefined>`
- 진행 중이면 같은 호출을 무시한다
- 401·403(`isAuthError`)이면 `unauthorized`를 켠다. 그 밖의 오류는 `messageOf(e, '처리하지 못했습니다.')`로 `error`에 넣는다
- `clearError()`

**테스트**
- `userAdminView.test.ts`(UV1)
- `useAdminUsers.test.ts`(UH1: 인자 순서, 빈 값, 401)
- `useUserActivation.test.ts`(UH2: 성공 반환, 409 메시지, 403 unauthorized, 진행 중 pendingId·중복 무시)
- `AdminUserPage.test.tsx`(UP1~UP4)
  - 본인 행 버튼 비활성화와 "본인 계정" 표시
  - 비활성화 확인 대화상자 문구, 확인 뒤 결과 Alert 건수, 재조회(`search` 호출 횟수)
  - 다시 활성화 Alert
  - U002·U001 오류 Alert, 401에서 `onUnauthorized`
  - `useSession`은 `@eduhub/common`을 부분 mock하거나 `SessionProvider` 테스트 방식을 따른다(기존 `App.test.tsx` 확인)
- 기존 `App.test.tsx`에 탭 추가에 맞는 기대만 보강하고, 기존 기대는 바꾸지 않는다

## F3. shell

| 파일 | 변경 |
|---|---|
| `apps/shell/src/remotes.d.ts` | `declare module 'courseMfe/UserAdmin'` (`ComponentType<{ onUnauthorized: () => void }>`) |
| `apps/shell/src/App.tsx` | `const loadUsers = () => import('courseMfe/UserAdmin')`. `/admin/users` 경로는 `RequireRole role="ADMIN"` + `RemoteBoundary key="loadUsers" componentProps={{ onUnauthorized: onAuthError }}` |
| `apps/shell/src/domain/navigation.ts` | ADMIN 메뉴를 `[catalog, 과정 관리, { label: '사용자 관리', path: '/admin/users' }]`로 |
| `apps/shell` 테스트 | `navigation.test.ts`의 ADMIN 메뉴 기대에 사용자 관리를 추가하고, EMPLOYEE의 `/admin/users` 접근 차단(기존 `RequireRole`·`App.test.tsx` 방식)을 넣는다(UN1). 원격 import mock 방식은 기존 테스트를 따른다 |
| `frontend/CLAUDE.md` | MF 노출 모듈 목록에 `UserAdmin`을 넣는다. `onUnauthorized`를 쓰는 모듈에 `UserAdmin`을 넣는다 |

## F4. 전체 검사·브라우저 확인 (메인)

- `npm run generate:api`, `npm run lint`, `npm test -- --ci`, `npm run build`
- 브라우저: 백엔드(local) + `dev:shell`·`dev`·`dev:enrollment`를 띄우고 다음 순서로 확인한다. 화면 캡처를 남긴다
  1. 관리자로 로그인 → 메뉴 "사용자 관리"
  2. 검색, 상태 필터
  3. 본인 행 버튼 비활성화 확인
  4. 임직원 비활성화 → 결과 Alert
  5. 그 임직원으로 로그인 실패
  6. 다시 활성화 → 로그인 성공
- 설계명세의 상태를 완료로 바꾸고, D-68에 "화면 완료"를 한 줄 덧붙인다. 루트 `CLAUDE.md` 진행 상태도 고친다
- 개발 서버·백엔드 종료

## 위험 영역

1. **생성 클라이언트의 메서드 이름·인자 순서**: F1에서 확인한 실제 이름을 쓴다. 추측한 이름을 쓰지 않는다
2. **MF 공유 의존성**: 새 의존성을 추가하지 않는다(MUI·React만 쓴다)
3. **본인 판단**: `employeeId`는 `/auth/me`(DB) 기준이다. 서버 U002가 최종 방어다
4. **원격 노출 경로**: 운영 빌드(`build:web`)에서 `/mfe/course/`의 `remoteEntry`에 `UserAdmin`이 포함되는지 `npm run build`로 확인한다
