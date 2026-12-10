# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 프로젝트

EduHub: 사내 교육과정 조회·수강 신청 시스템 (정원 초과 시 대기자 등록). 요구사항(FR·NFR)과 결정 사항(D-xx)의 기준은 `docs/requirements.md`다.
진행 상태 (D-19): 백엔드는 FR-01~06(과정 조회·관리, 수강 신청·대기 순번·취소와 자동 승급, 정원 증가 시 자동 승급 D-41, 승급 시 비활성 대기자 취소 D-46), FR-07(내 신청 내역 조회, D-43), FR-08(관리자 회차 명단·수료 처리, D-44), FR-09(확정·승급 알림의 DB·로그 기록, D-42), NFR-02 과정 목록 1만 건·동시 부하 성능 검증(D-65·D-67·D-72), NFR-03 보안 점검과 비밀 정보 스캔(D-66), 사용자 비활성화 API와 열린 신청 정리·토큰 즉시 반영(D-68), 로그인 시도 횟수 제한(D-70)과 운영 인증용 쿠키 세션 API·CSRF(D-49), NFR-07 아키텍처 규칙 테스트(ArchUnit·ESLint, D-75)까지, 프론트엔드는 `shell`(로그인·메뉴·라우팅, D-50)이 Module Federation으로 `course-mfe`의 과정 조회·과정 관리 화면(FR-01, FR-03)·관리자 회차 명단·수료 화면(FR-08 UI, D-48)·관리자 사용자 관리 화면(D-69)과 `enrollment-mfe`의 임직원 과정 찾기·신청·취소·내 신청 내역 화면(FR-04~07 UI, D-47)을 불러오고, 인증은 쿠키 세션(`@eduhub/common`)으로 한다. 스테이징 배포는 스테이징 PC의 자체 호스팅 러너가 백엔드 jar(D-55)와 프론트 정적 파일(백엔드가 서빙, D-56)을 각각 배포·롤백하고, 절차는 런북(`docs/runbook.md`, D-59)에 있다. 핫픽스 훈련은 2026-12-10 AI를 써서 1회 했다(D-73, `docs/postmortem/`). 남은 후속 과제는 운영(prod) 배포·HTTPS·DB 백업, 런북의 미확인 절차 실행, AI 없이 하는 핫픽스 훈련(NFR-06).

## 디렉터리 지도

- `backend/`: Spring Boot 4.1.2 / Java 21 API 서버 (Gradle Kotlin DSL). 규칙은 `backend/CLAUDE.md`
- `frontend/`: npm workspaces. `apps/shell`(MF 호스트, 포트 3000), `apps/course-mfe`(React 18 + TS + MUI, 원격 겸 단독 실행, 포트 3001), `apps/enrollment-mfe`(임직원 신청 화면, 원격 겸 단독 실행, 포트 3002), `packages/common`(`@eduhub/common`: 세션·오류 해석), `packages/api-client`(OpenAPI 생성 클라이언트). 규칙은 `frontend/CLAUDE.md`
- `docs/requirements.md`: 개요, 기술 스택, FR·NFR, 결정 사항
- `docs/architecture.md`: 아키텍처 개요(구조·핵심 파일·핵심 흐름·설명 연습 질문, NFR-08). 구조를 바꾸면 함께 고친다
- `docs/runbook.md`: 사람이 따라 하는 스테이징 운영 절차(준비·배포·롤백·장애 대응·핫픽스, D-59). 배포·스크립트 동작을 바꾸면 함께 고친다
- `docs/governance/`: Claude Code 도입 거버넌스 제안(강제할 것 / 팀 자율), `docs/retro/`: 회고, `docs/postmortem/`: 장애·핫픽스 훈련 포스트모템(`TEMPLATE.md`)
- `docker-compose.yml`: dev 프로필용 MySQL 8.4
- `.env.example`: 환경 변수 예시 (`.env`로 복사해 사용)

## 실행 명령 (`backend/`에서, JDK 21 필요)

- 실행: `./gradlew bootRun` (기본 프로필 `local`, H2 메모리 DB)
- dev 프로필: 루트에서 `docker compose up -d` 후 `./gradlew bootRun --args='--spring.profiles.active=dev'`
- 테스트: `./gradlew test` (자세한 명령은 `backend/CLAUDE.md`)
- CI(D-51, `.github/workflows/ci.yml`, PR·main push): 백엔드 `./gradlew spotlessCheck test jacocoTestCoverageVerification`(서비스 계층 줄 커버리지 70% 미만이면 실패, 리포트 `build/reports/jacoco/test/html`) 뒤 `./gradlew performanceTest`(과정 목록 1만 건 p95 ≤ 300ms, NFR-02·D-65), 프론트 `npm ci` → `npm run generate:api` → `npm run lint` → `npm test -- --ci` → `npm run build`, 비밀 정보 스캔 `secret-scan`(gitleaks로 커밋 이력 전체, 오탐은 `.gitleaksignore`, D-66). 같은 저장소 PR에는 `claude-review.yml`이 Claude 보안 검토 댓글을 단다(`ANTHROPIC_API_KEY` 시크릿이 있을 때만). PR 전에 로컬에서 같은 명령을 돌린다
- Swagger UI: `http://localhost:8080/swagger-ui.html` (`local`에서만, D-07)
- 프론트(`frontend/`에서, Node `^20.19.0 || >=22.12.0`): `npm install` → `npm run generate:api` → `npm test` / `npm run dev`(course-mfe, 포트 3001) / `npm run dev:enrollment`(enrollment-mfe, 포트 3002) / `npm run dev:shell`(shell, 포트 3000). 전체 화면은 백엔드와 세 개발 서버를 모두 띄우고 `http://localhost:3000`을 연다(원격 하나가 꺼져 있으면 그 화면만 "화면을 불러오지 못했습니다"). 쿠키는 localhost 포트끼리 공유되므로 두 역할을 함께 보려면 다른 브라우저 창을 쓴다. `/api`는 8080으로 프록시하고, Windows가 8080을 예약했으면 백엔드를 `--args='--server.port=9080'`로 띄우고 셸 환경 변수로 프록시 대상을 바꾼다(PowerShell: `$env:EDUHUB_API_TARGET='http://localhost:9080'; npm run dev:enrollment`, `.env`에 적어도 읽지 않음). local 초기 계정은 관리자 1명·임직원 2명(D-47)
- 배포(스테이징, D-55·D-56): `main` 병합 시 `deploy-backend.yml`(`backend/**`)·`deploy-frontend.yml`(`frontend/**`)이 빌드 후 `staging` 승인을 받아 배포한다. 승인 전에는 수동 실행 `runner-check`로 러너·DB를 확인한다(D-71). 배포 스크립트(`scripts/deploy-*.ps1`)는 Claude가 실행하지 않는다(거부 규칙) — 사람이 관리자 창이나 워크플로로 실행한다. 프론트 배포용 빌드는 `npm run build:web -- web-<SHA12>`
- Windows PowerShell 5.1에서는 `&&` 대신 `;`, `./gradlew` 대신 `.\gradlew.bat`

## 공통 규칙

- 비밀 값(비밀번호, 키, 접속 정보)은 코드와 설정 파일에 쓰지 않고 환경 변수로 받는다. `.env`는 커밋하지 않는다
- 새 환경 변수 키는 `.env.example`에 추가한다
- 새로 정한 사항은 `docs/requirements.md` 결정 사항 표에 다음 D-번호로 기록하고, 바뀐 결정은 상태 열(유효/대체/완료/재검토)을 고친다
- 작업은 `main`에서 브랜치를 만들어 하고, PR로 `main`에 병합한다. `main`은 GitHub 규칙으로 직접·강제 푸시를 거부하고 CI(`backend`·`frontend`) 통과를 요구한다(D-52). 커밋·푸시 전에 `git branch --show-current`로 현재 브랜치를 확인한다
- 커밋 메시지: `type(scope): 설명` (예: `feat(course): …`, `docs: …`, `chore(dev): …`), 본문은 한국어

## 개발 진행 절차 (기능 단위)

1. 시작: `/fr-start <요구사항ID>` → 설계명세(`docs/design/`) → 개발자 승인 → 구현계획(`docs/plans/`) → 개발자 승인
2. 구현: 계획의 작업마다 `implementer`에게 맡기고, 끝나면 `reviewer`로 검토한다
   - 심각·경고는 `implementer`에게 수정시킨다. 수정·재검토는 최대 2회, 넘으면 개발자에게 보고한다
3. 최종 검토: 모든 작업이 끝나면 `critical-reviewer`에게 설계명세 + 전체 diff + 1차 검토 결과를 넘긴다
4. 서브에이전트를 호출할 때 model은 지정하지 않는다 (정의 파일의 model을 따른다)
5. 3개 이상 파일·여러 계층에 걸친 작업이나 diff 1,000줄 이상은 개발자에게 알리고 지시를 받는다
6. 수량 변경(정원, 확정 인원, 대기 순번)에는 반드시 락, 중복 방지는 DB 유일 제약으로 보장한다
7. 팀 권한은 `.claude/settings.json`(커밋), 개인 설정은 `.claude/settings.local.json`(커밋 금지)
