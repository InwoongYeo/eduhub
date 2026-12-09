# 구현계획: 과정 목록 동시 부하 C2를 일정 요청률로

- 설계명세: `docs/design/perf-c2-open-model.md` (2026-12-10 승인, Q1~Q5 제안대로). **계획과 설계가 다르면 설계를 따르고 보고한다**
- 브랜치: `test/perf-open-model` (main `8c83dd3`에서 시작)
- 상태: **완료** (2026-12-10). 1차 검토 반영: 판정 사유를 이어 붙임, 끝나지 못한 요청은 p95에 무한대·실패로, 수신 시각은 `call()` 직후, "늦게 출발"은 순번을 받을 때 이미 예정이 지난 판정 대상만. V1 3회 통과, V2(100ms 지연) C2 실패 확인
- 공통: 루트·`backend/CLAUDE.md`를 따른다. 명령은 `backend/`에서 실행한다(PowerShell이면 `.\gradlew.bat`). 커밋 전에 `spotlessApply`(D-34). `performanceTest`는 Docker가 필요하다
- **Gradle 충돌 주의**: Gradle은 한 번에 하나만 돌린다. 서브에이전트는 자기 작업의 완료 명령만 돌리고, 반복 측정(V1~V2)은 메인이 한다
- 제품 코드(`src/main`)와 DB 스키마는 바꾸지 않는다. 바꾸는 코드는 `CourseListPerformanceTest` 하나다

| 작업 | 담당 | 완료 명령 |
|---|---|---|
| T1 C2 열린 모델, C3 기록 전용, 리포트 열 | implementer → reviewer | `gradlew spotlessCheck`, `gradlew performanceTest` 1회 통과 |
| T2 검증(V1·V2)·문서·CI 확인(V3) | 메인 | `performanceTest` 3회, 지연 주입 1회(커밋 안 함), PR CI 2회, 그다음 `critical-reviewer` |

순서: T1 → T2.

## T1. `CourseListPerformanceTest`

파일: `backend/src/test/java/com/eduhub/course/CourseListPerformanceTest.java`

**시나리오 구성**
- `measureConcurrent`가 세 시나리오를 차례로 돈다: C1 평소(그대로) → **C2 몰림 검색(열린 모델, 판정)** → **C3 포화(닫힌 모델, 기록만)**
- C3는 지금 C2의 정의 그대로다(50명, 쉬지 않음, `keyword=성능검색`). 기존 `runConcurrent`를 재사용하고, 결과 `outcome`은 `"기록만"`으로 두며 `failures`에 넣지 않는다
- 상수: `OPEN_RATE = 150`(req/s), `OPEN_WORKERS = 50`, `MIN_SENT_RATIO = 0.95`. 시간은 기존 `CONCURRENT_WARMUP`(2초)·`CONCURRENT_DURATION`(10초)을 쓴다

**C2 열린 모델 발생기 (`runOpen` 신규)**
- 예정 시각: `t0 + i × (1초 / OPEN_RATE)`, `i = 0, 1, 2, …`, 예정 시각이 `t0 + DURATION` 미만인 것까지(10초 × 150 = 1,500건)
- 작업 스레드 `OPEN_WORKERS`개가 공유 `AtomicLong` 순번에서 `i`를 하나씩 가져간다. 예정 시각이 아직 오지 않았으면 그때까지 `LockSupport.parkNanos`로 기다리고, 이미 지났으면 바로 보낸다(이 경우 "늦게 출발" 수를 센다: 예정보다 1ms 이상 늦음)
- 응답 시간 = **응답 수신 시각 − 예정 시각**(설계 Q2). `call()`의 `nanos`가 아니라 이 값을 쓴다
- 판정 대상은 예정 시각이 `t0 + WARMUP` 이상인 요청(약 1,200건). 실패 정의는 C1과 같다(200이 아니거나 content 크기 ≠ 20, `IOException` 포함)
- 안전장치: 전체 대기 상한은 `DURATION + 60초`. 넘으면 남은 작업을 취소하고 보내지 못한 판정 대상 요청은 실패로 센다
- 판정(모두 S·C1과 함께 잰 뒤 한꺼번에): p95 ≤ 300ms, 실패율 < 1%, **보낸 판정 대상 요청 수 ≥ 예정 판정 대상 수 × 0.95**(못 미치면 outcome `"부하 미달"`, 설계 6장)
- 실제 req/s = 판정 구간(2~10초)에 **완료된** 판정 대상 요청 수 ÷ 8초

**결과 기록**
- `ConcurrentResult`에 `String model`("닫힌"/"열린"), `double targetRate`(닫힌 모델은 0 → 표에 `-`), `long lateStarts`를 더한다
- 리포트 동시 부하 표 열: `시나리오 | 모델 | 부하 | 목표 req/s | 실제 req/s | 요청 수 | p50 | p95 | max | 늦게 출발 | 실패율 | 판정`. 부하 열은 C1 "20명, 쉬기 500ms", C2 "150 req/s, 작업 스레드 50", C3 "50명, 쉬기 없음"
- 표 위 설명에 "C2는 예정 시각부터 잰 응답 시간, C3는 판정하지 않는 포화 기록(D-72)"을 적는다
- 실패 메시지 형식은 지금과 같게: `"C2 몰림 검색: p95 초과 (요청 N, 목표 150 req/s, 실제 X req/s, p50=…, p95=…, max=…, 늦게 출발 K, 실패율=…)"`

**하지 않는 것**: S1~S6·C1·데이터 준비·EXPLAIN 변경, 클래스 분리, 새 의존성

## T2. 검증, 문서

**V1** `gradlew performanceTest` 3회(순차). 매번 C2 통과·실제 req/s ≥ 142.5, C3 수치를 기록한다

**V2** 회귀를 잡는지: `CourseService` 목록 조회에 `Thread.sleep(…)`을 임시로 넣고 1회 돌린다. 지연 값은 V1의 C3 처리량을 보고 "포화 처리량이 150 req/s 아래로 떨어질 만큼"으로 정한다(Tomcat 스레드 200·Hikari 풀 10 기준으로 계산해 적는다). C2가 p95 초과로 실패하는지 확인하고 `git checkout`으로 되돌린다. **커밋하지 않는다**

**문서**
| 파일 | 변경 |
|---|---|
| `docs/performance/nfr-02.md` | 2.1을 C1·C2(열린)·C3(기록) 세 줄로 갱신(V1 마지막 실행 값), 설명에 열린 모델과 예정 시각 기준. 4장 "CI 러너" 항목에 C2 불안정 원인(설계 1장 요약)과 이번 변경. 요청률 150의 근거가 가정임을 적는다 |
| `docs/requirements.md` | D-72 추가(설계 2장·Q1~Q4 요약, V1·V2 결과), D-67 상태를 "대체(C2는 D-72)" |
| `backend/CLAUDE.md` | 성능 줄: "동시 시나리오 C1(20명)·C2(150 req/s 열린 모델, 예정 시각 기준) p95 ≤ 300ms·실패율 < 1%, C3 포화(기록만)" |
| 설계·계획 | 상태 **완료**, 구현 중 바뀐 점 |

**V3** PR을 올리고 CI가 통과하는지, Job Summary에 새 표가 보이는지 확인한다. CI 판정이 흔들리지 않는지 보려고 `backend` 잡을 1회 재실행한다(사용자에게 알리고). 그다음 `critical-reviewer`에 설계 + 전체 diff + 1차 검토 결과를 넘긴다
