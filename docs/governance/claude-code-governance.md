# Claude Code 도입 거버넌스 제안 (1쪽)

> 근거: EduHub 7주 운영 경험. 지금 쓰고 있는 `.claude/settings.json`(팀 권한·훅), `.claude/agents`·`skills`, `.mcp.json`, GitHub 규칙(D-52)과 `staging` 환경 승인(D-55), CI(D-51·D-65·D-66)
> 원칙: **되돌릴 수 없거나 회사 밖으로 나가는 것은 조직이 강제하고, 일하는 방식은 팀이 정한다.** 강제 장치는 "Claude가 조심하는 것"이 아니라 **사람의 승인과 서버 쪽 검사**에 둔다.

## 1. 관리 설정으로 강제할 것 (조직 보안 담당 배포, 누구도 덮어쓰지 못함)

| # | 항목 | 설정 | EduHub에서 본 근거 |
|---|---|---|---|
| 1 | 운영 비밀·설정 읽기 금지 | `deny`: `Read(**/.env)`, `Read(**/.env.*)`, `Read(**/application-prod.yml)`, 운영 키 파일 | 팀 설정에도 있지만 개인 설정에서 `allow`로 풀 수 있다. 조직 deny는 어느 단계에서도 이긴다 |
| 2 | 운영 접속·파괴 명령 금지 | `deny`: `ssh`, `mysql`, `flywayClean`, 운영 호스트 이름, 배포 스크립트 직접 실행 | 팀 deny·`guard-bash.sh`와 같은 목록을 조직 단위로 올린다 |
| 3 | 승인 없이 실행하는 모드 금지 | `disableBypassPermissionsMode: "disable"` | 지금은 개인 PC라 누구나 켤 수 있다 |
| 4 | 승인된 MCP 서버만 | `managed-mcp.json` 또는 `allowedMcpServers` | 지금 연결은 `eduhub-db` 하나(개발 DB 읽기 전용 계정, 쓰기·DDL 플래그 끔, 버전 고정 2.0.9). 같은 기준(읽기 전용·버전 고정·개발 데이터만)을 조직 목록으로 만든다 |
| 5 | 플러그인·마켓플레이스 제한 | 사내 마켓플레이스만 | 검증 안 된 플러그인이 훅으로 명령을 실행할 수 있다 |
| 6 | 서버 쪽 최종 관문 (Claude Code 밖) | `main` 직접·강제 푸시 금지 + CI 필수(D-52), 배포 환경 필수 승인자·`main`만 배포(D-55), 비밀 스캔(gitleaks)·푸시 보호 | 7주 동안 실제로 사고를 막은 것은 이쪽이다. 배포 스크립트 deny는 문자열 검사라 우회할 수 있지만, `staging` 승인은 사람이 눌러야 지나간다 |

## 2. 팀 자율로 둘 것 (프로젝트 `.claude/`, PR로 리뷰)

- **허용 목록(`allow`)**: 테스트·빌드·API 생성·git 조회처럼 자주 쓰는 안전한 명령. 팀마다 빌드 도구가 다르다
- **확인(`ask`)**: `git push`, `docker`, 워크플로 수정, `gh workflow run`
- **훅**: 포맷(`format.sh`), 백엔드 변경 뒤 테스트(`stop-test.sh`), 보호 파일 수정 차단(`protect-files.sh`), 위험 명령 차단(`guard-bash.sh`)
- **서브에이전트·스킬**: `implementer`·`reviewer`·`critical-reviewer`, `/fr-start`, `eduhub-api`. 팀의 개발 절차(설계 → 승인 → 계획 → 승인 → 구현·검토)를 담는다
- **CLAUDE.md**: 디렉터리 지도, 명령, 계층 규칙
- **모델·노력 수준, 개인 단축키·출력 스타일**: 개인 설정(`settings.local.json`, 커밋 금지)

## 3. 7주 운영에서 발견한 빈틈과 보완

| 빈틈 | 보완 |
|---|---|
| 경로 기반 규칙(`Edit(./.github/workflows/**)` ask, `protect-files.sh`)은 Edit·Write 도구만 본다. 셸에서 스크립트로 파일을 쓰면 확인 없이 바뀐다 | `.github/`·`.claude/`·`scripts/`에 CODEOWNERS + 필수 리뷰 1명. 최종 관문은 PR 리뷰로 둔다 |
| 문자열 deny(배포 스크립트 이름)는 이름을 바꾸거나 다른 방식으로 부르면 지나간다 | 배포는 러너 + 환경 승인으로만 하고, 개발 PC에는 배포 자격 증명을 두지 않는다 |
| AI가 만든 PR을 AI가 리뷰하면 같은 맹점을 공유한다 | Claude PR 리뷰(`claude-review.yml`)는 보조. 사람 승인은 필수로 둔다 |
| 사용량·비용을 보는 곳이 없다 | 관리 콘솔 사용량 화면, 주 1회 `/usage` 기록, CI의 헤드리스 실행에는 `--max-turns`를 고정한다 |
| AI 없이 고칠 수 있는지 확인한 적이 없다 | 런북(`docs/runbook.md`) 기준 분기 1회 핫픽스 훈련(NFR-06), 포스트모템을 `docs/postmortem/`에 남긴다 |

## 4. 감사와 데이터

- **감사 추적**: 커밋 `Co-Authored-By`, PR 기록, CI·배포 로그(환경 승인자 기록 포함), 결정 표(`docs/requirements.md` D-번호)
- **데이터**: 운영 데이터·개인정보는 AI 도구에 넣지 않는다. DB MCP는 개발 DB 읽기 전용 계정만. 로그에는 ID만 남긴다(D-66 점검에서 확인)
