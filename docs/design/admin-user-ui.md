# 설계명세: 관리자 사용자 관리 화면 (D-68 후속, Q4)

- 상태: **완료** (2026-12-09 승인 Q1~Q5 제안대로, 구현·브라우저 확인)
- 결정 기록: D-69. 최종 검토(PR 가능, 심각 0·경고 1 문서) 뒤 보강: 범위를 벗어난 쪽은 마지막 쪽으로 이동, 빈 목록 안내, 검색어 100자 제한, 검색 조건 변경 시 결과 Alert 지움
- 검증: 프론트 lint·test 311개·build 통과(course-mfe `remoteEntry`에 `UserAdmin` 포함). 브라우저(local 백엔드 + 개발 서버 세 개)에서 관리자 로그인 → 사용자 관리 → 검색 → 본인 행 비활성 → 임직원 비활성화(결과 Alert) → 그 계정 로그인 401 → 다시 활성화 → 로그인 200 확인
- 브랜치: `feat/admin-user-ui` (main 5ded8ae에서 분기)
- 구현계획: 승인 뒤 `docs/plans/admin-user-ui.md`
- 관련: D-68(사용자 비활성화 API), D-48(관리자 명단·수료 화면 패턴), D-50(shell·Module Federation), NFR-03, NFR-04(생성 클라이언트)

## 1. 현재 상태

백엔드는 끝났다(D-68). 이번 작업에 **백엔드·스키마 변경은 없다.**

| API (ADMIN) | 응답 |
|---|---|
| `GET /api/v1/admin/users?keyword=&active=&page=&size=&sort=` | `PageResponse<AdminUserResponse>`: `{id, email, name, role, active, createdAt}` |
| `POST /api/v1/admin/users/{id}/deactivate` | `{userId, active, cancelledConfirmed, cancelledWaiting, keptStarted}`. 오류: 404 U001, 409 U002(자기 자신), 403 G003(요청자가 활성 관리자가 아님) |
| `POST /api/v1/admin/users/{id}/activate` | `AdminUserResponse`. 오류: 404 U001 |

프론트 OpenAPI 스냅숏(`packages/api-client/openapi.json`)에는 이 API들이 아직 없다.

## 2. 범위

| 이번에 한다 | 하지 않는다 |
|---|---|
| OpenAPI 스냅숏 갱신과 클라이언트 재생성 | 사용자 생성·수정·역할 변경(API 없음) |
| course-mfe에 사용자 관리 페이지를 만들어 MF로 노출 | 비활성화된 사용자의 신청 내역 보기 |
| shell에 `/admin/users` 경로와 관리자 메뉴 "사용자 관리" 추가 | 일괄 비활성화 |

## 3. 화면

경로는 `/admin/users`(ADMIN, `RequireRole`)다. course-mfe의 새 노출 모듈 `./UserAdmin` → `AdminUserPage`를 쓴다.

```
사용자 관리
[이름·이메일 검색____] [상태: 전체 ▾]
┌──────┬────────────────────┬────────┬──────┬────────────┬──────────┐
│ 이름 │ 이메일               │ 역할    │ 상태  │ 등록일       │          │
├──────┼────────────────────┼────────┼──────┼────────────┼──────────┤
│ 김사원 │ employee@...        │ 임직원  │ 활성  │ 2026-11-05 │ [비활성화] │
│ 교육담당│ admin@... (나)       │ 관리자  │ 활성  │ 2026-11-05 │ (비활성화 불가) │
│ 이사원 │ employee2@...       │ 임직원  │ 비활성 │ 2026-11-05 │ [다시 활성화]│
└──────┴────────────────────┴────────┴──────┴────────────┴──────────┘
                                        1–20 / 7  < >
```

- **목록**
  - 검색어는 이름·이메일 부분 일치로, 입력할 때마다 0쪽부터 다시 조회한다(과정 관리 화면과 같다)
  - 상태 필터: 전체 / 활성 / 비활성
  - 페이지 크기 20, 정렬은 서버 기본(id 오름차순)
- **비활성화**
  1. [비활성화]를 누르면 확인 대화상자를 연다. 대화상자에는 이름·이메일과 함께 "시작 전 회차의 확정·대기 신청이 취소되고 빈자리는 대기자에게 넘어갑니다. 다시 활성화해도 취소된 신청은 되돌아오지 않습니다."를 보여 준다
  2. 확인하면 결과를 목록 위 Alert(success)로 보여 준다: "김사원님을 비활성화했습니다. 확정 1건·대기 0건 취소, 시작했거나 종료된 회차 1건은 그대로 둡니다."
  3. 목록을 다시 조회한다
- **자기 행**: 세션의 `employeeId`와 같은 행은 비활성화 버튼을 비활성화하고 "본인 계정"으로 표시한다(서버 U002와 이중 방어)
- **다시 활성화**: 확인 대화상자 없이 바로 실행하고 "다시 활성화했습니다. 취소된 신청은 복구되지 않습니다."를 Alert로 보여 준다
- **진행 중**: 요청이 진행되는 동안 그 행의 버튼은 비활성화한다. 같은 사용자에게 요청을 두 번 보내지 않는다
- **오류**
  - 401, 403은 `onUnauthorized` 콜백을 부른다(shell이 로그인 화면으로 보냄, D-50). 403에는 요청자가 비활성화된 경우(G003)도 포함된다
  - 404 U001, 409 U002는 Alert(error)에 서버 메시지를 보여 주고 목록을 다시 조회한다
  - 그 밖의 오류는 `messageOf`로 메시지를 보여 준다

## 4. 구조

| 위치 | 내용 |
|---|---|
| `packages/api-client/openapi.json` | 로컬 백엔드(`local`)에서 `npm run refresh:spec -w packages/api-client`로 받는다. `AdminUserApi` 생성을 확인한다 |
| `apps/course-mfe/src/api/courseApi.ts` | `adminUserApi = new AdminUserApi(new Configuration({ basePath: '' }))`를 추가한다(인스턴스는 이 파일에서만 만든다) |
| `apps/course-mfe/src/domain/userAdminView.ts` (신규) | 순수 함수 `actionOf(user, myId)`(`'deactivate' \| 'activate' \| 'self'`), `roleLabel`, `deactivationMessage(name, result)`. 화면에서 규칙을 다시 만들지 않는다 |
| `apps/course-mfe/src/hooks/useAdminUsers.ts` (신규) | 목록 조회. `{keyword, active, page, size, reloadKey}`를 받아 `{data, loading, error, unauthorized}`를 돌려준다(`useAdminCourses`와 같은 모양) |
| `apps/course-mfe/src/hooks/useUserActivation.ts` (신규) | `deactivate(id)`, `activate(id)`, `pendingId`, `error`, `unauthorized`, `clearError` |
| `apps/course-mfe/src/pages/AdminUserPage.tsx` (신규) | 화면. `onUnauthorized` prop. 확인 대화상자는 기존 `ConfirmDialog`를 다시 쓴다 |
| `apps/course-mfe/vite.config.ts` | `exposes`에 `'./UserAdmin': './src/pages/AdminUserPage.tsx'`를 추가한다 |
| `apps/course-mfe/src/App.tsx` | 단독 실행 때 과정 관리 / 사용자 관리를 탭으로 전환한다(기존 단독 실행 구조를 따른다) |
| `apps/shell/src/remotes.d.ts` | `courseMfe/UserAdmin` 선언(`{ onUnauthorized: () => void }`) |
| `apps/shell/src/App.tsx` | `/admin/users` 경로, `loadUsers` 로더 |
| `apps/shell/src/domain/navigation.ts` | ADMIN 메뉴에 `{ label: '사용자 관리', path: '/admin/users' }`를 추가한다 |
| `frontend/CLAUDE.md` | MF 노출 모듈 목록에 `UserAdmin`을 추가한다 |

## 5. 테스트

| ID | 종류 | 시나리오 |
|---|---|---|
| UV1 | domain | `actionOf`: 활성 타인 → deactivate, 비활성 → activate, 본인 → self. 결과 메시지의 건수 문구 |
| UH1 | hook | `useAdminUsers`: 검색어·필터·페이지가 API 인자로 전달되고, 401이면 `unauthorized` |
| UH2 | hook | `useUserActivation`: 성공하면 결과를 반환한다. 409는 메시지, 403은 `unauthorized`, 진행 중이면 `pendingId`가 그 사용자다 |
| UP1 | page | 목록 표시(역할·상태 라벨), 본인 행의 버튼 비활성화 |
| UP2 | page | 비활성화: 확인 대화상자 문구 → 확인 → 결과 Alert(건수) → 목록 재조회 |
| UP3 | page | 다시 활성화: Alert, 재조회 |
| UP4 | page | 409 U002·404 U001 오류 Alert, 401에서 `onUnauthorized` 호출 |
| UN1 | shell | `menuOf('ADMIN')`에 사용자 관리가 들어 있고, `/admin/users`는 EMPLOYEE면 접근 불가(기존 `RequireRole` 테스트 방식) |
| 브라우저 | 수동 대신 Claude 확인 | 백엔드와 개발 서버 세 개를 띄워 관리자로 로그인 → 사용자 관리 → 임직원 비활성화 → 결과 Alert → 그 임직원으로 로그인하면 실패 → 다시 활성화 |

완료 명령(`frontend/`): `npm run generate:api`, `npm run lint`, `npm test -- --ci`, `npm run build`

## 6. 질문 (제안)

| # | 질문 | 선택지 | 제안 |
|---|---|---|---|
| Q1 | 화면을 둘 앱 | A. course-mfe(관리자 화면이 모여 있음) / B. 새 user-mfe | **A**. 원격이 늘면 배포·공유 의존성 관리가 커진다. 이름이 맞지 않는 점은 후속으로 "admin-mfe" 정리를 검토한다 |
| Q2 | 본인 행 | A. 버튼 비활성화 + "본인 계정" / B. 버튼 숨김 | **A**. 왜 못 하는지 보인다 |
| Q3 | 다시 활성화 확인 | A. 확인 없이 실행 / B. 확인 대화상자 | **A**. 되돌릴 수 있고 부작용이 없다 |
| Q4 | 비활성화 결과 표시 | A. 목록 위 Alert(건수) / B. 결과 대화상자 | **A**. 명단·수료 화면(D-48)과 같다 |
| Q5 | OpenAPI 스냅숏 갱신 | A. 로컬 백엔드(`local`, H2)에서 `refresh:spec` / B. 손으로 편집 | **A**. 생성 결과가 실제 서버와 일치한다 |
