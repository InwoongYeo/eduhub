# 구현계획: 프론트 스테이징 배포 (NFR-06, D-50·D-55 후속)

- 설계: `docs/design/frontend-deploy.md` (2026-12-04 승인, Q1~Q6 모두 제안대로)
- 브랜치: `feat/deploy-frontend` 하나, PR 하나
- 상태: 승인 (2026-12-04)

| 작업 | 담당 | 완료 명령 |
|---|---|---|
| T1 `/api` 밖 GET·HEAD 공개 (`NonApiReadMatcher`) | implementer → reviewer | `.\gradlew.bat test`, `.\gradlew.bat spotlessCheck` (`backend/`에서) |
| T2 web-root 정적 파일 서빙 (SPA 대체, 캐시 헤더) | implementer → reviewer | 같음 |
| T3 `npm run build:web` | implementer → reviewer | `npm run build:web -- web-000000000000` (`frontend/`에서), `npm run lint` |
| T4 `scripts/deploy-frontend.ps1` | implementer → reviewer | PowerShell 파서 검사(메인이 실행 — 거부 규칙 때문에 서브에이전트는 이 파일을 셸 명령에 쓸 수 없다, 읽기는 Read 도구로) |
| T5 `deploy-frontend.yml`, 동시 실행 그룹 `deploy-staging` | 메인 | actionlint (개발자 터미널 또는 메인) |
| T6 문서: D-56, CLAUDE.md 3개, `.env.example` | 메인 | — |
| T7 스테이징 PC 확인 | 메인 + **개발자**(관리자 창) | 백엔드 재배포(`EDUHUB_WEB_ROOT`), 프론트 첫 배포·두 번째·롤백·깨진 zip, 브라우저 `http://localhost:9080` |
| — critical-reviewer 최종 검토 → PR | 메인 | |

순서: T1 → T2 → T3 → T4 → T5 → T6 → T7 → 최종 검토 → PR.
T1·T2는 백엔드, T3은 프론트, T4·T5는 배포라 서로 파일이 겹치지 않는다. 다만 T7이 모두를 함께 쓰므로 한 PR로 묶는다.

공통: 기존 테스트는 고치지 않는다 — 깨지면 구현을 고친다. 스크립트는 ASCII만(D-55).

---

## T1. `/api` 밖 GET·HEAD 공개 (설계 3-4, Q1)

| 파일 | 변경 |
|---|---|
| `global/security/NonApiReadMatcher.java` (새) | `RequestMatcher`. 메서드가 GET·HEAD이고 경로(`request.getRequestURI()`에서 컨텍스트 경로를 뺀 값)가 `/api/`로 시작하지 않고 `/api`와 같지도 않으면 true |
| `global/config/SecurityConfig.java` | `PUBLIC_PATHS`에 `new NonApiReadMatcher()` 추가, 주석에 이유(D-56, `/api` 밖에는 정적 파일만) |

테스트:
- `global/security/NonApiReadMatcherTest`(단위): `GET /` true, `GET /courses` true, `HEAD /x.js` true, `POST /courses` false, `GET /api/v1/courses` false, `GET /api` false, `GET /apix` true
- 기존 `SecurityConfig` 관련 테스트(`CsrfProtectionTest` 등) 전부 통과

## T2. web-root 정적 파일 서빙 (설계 3-1~3-3, Q2)

| 파일 | 변경 |
|---|---|
| `global/web/WebRootConfig.java` (새) | `@Configuration @ConditionalOnProperty("eduhub.web-root")` `WebMvcConfigurer`. `addResourceHandlers`: `/**` → `file:<web-root>/`, 리소스 체인에 `SpaFallbackResourceResolver`. 시작 때 폴더가 없으면 경고 로그만(배포 전 첫 기동 대비, 요청은 404) |
| `global/web/SpaFallbackResourceResolver.java` (새) | `PathResourceResolver` 확장. 파일이 있으면 그 파일. 없으면: 요청 경로가 `mfe/`로 시작하면 null(404), 마지막 조각에 `.`이 없으면 `index.html`, 그 밖은 null |
| `global/web/StaticCacheHeaderFilter.java` 또는 핸들러 설정 | 응답이 정적 파일일 때 `**/assets/**` → `public, max-age=31536000, immutable`, 그 밖 → `no-cache`. 구현 방식은 implementer가 고르되 `/api` 응답에는 붙이지 않는다 |

- `/api/**`는 핸들러 매핑 순서상 컨트롤러가 먼저 받는다. 없는 API가 정적 처리기로 넘어가 `index.html`이 되지 않는지(경로에 `.`이 없으므로 위험) 반드시 막는다: 리졸버에서 `api/`로 시작하면 null
- `eduhub.web-root` 설정 키는 `application.yml`에 넣지 않는다(기본 없음 = 꺼짐)

테스트 `global/web/WebRootTest`(`@SpringBootTest` + `@AutoConfigureMockMvc`, `@TempDir`에 `index.html`·`assets/a-1234.js`·`mfe/course/remoteEntry.js`·`mfe/course/assets/b-5678.js`를 만들고 `@DynamicPropertySource`로 `eduhub.web-root`):
- `GET /` → 200 `index.html` 본문, `Cache-Control: no-cache`
- `GET /courses`, `GET /admin/courses` → `index.html`, `no-cache`
- `GET /assets/a-1234.js`, `GET /mfe/course/assets/b-5678.js` → 200, `immutable`
- `GET /mfe/course/remoteEntry.js` → 200, `no-cache`
- `GET /mfe/course/none.js`, `GET /mfe/course/x`, `GET /x.js` → 404
- `GET /api/v1/none` → `index.html`이 아님(JSON 오류 또는 401)
- `GET /..%2f..%2fwindows/win.ini`, `GET /%2e%2e/secret` → 404, `@TempDir` 밖 파일 내용이 나오지 않음
- `POST /courses` → 200이 아님
- 만료·위조 `EDUHUB_AT` 쿠키를 붙인 `GET /courses` → 200
- web-root 없는 기본 설정에서 `GET /courses` → 404 (기존 테스트 클래스와 같은 컨텍스트, 새 테스트 1건)

## T3. `npm run build:web` (설계 4)

| 파일 | 변경 |
|---|---|
| `frontend/scripts/build-web.mjs` (새) | 인자 1개(버전, 없으면 `local`, 형식 `web-<12 hex>` 또는 `local`). 설계 4의 변수 4개를 넣어 `npm run build -w apps/course-mfe`·`apps/enrollment-mfe`·`apps/shell`를 차례로 실행(`child_process.spawnSync`, `shell: true`는 Windows `npm.cmd` 때문). `dist-web/`을 지우고 다시 만들어 복사(`fs.cpSync`), `version.txt` 작성, 세 파일 확인 |
| `frontend/package.json` | `"build:web": "node scripts/build-web.mjs"` |
| `.gitignore` | `frontend/dist-web/` |
| `frontend/eslint.config.mjs` | `dist-web` 제외(기존 dist 제외와 같게), `scripts/*.mjs`가 node 전역을 쓰면 globals 설정 |

- 완료 확인: `dist-web/index.html`의 스크립트 경로가 `/assets/`로 시작, `dist-web/mfe/course/remoteEntry.js`가 있고 shell 산출물 안에 `/mfe/course/remoteEntry.js` 문자열이 있음

## T4. `scripts/deploy-frontend.ps1` (설계 5-1·5-2, Q3)

- `scripts/deploy-backend.ps1`의 구조·이름(`Write-Step`, `Fail`, `Read-Text`, `Write-Text`, 매개변수 집합)을 따른다
- 매개변수: `-Root`(필수), 집합 `Zip`/`Version`/`Rollback`, `-AppUrl`(기본 `http://localhost:8080`), `-CheckTimeoutSec`(기본 30), `-Keep`(기본 5)
- 버전 형식 `^web-[0-9a-f]{12}$`
- 새 빌드: zip 이름이 버전 형식인지 → `releases\<ver>`이 이미 있으면 실패 → 임시 폴더에 `Expand-Archive` → `version.txt`·`index.html`·두 `remoteEntry.js` 확인 → `releases\<ver>`로 이동
- 정션 교체: `current`가 있으면 정션인지 확인(일반 폴더면 실패, 지우지 않음) → 지우기(`[IO.Directory]::Delete($path)` — 정션만 지우고 대상은 남김) → `New-Item -ItemType Junction`
- 확인: 설계 5-2의 다섯 가지, `-CheckTimeoutSec` 동안 2초 간격 재시도
- 실패: 정션을 직전 버전으로(직전 없으면 정션 삭제), 새 빌드였으면 그 폴더 삭제, exit 1
- 성공: `current.version`·`previous.version`(롤백이면 비움), 정리는 `deploy-backend.ps1`과 같은 규칙(폴더 기준)
- 헤더 주석에 사용법·폴더 구조·`EDUHUB_WEB_ROOT` 관계

## T5. 워크플로 (설계 5-3, Q4)

| 파일 | 변경 |
|---|---|
| `.github/workflows/deploy-frontend.yml` (새) | `deploy-backend.yml`과 같은 모양. build 잡: checkout → setup-node v7(Node 26, npm 캐시) → setup-java v6(temurin 21, 생성기) → 생성기 jar 캐시(D-53과 같은 키) → `npm ci` → `npm run generate:api` → `npm run build:web -- web-${SHA::12}` → `dist-web`을 `web-<SHA12>.zip`으로 → upload-artifact v7(30일). deploy 잡: staging 환경, sparse checkout `scripts`, download-artifact, `deploy-frontend.ps1`(push면 `-Zip`, 수동이면 `-Rollback`/`-Version`), 스모크 |
| `.github/workflows/deploy-backend.yml` | `concurrency.group`을 `deploy-staging`으로 |
| `.claude/settings.json` | 필요하면 없음 (워크플로 수정은 이미 ask) |

## T6. 문서

- `docs/requirements.md`: D-56(이 설계 요약, Q1~Q6 결정, 검증 결과), D-55 상태는 유효 그대로 두고 비고에 "동시 실행 그룹은 D-56에서 `deploy-staging`으로"
- `CLAUDE.md`(루트): 진행 상태·남은 후속 과제, 실행 명령에 `build:web`
- `backend/CLAUDE.md`: `global.web`과 `NonApiReadMatcher`, web-root 규칙
- `frontend/CLAUDE.md`: `build:web`, `dist-web`
- `.env.example`: `EDUHUB_WEB_ROOT`(백엔드 배포 스크립트가 config에 씀, D-56)

## T7. 스테이징 PC 확인 (개발자 관리자 창)

1. 이 브랜치로 jar 빌드(메인) → `EDUHUB_WEB_ROOT=D:\eduhub-staging\backend\web\current`와 함께 백엔드 배포
2. `npm run build:web -- web-<12 hex>`로 두 버전 + 깨진 zip 준비(메인)
3. 프론트 첫 배포·두 번째·롤백·깨진 zip(자동 복구), 상태 파일·`releases` 확인
4. 브라우저(메인, 내장 브라우저) `http://localhost:9080`: `/courses` 목록, 로그인 → `/enroll`·`/admin/courses` 원격 화면, 새로 고침(SPA 경로), 개발자 도구 네트워크에서 캐시 헤더
5. 막히면 멈추고 개발자에게 보고
