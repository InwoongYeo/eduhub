# 런북 (NFR-06)

사람이 AI 없이 따라 할 수 있는 빌드·배포·롤백·장애 대응 절차. 대상은 **스테이징**(스테이징 PC 한 대, 자체 호스팅 러너)이다. 운영(prod) 배포·HTTPS는 아직 정하지 않았다(9장).

- 기준 결정: D-54(환경별 설정), D-55(백엔드 배포), D-56(프론트 배포), D-57(배포 변수 검사), D-58(러너 확인)
- 명령은 모두 **Windows PowerShell 5.1**. `&&` 대신 `;`를 쓴다. "관리자 창"은 PowerShell을 우클릭 → 관리자 권한으로 실행
- 새 PC에서 `.\scripts\*.ps1`이나 `npm`이 "스크립트를 실행할 수 없으므로…"로 막히면 실행 정책 때문이다. `Get-ExecutionPolicy`로 확인하고, 그 창에서만 풀려면 `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass`
- 명령의 저장소 경로는 `D:\Source\workspace\eduhub` 기준이다. 다른 곳에 받았으면 바꿔 쓴다
- 표의 **확인** 열: `확인함`은 2026-12-03~04 스테이징 PC에서 실제로 해 본 절차, `미확인`은 아직 해 보지 않은 절차다. 미확인 절차를 처음 해 보면 결과를 이 문서와 해당 D-번호에 적는다

## 0. 한눈에 보기

| 항목 | 값 |
|---|---|
| 스테이징 PC 폴더 `<Root>` | `D:\eduhub-staging\backend` (GitHub `staging` 변수 `BACKEND_ROOT`) |
| 주소 | `http://localhost:9080` (`APP_URL`). Windows가 TCP 8056~8155를 예약해 8080 대신 9080(`SERVER_PORT`) |
| 백엔드 실행 | 작업 스케줄러 `EduHubBackend` → `java -Dspring.profiles.active=staging -Dlogging.file.name=logs\backend.log -jar current.jar`, 작업 폴더 `<Root>` (그래서 `config\application.properties`를 읽고 로그가 `<Root>\logs`에 쌓인다). NETWORK SERVICE, 부팅 시 시작, 비정상 종료 시 1분 간격 3회 재시작 |
| 백엔드 설정 | `<Root>\config\application.properties` (배포 스크립트가 비밀로 씀. 상속을 끊어 관리자·SYSTEM 전체, 러너 수정, 작업 계정 읽기만) |
| 프론트 | `<Root>\web\current`(정션) → `web\releases\web-<SHA12>`. 백엔드가 서빙(재시작 없음) |
| 로그 | `<Root>\logs\backend.log` |
| 버전 이름 | 백엔드 `eduhub-<커밋 SHA 12자리>`, 프론트 `web-<커밋 SHA 12자리>` |
| 버전 기록 | `<Root>\current.version`·`previous.version`, `<Root>\web\current.version`·`previous.version` |
| 보관 | 각각 최근 5개 (current·previous는 지우지 않음) |
| 확인 주소 | `/api/v1/health`(백엔드), `/version.txt`(프론트 버전), `/courses`(화면) |
| 로그인 | staging 쿠키는 `Secure`라 스테이징 PC의 `http://localhost`에서만 된다(D-56 Q5) |

## 1. 스테이징 PC 처음 준비 (한 번)

| 단계 | 할 일 | 확인 |
|---|---|---|
| 1-1 | JDK 21 설치, `java -version` | 확인함 |
| 1-2 | DB 준비. 지금 스테이징은 이 PC의 docker-compose MySQL을 쓴다: 저장소 루트에서 `docker compose up -d`. Docker Desktop은 보통 **사용자가 로그인해야** 켜지므로 재부팅 뒤에는 5-1을 따른다 | 확인함 |
| 1-3 | 관리자 창, 저장소 루트에서 `.\scripts\register-backend-task.ps1 -Root D:\eduhub-staging\backend` (다시 실행해도 안전, 작업은 시작하지 않음). D-63 이전에 실행했으면 러너가 `config`에 쓰지 못하므로 다시 실행한다 | 확인함(러너 권한 포함, 2026-12-08 러너 rollback 성공, D-63) |
| 1-4 | 자체 호스팅 러너 등록 (아래) | 확인함(NETWORK SERVICE 서비스, 2026-12-08 러너로 배포 성공) |
| 1-5 | GitHub Settings → Environments → `staging`: 필수 검토자, 비밀 `DB_URL`·`DB_USERNAME`·`DB_PASSWORD`·`EDUHUB_JWT_SECRET`, 변수 `BACKEND_ROOT`·`APP_URL`·`SERVER_PORT`·`EDUHUB_WEB_ROOT=<Root>\web\current`. `EDUHUB_JWT_SECRET`은 32바이트 이상 임의 값(아래 명령) | 확인함(필수 검토자·`main` 배포 브랜치 제한 2026-12-08, 승인 뒤 실행됨) |
| 1-6 | 첫 백엔드 배포(3장 또는 2장). **비밀과 `EDUHUB_WEB_ROOT`를 함께** 줘야 정적 파일 서빙이 켜진다 | 확인함 |
| 1-7 | 첫 프론트 배포(3장 또는 2장) | 확인함 |

**JWT 비밀 만들기(1-5).** 출력된 값을 GitHub 비밀에 붙여 넣고, 창을 닫는다.

```powershell
$b = New-Object byte[] 48; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

**러너 등록(1-4).** GitHub 저장소 Settings → Actions → Runners → New self-hosted runner → Windows를 고르면 내려받기·설정 명령과 토큰이 나온다. 그 화면의 명령을 관리자 창에서 따라 하되, 설정 단계(`config.cmd`)는 **화면의 URL·토큰을 그대로 복사**하고 라벨과 서비스 등록을 붙인다.

```powershell
.\config.cmd --url https://github.com/<소유자>/eduhub --token <화면의 토큰> --labels eduhub-staging --runasservice
```

- 러너 이름·작업 폴더 등을 물으면 Enter로 기본값을 쓴다
- 등록 토큰은 1회용이고 약 1시간 뒤 만료된다(명령 기록에 남아도 위험이 낮다)
- 서비스 계정은 기본 NETWORK SERVICE로 둔다(1-3의 권한이 이 계정 기준). 다른 계정을 쓰면 1-3을 `-RunnerAccount '<계정>'`으로 다시 실행한다
- 등록 뒤 Runners 목록에서 라벨에 `eduhub-staging`이 있는지(`self-hosted, Windows, X64, eduhub-staging`)와 상태 Idle을 확인한다
- 공개 저장소다. 워크플로는 `pull_request`로 러너를 쓰지 않는다(포크 PR 코드가 이 PC에서 돌 수 있음). 이 규칙을 바꾸지 않는다

## 2. 평소 배포 (자동: 병합 → 승인)

1. PR을 `main`에 병합한다(CI 통과 필수, D-52). `backend/**`가 바뀌면 `deploy-backend`, `frontend/**`가 바뀌면 `deploy-frontend`가 시작된다(이름을 바꾸기 전 실행은 `Deploy backend (staging)`·`Deploy frontend (staging)`으로 보인다, D-60). `scripts/`·`docs/`·`.github/`만 바뀐 병합은 배포하지 않는다
2. 빌드 잡(ubuntu)이 끝나면 deploy 잡이 `staging` 승인을 기다린다(Pending). **승인 전에 2-1을 확인한다**
3. Actions의 실행 화면 → Review deployments(푸시로 시작된 실행의 요약 화면에서는 "Deployment protection rules" 상자의 **Start all waiting jobs**) → `staging` 체크 → Approve and deploy
4. deploy 잡이 끝나면 4장 확인을 한다. 잡이 실패했으면 Deploy 단계 로그의 마지막 `ERROR` 줄을 본다
   - `restored <버전> (healthy)`: 스크립트가 직전 버전으로 되돌렸다. 서비스는 직전 버전으로 돌고 있다. 백엔드에서 `failed before it was started (<원인>)`가 붙어 있으면 새 jar를 띄우기도 전에(작업을 멈춘 뒤 config 쓰기·jar 복사·작업 시작 중) 실패한 것이다(D-64). 괄호 안 원인을 7장에서 찾아 고친 뒤 다시 배포한다. 새 jar는 띄운 적이 없어 `releases`에 남아 있으니 `-Version`(수동 실행은 `version` 입력)으로 다시 배포할 수 있다
   - `no previous release`(첫 배포 실패), `did not come back either`(되돌린 버전도 안 뜸), `restoring <버전> failed too`(백엔드 되돌리기 중 오류), `could not be restored`(정션 복구 실패): **아무것도 서빙되지 않을 수 있다**. 5장으로 상태를 보고 7장·6장으로 간다
   - 작업을 멈추기 전의 입력·환경 검사 실패(`secrets are partly set`, `jar not found`, `is already the current version` 등)는 서비스를 건드리지 않는다. 떠 있던 버전이 그대로 돈다
   - Deploy 단계는 통과하고 `Smoke test` 단계만 실패: 롤백하지 않은 상태다. 새 버전이 서빙 중이니 4장으로 확인하고 필요하면 6장으로 되돌린다

### 2-1. 승인 전 확인 (D-58)

먼저 Actions → `runner-check` → Run workflow(기본값 그대로)를 실행하면 1번(러너)과 3번(DB)을 한 번에 볼 수 있다(D-71). 1분 안에 시작하지 않고 Queued로 남으면 러너가 Offline이다(1번 조치). `Database port` 단계가 실패하면 DB가 꺼져 있다(3번 조치). 실행 요약(Summary)에 현재·직전 버전과 서비스 응답이 표로 남는다. 2번(환경 설정)과 4번(대기 중 배포)은 화면에서 직접 본다.

1. **러너가 켜져 있는가**: Settings → Actions → Runners에서 라벨 `eduhub-staging` 러너가 **Idle**(또는 Active)인지 본다
   - Offline이거나 목록에 없으면 승인하지 않는다. 승인해도 deploy 잡은 바로 실패하지 않고 Queued로 최대 24시간 기다리다 종료(취소 또는 실패로 표시)된다(`timeout-minutes`는 대기 시간에 적용되지 않음)
   - 스테이징 PC 관리자 창에서 `Get-Service actions.runner.*`로 이름을 확인하고 `Start-Service <이름>`. 다시 Idle이 되면 승인한다
2. **staging 환경 설정이 갖춰졌는가**: Settings → Environments → `staging`
   - 비밀 넷(`DB_URL`·`DB_USERNAME`·`DB_PASSWORD`·`EDUHUB_JWT_SECRET`)이 모두 있다. 변수 `EDUHUB_WEB_ROOT`·`SERVER_PORT`만 있고 비밀이 없으면 백엔드 배포가 시작 전에 거부된다(D-57)
   - 변수 `BACKEND_ROOT`, `APP_URL`(포트가 `SERVER_PORT`와 같음), `EDUHUB_WEB_ROOT=<BACKEND_ROOT>\web\current`
3. **DB가 떠 있는가**: 백엔드는 시작할 때 Flyway가 DB에 접속한다. Docker가 꺼져 있으면 새 jar가 헬스 체크에 실패해 직전 버전으로 되돌아간다(2026-12-04 실제로 겪음). 스테이징 PC에서 `docker compose ps`로 MySQL이 Up인지 본다
4. **다른 배포가 대기 중인가**: 두 배포는 동시 실행 그룹 `deploy-staging`을 공유한다. 한 실행이 승인 대기인 동안 다른 쪽은 Queued로 기다린다(2026-12-04 확인). 같은 그룹에서 대기할 수 있는 실행은 하나라, 세 번째 실행이 오면 대기 중인 것이 취소된다. 취소된 실행은 Re-run으로 다시 돌린다(artifact 30일 보관)

승인 뒤 deploy 잡이 몇 분 넘게 Queued로 남으면 1번(러너)부터 다시 본다.

## 3. 사람이 직접 배포 (스테이징 PC에서)

러너가 없거나 GitHub를 쓸 수 없을 때. **배포 스크립트는 사람이 관리자 창에서 실행한다**(Claude는 거부 규칙으로 실행하지 않는다).

- GitHub 배포가 진행 중이거나 승인 대기 중일 때 직접 배포하지 않는다. 프론트 스크립트만 잠금(`web\.lock`)이 있고 **백엔드 스크립트에는 잠금이 없어** 둘이 겹치면 작업 중지·jar 교체가 엉킨다

### 3-1. 빌드

```powershell
cd D:\Source\workspace\eduhub; git switch main; git pull --ff-only; $sha = (git rev-parse HEAD).Substring(0, 12); $sha
```

백엔드 jar (JDK 21):

```powershell
cd backend; .\gradlew.bat bootJar; Copy-Item build\libs\eduhub-0.0.1-SNAPSHOT.jar "D:\eduhub-staging\eduhub-$sha.jar"; cd ..
```

프론트 zip (Node `^20.19.0 || >=22.12.0`):

```powershell
cd frontend; npm ci; npm run generate:api; npm run build:web -- "web-$sha"; Compress-Archive -Path dist-web\* -DestinationPath "D:\eduhub-staging\web-$sha.zip" -Force; cd ..
```

- 파일 이름이 버전이다. 스크립트는 `eduhub-<12 hex>.jar`, `web-<12 hex>`만 받는다
- `generate:api`는 JDK와 인터넷(생성기 jar 내려받기)이 필요하다. 내려받기가 429 등으로 실패하면 잠시 뒤 다시 실행한다(D-53)
- `build:web` 대신 원격 경로 변수를 손으로 넣어 빌드하지 않는다(D-56)

### 3-2. 비밀 넣기 (백엔드 배포 창에서만)

백엔드 스크립트는 비밀 넷이 모두 있을 때만 설정 파일을 새로 쓴다. 넷 다 없으면 기존 설정 파일을 그대로 쓰지만, 그때 `EDUHUB_WEB_ROOT`·`SERVER_PORT`가 있으면 거부한다(D-57). 이 창에서만 설정한다. `DB_URL`·`DB_USERNAME`은 입력할 때 화면에 보이고, 비밀번호와 JWT 비밀은 가려진다.

```powershell
$env:DB_URL = Read-Host 'DB_URL'; $env:DB_USERNAME = Read-Host 'DB_USERNAME'; $env:DB_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR((Read-Host 'DB_PASSWORD' -AsSecureString))); $env:EDUHUB_JWT_SECRET = [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR((Read-Host 'EDUHUB_JWT_SECRET' -AsSecureString))); $env:SERVER_PORT = '9080'; $env:EDUHUB_WEB_ROOT = 'D:\eduhub-staging\backend\web\current'
```

- `DB_URL` 형식: `jdbc:mysql://localhost:3306/eduhub`
- 설정 파일을 그대로 두고 jar만 바꾸려면 위 여섯 변수를 하나도 설정하지 않은 새 창에서 실행한다
- **배포가 끝나면 창을 닫거나 변수를 지운다.** 남겨 두면 비밀이 그 창에 평문으로 남고, 같은 창에서 이어 실행한 `-Version`·`-Rollback`이 설정 파일을 다시 쓴다

```powershell
Remove-Item Env:DB_URL, Env:DB_USERNAME, Env:DB_PASSWORD, Env:EDUHUB_JWT_SECRET, Env:SERVER_PORT, Env:EDUHUB_WEB_ROOT -ErrorAction SilentlyContinue
```

### 3-3. 배포 명령

관리자 창, 저장소 루트에서. `<SHA12>`는 버전 이름의 12자리로 바꾼다.

백엔드 새 빌드:
```powershell
.\scripts\deploy-backend.ps1 -Root D:\eduhub-staging\backend -Jar D:\eduhub-staging\eduhub-<SHA12>.jar -HealthUrl http://localhost:9080/api/v1/health
```
백엔드 보관본:
```powershell
.\scripts\deploy-backend.ps1 -Root D:\eduhub-staging\backend -Version eduhub-<SHA12> -HealthUrl http://localhost:9080/api/v1/health
```
백엔드 직전으로:
```powershell
.\scripts\deploy-backend.ps1 -Root D:\eduhub-staging\backend -Rollback -HealthUrl http://localhost:9080/api/v1/health
```
프론트 새 빌드:
```powershell
.\scripts\deploy-frontend.ps1 -Root D:\eduhub-staging\backend -Zip D:\eduhub-staging\web-<SHA12>.zip -AppUrl http://localhost:9080
```
프론트 보관본:
```powershell
.\scripts\deploy-frontend.ps1 -Root D:\eduhub-staging\backend -Version web-<SHA12> -AppUrl http://localhost:9080
```
프론트 직전으로:
```powershell
.\scripts\deploy-frontend.ps1 -Root D:\eduhub-staging\backend -Rollback -AppUrl http://localhost:9080
```

- `-HealthUrl`·`-AppUrl`을 빼면 8080을 본다. 이 PC에서는 반드시 9080을 준다
- 백엔드: 작업 중지 → (비밀이 있으면) 설정 쓰기 → `current.jar` 교체 → 시작 → 헬스 200(기본 120초). 실패하면 직전 jar·설정으로 되돌리고 exit 1, 실패한 새 jar는 지운다
- 프론트: 풀기 → 정션 교체 → 확인(`/`·`/courses`·두 `remoteEntry.js`·`/version.txt`, 30초). 실패하면 정션을 되돌리고 exit 1, 실패한 폴더는 지운다
- 둘 다 `OK: ...`로 끝나면 성공이다. 이어서 4장 확인

## 4. 배포 뒤 확인

```powershell
$b='http://localhost:9080'; Get-Content D:\eduhub-staging\backend\current.version, D:\eduhub-staging\backend\web\current.version; foreach ($p in '/api/v1/health','/courses','/version.txt') { $r = Invoke-WebRequest "$b$p" -UseBasicParsing; "$p $($r.StatusCode)" }
```

- 두 버전 파일이 배포한 버전이고 세 주소가 200이면 된다. 빨간 오류가 나오면 그 주소가 200이 아닌 것이다(`Invoke-WebRequest`는 오류 응답에서 예외를 던진다)
- 브라우저(스테이징 PC)에서 `http://localhost:9080/courses`가 과정 목록을 그리는지, 로그인 → 신청 화면이 열리는지 본다. 화면 일부가 "화면을 불러오지 못했습니다"면 해당 원격의 `remoteEntry.js`를 확인한다(7장)

## 5. 상태 보기·로그

작업 상태:
```powershell
Get-ScheduledTask EduHubBackend | Select-Object State; Get-ScheduledTaskInfo EduHubBackend | Select-Object LastRunTime, LastTaskResult
```
최근 로그:
```powershell
Get-Content D:\eduhub-staging\backend\logs\backend.log -Tail 100 -Encoding UTF8
```
기동 실패 원인:
```powershell
Select-String -Path D:\eduhub-staging\backend\logs\backend.log -Pattern 'Application run failed','Caused by' -Encoding UTF8 | Select-Object -Last 10
```
보관 중인 버전과 정션 대상:
```powershell
Get-ChildItem D:\eduhub-staging\backend\releases; Get-ChildItem D:\eduhub-staging\backend\web\releases; (Get-Item D:\eduhub-staging\backend\web\current).Target
```
포트 예약 범위:
```powershell
netsh int ipv4 show excludedportrange protocol=tcp
```
백엔드 수동 중지·시작(관리자 창): `Stop-ScheduledTask EduHubBackend`, `Start-ScheduledTask EduHubBackend`

### 5-1. 재부팅 뒤 (미확인)

작업은 부팅 때 시작하지만 Docker Desktop은 보통 로그인 뒤에 켜진다. 그 사이 MySQL이 없으면 백엔드가 재시작 3회(1분 간격)를 다 쓰고 멈출 수 있다.

1. 스테이징 PC에 로그인하고 저장소 루트에서 `docker compose ps`로 MySQL이 Up인지 본다(아니면 `docker compose up -d`)
2. `http://localhost:9080/api/v1/health`가 200이 아니면 관리자 창에서 `Start-ScheduledTask EduHubBackend`
3. 1분쯤 뒤 4장 확인
4. 러너 서비스도 확인한다(2-1의 1번)

## 6. 롤백

**먼저 되돌리고, 원인은 나중에 찾는다.**

| 방법 | 절차 | 확인 |
|---|---|---|
| GitHub에서 | Actions → `deploy-backend` 또는 `deploy-frontend` → Run workflow → 브랜치 `main` → `rollback` 체크(직전 한 단계) 또는 `version`에 보관된 버전 입력(둘 중 하나만) → 승인(2-1 확인) | 백엔드 `rollback`·프론트 `version` 확인함(2026-12-08), 백엔드 `version`·프론트 `rollback` 확인함(2026-12-09·12-10),  |
| 스테이징 PC에서 | 3-3의 `-Rollback` 또는 `-Version` | 확인함 |

- `-Rollback`은 한 단계만 간다(되돌린 뒤 `previous.version`이 빈다). 더 이전으로는 `-Version`을 쓴다. 보관된 버전은 5장 명령으로 본다
- 수동 실행은 빌드하지 않는다. PC에 남은 5개 안에서만 고를 수 있다. 그보다 오래된 버전은 3-1로 그 커밋을 다시 빌드한다
- 프론트 롤백은 백엔드 재시작이 없다. 이미 화면을 연 브라우저도 다음 요청에서 이전 버전을 받는다(D-56, `Last-Modified` 끔)
- **백엔드 롤백과 DB (미확인 절차):** 스크립트는 DB를 되돌리지 않는다. 새 버전이 Flyway 마이그레이션을 적용했다면:
  - 이전 jar는 자기가 모르는 마이그레이션을 무시하고 Flyway 단계를 통과한다(Flyway 기본값 `ignore-migration-patterns: *:future`, 이 프로젝트는 바꾸지 않음)
  - 그다음 Hibernate `ddl-auto: validate`가 엔티티와 스키마를 대조한다. 이전 코드가 쓰는 컬럼·테이블이 지워졌거나 이름·타입이 바뀌었으면 **기동이 실패**한다
  - 기동해도 요청에서 실패할 수 있다: 기본값 없는 `NOT NULL` 컬럼 추가, 새 `UNIQUE`·`CHECK` 제약은 이전 코드의 INSERT를 깨뜨린다
  - 확인: 저장소 루트에서 `git diff --stat <이전 SHA12> <새 SHA12> -- backend/src/main/resources/db/migration` (SHA12는 버전 이름 `eduhub-` 뒤 12자리). 새 파일이 없으면 롤백해도 된다. 있으면 SQL을 읽어 위 경우가 하나도 없을 때만 롤백하고, 있으면 롤백 대신 수정 버전을 배포한다(8장)

## 7. 장애 대응 (증상 → 원인 → 조치)

| 증상 | 흔한 원인 | 조치 |
|---|---|---|
| 백엔드 배포가 "did not become healthy"로 실패, 직전 버전으로 복구됨 | DB가 꺼져 있음(`Communications link failure` / `Connection refused`) | `docker compose up -d` 후 다시 배포. 5장 "기동 실패 원인"으로 로그 확인 |
| 백엔드 배포가 `did not come back either`로 실패, health 응답 없음 | DB가 꺼져 있어 직전 버전도 못 뜸. 그 사이 작업 스케줄러의 재시작(1분 간격 3회)도 소진됨(2026-12-10 실제로 겪음) | Docker Desktop을 켜고 `docker compose up -d` → MySQL healthy 확인 → 관리자 창에서 `Start-ScheduledTask EduHubBackend` → 4장 확인(직전 버전이 뜬다). 실패한 새 버전은 스크립트가 지웠으니 다시 배포하려면 그 실행의 Re-run(빌드부터) |
| 백엔드 배포가 "secrets are partly set"로 실패 | 비밀 넷 중 일부만 있음 | 넷 다 넣거나 넷 다 비움 |
| 백엔드 배포가 "EDUHUB_WEB_ROOT, SERVER_PORT set but no secrets were passed"로 실패 | 비밀 없이 두 변수만 줌(D-57) | 비밀 넷을 함께 주거나 두 변수를 비움 |
| "Port 8080 was already in use" 또는 기동 안 됨 | Windows가 8080을 예약 | `SERVER_PORT=9080`과 `-HealthUrl http://localhost:9080/...`로 배포 |
| 프론트 첫 배포가 확인 단계에서 실패, `/courses` 404 | 백엔드가 `eduhub.web-root` 없이 떠 있음(비밀 없이 배포해서 설정이 안 써짐) | 3-2로 비밀과 `EDUHUB_WEB_ROOT`를 함께 주고 백엔드 재배포 후 프론트 배포. 로그에 `eduhub.web-root 폴더가 없습니다` 경고가 보이면 서빙은 켜진 상태 |
| 화면 일부 "화면을 불러오지 못했습니다" | 원격 `remoteEntry.js`가 없거나 404 | `/mfe/course/remoteEntry.js`·`/mfe/enrollment/remoteEntry.js` 확인, 직전 프론트로 롤백 |
| `http://<IP>:9080`에서 로그인이 안 됨 | staging 쿠키 `Secure` | 스테이징 PC의 `http://localhost:9080`에서 로그인(HTTPS는 9장) |
| deploy 잡이 승인 뒤에도 Queued | 러너 Offline, 또는 러너 라벨에 `eduhub-staging`이 없음 | 2-1의 1번. 라벨은 Settings → Actions → Runners → 러너 → Labels에서 추가 |
| deploy 잡이 승인 없이 바로 시작됨 | `staging` 환경에 필수 검토자가 없음 | Settings → Environments → `staging` → Required reviewers 설정(1-5) |
| Deploy 단계가 `PSSecurityException` / `UnauthorizedAccess`로 실패(로그에 `_temp\<guid>.ps1 cannot be loaded`) | 러너 계정의 PowerShell 실행 정책이 러너가 만든 단계 스크립트를 막음 | deploy 잡의 기본 shell이 `-ExecutionPolicy Bypass`로 그 프로세스만 푼다(D-62). 옛 커밋의 실행(Re-run 포함)이면 이 설정이 없으므로 최신 `main`에서 Run workflow로 실행(입력은 6장) |
| 대기 중이던 배포가 Cancelled | 같은 그룹에 세 번째 실행이 옴. 또는 승인 대기 중인 다른 실행(옛 실행의 Re-run 등)이 그룹을 쥠(`Canceling since a higher priority waiting request for deploy-staging exists`) | 대기 중인 실행이 원하는 실행인지 확인. 옛 실행이면 취소하고 `main`에서 Run workflow로 다시 실행 |
| 수동 실행이 `set rollback, or a version like eduhub-<12 hex digits>`(백엔드)·`web-<12 hex digits>`(프론트)로 실패 | Run workflow에서 입력 없이 실행. 수동 실행은 build 잡을 건너뛰어 새로 빌드하지 않고 PC에 보관된 버전으로 바꾸기만 한다 | `version`에 보관된 버전(5장 `releases` 목록, 현재 버전 제외)을 넣거나 `rollback` 체크. 최신 코드를 올리려면 `backend/**`·`frontend/**`를 바꾼 PR을 병합한다 |
| 백엔드 배포가 `failed before it was started (Access to the path '...\config\application.properties.prev' is denied ...)`로 실패(D-64 이전 스크립트는 `Copy-Item : Access to the path ... is denied`) | 러너 계정에 `config` 쓰기 권한이 없음. D-63 이전 1-3 스크립트는 러너와 작업 계정이 같은 NETWORK SERVICE일 때 `config`에 읽기만 남겼다 | 최신 `main`에서 1-3을 다시 실행(관리자 창). 그 전에 급하면 관리자 창에서 `icacls D:\eduhub-staging\backend\config /grant "*S-1-5-20:(OI)(CI)M"`. 끝이 `restored <버전> (healthy)`면 스크립트가 직전 버전을 다시 띄웠다(D-64). 그 밖의 끝(D-64 이전 스크립트 포함)이면 4장으로 백엔드가 떠 있는지 확인하고, 안 떠 있으면 관리자 창에서 `Start-ScheduledTask EduHubBackend` |
| 백엔드 배포가 `failed before it was started (<원인>)`로 실패(위 행 외의 원인) | 작업을 멈춘 뒤 새 jar를 띄우기 전 단계(config 쓰기, `current.jar` 복사, 작업 시작) 실패. 예: `current.jar`를 다른 프로세스가 잡고 있음, 러너 계정에 작업 시작 권한이 없음, 디스크 부족 | 끝이 `restored <버전> (healthy)`면 직전 버전이 돌고 있다. 원인을 고친 뒤 다시 배포한다(새 jar는 `releases`에 남아 있어 `-Version`으로 가능). 끝이 `restoring <버전> failed too`나 `did not come back either`면 같은 원인이 되돌리기도 막은 것이니 원인을 고치고 관리자 창에서 `Start-ScheduledTask EduHubBackend` 후 4장으로 확인 |
| 프론트 배포가 `another deploy-frontend run is in progress (web\.lock is held)`로 바로 실패 | 다른 프론트 배포가 잠금을 쥐고 있음 | 다른 실행이 끝난 뒤 다시 실행 |
| 프론트 배포가 `release web-… already exists; it is not overwritten`으로 실패 | 같은 버전 zip을 다시 `-Zip`으로 배포 | 이미 보관돼 있으니 `-Version web-…`으로 배포 |
| 배포 잡 실패 뒤 화면이 전혀 안 나옴 | 첫 배포 실패 또는 복구 실패(2장 4번의 `ERROR` 줄) | 5장으로 상태 확인, 보관본이 있으면 `-Version`으로 배포 |
| 설정 파일을 열 수 없음 | `config`는 상속을 끊어 관리자·SYSTEM·러너·작업 계정만 | 관리자 창에서 연다. 비밀 값이 들어 있으니 복사·공유하지 않는다 |

## 8. 핫픽스

1. **영향을 먼저 줄인다**: 직전 버전으로 롤백(6장). 원인이 이번 배포인지 모르면 백엔드·프론트 중 바뀐 쪽부터
2. `main`에서 브랜치 `fix/<요약>`를 만든다. 고친 코드에 실패하던 테스트를 함께 넣는다
3. 로컬에서 CI와 같은 명령을 돌린다: 백엔드 `.\gradlew.bat spotlessCheck test jacocoTestCoverageVerification`, 프론트 `npm ci; npm run generate:api; npm run lint; npm test -- --ci; npm run build`
4. PR → CI 통과 → 병합(`main` 직접 푸시는 막혀 있다, D-52) → 2장 절차로 승인·배포 → 4장 확인
5. `docs/requirements.md`에 원인과 조치를 기록한다(새 결정이면 다음 D-번호)

**핫픽스 훈련(NFR-06 검증 방법).** 2026-12-10 1회 실시(AI 사용, 포스트모템 `docs/postmortem/2026-12-10-course-title-drill.md`, D-73): 과정 목록 제목 오타를 넣어 배포 → 탐지 → 롤백까지 4분, 수정 버전 배포까지 11분. 막힌 곳(승인 버튼 이름, DB 복구 뒤 작업 재시작)은 2장·7장에 반영했다. AI 없이 하는 훈련은 아직이다. 일부러 작은 결함(예: 과정 목록 화면 문구)을 `main`에 넣어 배포한 뒤, 이 런북만 보고 ① 롤백 ② 수정 PR ③ 재배포 ④ 확인까지 걸린 시간과 막힌 곳을 적는다. 막힌 곳은 이 문서에 반영한다.

## 9. 아직 정하지 않은 것

- **운영(prod) 배포**: 서버·DB·배포 방식 미정. `application-prod.yml`은 `staging`과 같게 유지하고 사람만 고친다(D-54)
- **HTTPS**: 정하면 staging도 `http://<IP>` 로그인이 가능해진다
- **DB 백업·복구**: 스테이징 DB(docker-compose MySQL 볼륨)의 백업 절차가 없다. 운영 전에 정한다
- **러너·워크플로 실제 실행**: 1-4·1-5와 GitHub에서의 배포·롤백(2장, 6장)은 처음 해 볼 때 결과를 적는다
