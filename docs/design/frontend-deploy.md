# 설계명세: 프론트 스테이징 배포 (NFR-06, D-50·D-55 후속)

- 상태: 승인 (2026-12-04, Q1~Q6 모두 제안대로). 구현계획 `docs/plans/frontend-deploy.md`
- 관련: NFR-03(보안), NFR-06(운영성), NFR-07(MFE 분리), D-07, D-22, D-25, D-49, D-50, D-54, D-55

## 1. 현재 상태

- D-50: 운영은 한 출처 뒤에 `/`(shell, SPA 경로는 `index.html`로)·`/mfe/course/`·`/mfe/enrollment/`(원격 빌드 결과)·`/api/`(백엔드)를 두고 CORS는 없다. 빌드 변수 `EDUHUB_COURSE_BASE`·`EDUHUB_ENROLLMENT_BASE`(원격 배포 경로)와 `EDUHUB_COURSE_REMOTE`·`EDUHUB_ENROLLMENT_REMOTE`(shell이 불러올 원격 주소)는 이미 있다. 리버스 프록시·배포는 NFR-06 작업으로 미뤘다
- D-55: 백엔드는 스테이징 PC의 작업 스케줄러 `EduHubBackend`가 `<Root>\current.jar`를 실행하고, `deploy-backend.yml` + `scripts/deploy-backend.ps1`이 배포·롤백한다. 배포 스크립트는 선택 변수 `EDUHUB_WEB_ROOT`를 `eduhub.web-root`로 설정 파일에 쓰지만, **백엔드에는 이 값을 읽는 코드가 없다**
- 백엔드 `SecurityConfig`는 공개 경로(`PUBLIC_PATHS`) 밖을 모두 `authenticated()`로 막는다. `/api` 밖 경로의 GET도 지금은 401이다
- 빌드 결과(`apps/*/dist`)는 `index.html`·`remoteEntry.js`만 이름에 해시가 없고, 나머지는 모두 `assets/<이름>-<해시>.js`다

## 2. 범위

| 이번에 한다 | 이번에 하지 않는다 |
|---|---|
| 백엔드가 `eduhub.web-root` 폴더의 정적 파일을 서빙 (SPA 경로 대체, 캐시 헤더) | 별도 리버스 프록시(nginx·Caddy·IIS), 컨테이너 이미지 |
| 세 앱을 운영 경로로 빌드해 한 폴더로 묶는 명령 `npm run build:web` | HTTPS·인증서 (Q5) |
| `deploy-frontend.yml` + `scripts/deploy-frontend.ps1`: 배포·자동 복구·롤백 | 운영(prod) 배포, 런북 문서 (다음 작업) |
| D-56 기록, D-55 동시 실행 그룹 조정 (Q4) | 프론트 화면 변경 |

## 3. 백엔드: 정적 파일 서빙

### 3-1. 켜는 조건

- `eduhub.web-root`(선택, 기본 없음)가 설정되면(절대 경로) 폴더가 없어도 켜고 경고만 남기며 요청은 404다(정션이 나중에 생기므로). 설정이 없으면 지금과 같다(local·dev·테스트 영향 없음)
- `global.web.WebRootConfig`(`WebMvcConfigurer`)가 `eduhub.web-root` 값을 직접 읽는다(설정 클래스 없이). 빈 값·공백은 꺼진 것으로 본다(빈 경로가 작업 폴더 전체를 서빙하지 않도록, T2 검토)

### 3-2. 경로 규칙 (GET·HEAD만)

| 요청 | 응답 |
|---|---|
| `/api/**` | 지금 그대로 (정적 파일·`index.html`로 가지 않음, 없는 API는 지금처럼 JSON 오류) |
| web-root 안에 있는 파일 (`/`, `/assets/x-해시.js`, `/mfe/course/remoteEntry.js` …) | 그 파일 |
| `/mfe/**` 아래 없는 파일 | 404 (원격 파일이 빠졌는데 `index.html`이 대신 가면 원인을 찾기 어렵다) |
| 그 밖의 없는 경로 중 마지막 조각에 `.`이 없는 것 (`/courses`, `/admin/courses`, `/login`) | `index.html` (SPA 경로, shell 라우터가 처리) |
| 그 밖의 없는 파일 (`/favicon.ico`, `/x.js`) | 404 |
| web-root 밖을 가리키는 경로 (`/../`, 인코딩된 `..`) | 404 (Spring 리소스 처리기의 경로 검사에 맡기고 테스트로 확인) |

### 3-3. 캐시 헤더

| 파일 | `Cache-Control` | 이유 |
|---|---|---|
| `index.html`(SPA 경로 대체 포함), `remoteEntry.js`, 그 밖에 `assets/` 밖의 파일 | `no-cache` | 이름이 그대로라 배포 뒤 옛 파일이 남으면 안 된다 |
| `**/assets/**` | `public, max-age=31536000, immutable` | 이름에 해시가 있다 |

Spring Security 기본 헤더(`Cache-Control: no-cache, no-store …`)는 응답에 이미 `Cache-Control`이 있으면 쓰지 않는다. 이 동작은 테스트로 고정한다(Spring Security를 올릴 때 회귀 확인).

### 3-4. 보안 설정

- `PUBLIC_PATHS`에 "GET·HEAD이면서 `/api/`로 시작하지 않는 경로" 매처를 더한다(`global.security.NonApiReadMatcher`). web-root가 없을 때도 공개다: `/api` 밖에는 `/error`·Swagger(이미 공개) 말고 엔드포인트가 없어서, 지금 401이던 것이 404가 될 뿐이다 (Q1)
- 공개 경로이므로 쿠키 토큰을 읽지 않고, 안전 메서드라 CSRF 검사도 없다(D-49 규칙 그대로)
- 기본 보안 헤더(`X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`)는 정적 파일에도 붙는다. 화면을 iframe에 넣는 곳은 없다

## 4. 빌드: `npm run build:web`

- `frontend/scripts/build-web.mjs`(Node, Windows·리눅스 공통): 아래 환경 변수로 세 앱을 빌드하고 `frontend/dist-web/`에 묶는다. CI와 사람이 같은 명령을 쓴다

| 변수 | 값 |
|---|---|
| `EDUHUB_COURSE_BASE` | `/mfe/course/` |
| `EDUHUB_ENROLLMENT_BASE` | `/mfe/enrollment/` |
| `EDUHUB_COURSE_REMOTE` | `/mfe/course/remoteEntry.js` |
| `EDUHUB_ENROLLMENT_REMOTE` | `/mfe/enrollment/remoteEntry.js` |

```
dist-web/
  index.html, assets/…           ← shell
  mfe/course/remoteEntry.js, assets/…
  mfe/enrollment/remoteEntry.js, assets/…
  version.txt                    ← web-<SHA12> (스크립트 인자, 없으면 local)
```

- 묶은 뒤 세 파일(`index.html`, 두 `remoteEntry.js`)이 있는지 확인하고, 없으면 실패한다. `dist-web/`은 `.gitignore`에 넣는다

## 5. 배포

### 5-1. 스테이징 PC 폴더 (D-55의 `<Root>` 아래)

```
<Root>\web\current              ← 정션(junction). eduhub.web-root가 가리키는 곳
<Root>\web\current.version      ← web-<SHA12>
<Root>\web\previous.version
<Root>\web\releases\web-<SHA12>\   ← 최근 5개 (current·previous는 지우지 않음)
```

- 정션을 바꾸는 것만으로 교체되므로 백엔드 재시작이 없다(요청마다 파일을 읽음). 정션은 관리자 권한 없이 만들 수 있고, 러너 계정은 D-55에서 `<Root>` 쓰기 권한이 있다
- `staging` 환경 변수 `EDUHUB_WEB_ROOT` = `<Root>\web\current`. 백엔드 배포(D-55)가 이 값을 설정 파일에 쓰므로 **처음 한 번은** 정적 파일 서빙이 들어간 jar를 이 변수와 함께 배포해야 한다

### 5-2. `scripts/deploy-frontend.ps1`

- `-Root <Root> -Zip <web-SHA12.zip>`(새 빌드) / `-Version web-<SHA12>`(보관본) / `-Rollback`(직전, 한 단계) — D-55와 같은 모양
- 순서: 새 빌드면 `releases\web-<SHA12>`에 풀기(이미 있으면 덮어쓰지 않고 실패) → `version.txt`가 폴더 이름과 같은지 확인 → 정션 교체 → 확인 → 버전 파일 갱신·정리
- 확인(`-AppUrl`): `/`와 `/courses`가 200이고 본문에 `<div id="root">`, `/mfe/course/remoteEntry.js`·`/mfe/enrollment/remoteEntry.js`가 200, `/version.txt` 본문이 새 버전. 30초 안에 안 되면 정션을 직전 버전으로 되돌리고 exit 1, 실패한 새 폴더는 지운다
- 첫 배포 실패(직전 없음)는 정션을 지우고 exit 1
- ASCII만 (D-55와 같은 이유)

### 5-3. `.github/workflows/deploy-frontend.yml`

- `main`에 `frontend/**` 변경이 병합되면: ubuntu에서 `npm ci` → `npm run generate:api`(temurin 21, D-53 캐시) → `npm run build:web -- web-<SHA12>` → zip artifact(30일)
- `staging` 환경 승인 뒤 러너 `[self-hosted, windows, eduhub-staging]`에서 `deploy-frontend.ps1`, 이어서 스모크(`/`, `/courses`, 두 `remoteEntry.js`, `/api/v1/health`)
- 수동 실행: `rollback` 또는 `version`(빌드 없음). `pull_request`로는 실행하지 않는다(D-55와 같은 이유)
- 테스트·린트는 병합 전 CI(D-51)가 이미 통과시켰다

## 6. 질문

| # | 질문 | 제안 |
|---|---|---|
| Q1 | `/api` 밖 GET·HEAD를 web-root가 없을 때도 공개로 둘까 | 공개. 설정에 따라 보안 규칙이 달라지지 않게 하고, 이 경로들에 엔드포인트가 없다 |
| Q2 | SPA 경로 대체를 "마지막 조각에 `.`이 없는 경로"로 판단할까, shell 경로 목록(`/courses` 등)을 백엔드에 둘까 | `.` 규칙. 경로 목록을 두면 shell에 화면을 추가할 때마다 백엔드도 바꿔야 한다. shell이 없는 경로를 안내 화면으로 처리한다(D-50) |
| Q3 | 교체를 정션으로 할까, 폴더 복사로 할까 | 정션. 순간 교체라 반쯤 복사된 상태가 없다 |
| Q4 | 백엔드·프론트 배포가 같은 PC를 만지므로 동시 실행 그룹을 하나(`deploy-staging`)로 합칠까 | 합친다. 백엔드 재시작 중에 프론트 확인이 실패하는 것을 막는다. 한계: 대기 중인 실행은 하나만 남아 세 번째가 오면 대기 중인 것이 취소된다(다시 실행하면 됨) |
| Q5 | staging은 쿠키 `Secure`(D-54)라 `http://<IP>`로는 로그인이 안 된다. HTTPS를 이번에 할까 | 이번에는 하지 않고 스테이징 PC의 `http://localhost`에서 확인한다. HTTPS는 런북·운영 작업에서 정한다 |
| Q6 | 버전 이름 | 백엔드 `eduhub-<SHA12>`와 구분해 `web-<SHA12>` |

## 7. 테스트

- 백엔드 `WebRootTest`(`@SpringBootTest` + `@TempDir` web-root + `@DynamicPropertySource`): `/`·SPA 경로 → `index.html` + `no-cache`, `assets` 파일 → `immutable`, `remoteEntry.js` → `no-cache`, `/mfe/course/없음.js`·`/x.js` → 404, `/api/v1/없음` → JSON 오류(`index.html` 아님), 경로 탈출 → 404, POST `/courses` → 405 또는 403, `EDUHUB_AT` 쿠키가 만료돼도 정적 파일은 200
- web-root가 없을 때: `/courses` → 404 (index 아님), 기존 테스트 전부 통과
- `build:web`: CI에서 실행되며 세 파일 확인이 곧 검사
- 배포 스크립트: D-55처럼 스테이징 PC에서 첫 배포·두 번째 배포·롤백·깨진 zip 자동 복구를 사람이 실행해 확인
