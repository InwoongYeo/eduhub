# 런북 (NFR-06)

사람이 AI 없이 따라 할 수 있는 운영 절차를 모은다. 지금은 스테이징 배포 승인 전 확인만 있고, 빌드·배포·롤백 전체 절차와 운영(prod)·핫픽스는 NFR-06 후속 작업에서 채운다.

## 스테이징 배포 승인 전 확인 (D-58)

`main`에 `backend/**`·`frontend/**`가 병합되면 `Deploy backend (staging)`·`Deploy frontend (staging)`이 빌드한 뒤 `staging` 환경 승인을 기다린다(Pending). 승인하기 전에 아래를 확인한다.

1. **러너가 켜져 있는가**: GitHub 저장소 Settings → Actions → Runners에서 라벨 `eduhub-staging` 러너가 **Idle**(또는 Active)인지 본다.
   - Offline이거나 목록에 없으면 승인하지 않는다. 승인해도 deploy 잡은 실패하지 않고 Queued로 최대 24시간 기다리다 취소된다(`timeout-minutes`는 대기 시간에 적용되지 않음).
   - 스테이징 PC에서 러너 서비스를 시작한다: 관리자 PowerShell에서 `Get-Service actions.runner.*` 로 이름을 확인하고 `Start-Service <이름>`. 다시 Idle이 되면 승인한다.
2. **staging 환경 설정이 갖춰졌는가**: Settings → Environments → `staging`
   - 비밀 `DB_URL`·`DB_USERNAME`·`DB_PASSWORD`·`EDUHUB_JWT_SECRET` 넷이 모두 있다. 변수 `EDUHUB_WEB_ROOT`·`SERVER_PORT`만 있고 비밀이 없으면 백엔드 배포가 시작 전에 거부된다(D-57)
   - 변수 `BACKEND_ROOT`, `APP_URL`(포트가 `SERVER_PORT`와 같음), 프론트 서빙에는 `EDUHUB_WEB_ROOT=<BACKEND_ROOT>\web\current`(D-56)
3. **다른 배포가 대기 중인가**: 두 배포는 동시 실행 그룹 `deploy-staging`을 공유한다. 한 실행이 승인 대기(Pending)인 동안 다른 쪽은 Queued로 기다린다(2026-12-04 실제 실행에서 확인). 같은 그룹에서 대기할 수 있는 실행은 하나라, 세 번째 실행이 오면 대기 중인 것이 취소된다. 취소된 실행은 Actions에서 "Re-run failed jobs"로 다시 돌린다(artifact 30일 보관)

승인 뒤 deploy 잡이 몇 분 넘게 Queued로 남으면 1번(러너)부터 다시 본다.
