# 성능 리포트: 과정 목록 (NFR-02)

- 요구사항: NFR-02 "과정 목록 API는 데이터 1만 건에서 응답 300ms 이내, N+1 쿼리 없음"
- 설계·계획: `docs/design/nfr-02-course-list-performance.md`, `docs/plans/nfr-02.md`, 결정 D-65
- 측정 일시: 2026-12-08, 브랜치 `perf/nfr-02-course-list`
- 결론: **통과.** 6개 시나리오 모두 p95 10~20ms(기준 300ms의 약 1/15 이하), SQL은 요청마다 최대 3개로 고정. 제품 코드(인덱스·쿼리) 변경은 필요 없다

## 1. 측정 방법

| 항목 | 내용 |
|---|---|
| 도구 | `CourseListPerformanceTest` (`@Tag("performance")`, `./gradlew performanceTest`) |
| DB | `mysql:8.4` Testcontainers, 기본 설정. 데이터 디렉터리는 tmpfs(메모리) |
| 경로 | 실제 HTTP: `@SpringBootTest(RANDOM_PORT)` + JDK `HttpClient`(재사용), 로그인 없이 `GET /api/v1/courses` |
| 데이터 | 과정 10,003행(시험 데이터 10,000 + `local` 초기 3), 회차 15,021행. 분류 10종 고르게, OPEN 80%·CLOSED 20%, 제목에 검색어 "성능검색" 약 10%, 회차 0~3개(고정 시드 20261208), `ANALYZE TABLE` 후 측정. 준비 약 14~16초 |
| 판정 | 시나리오마다 워밍업 10회 → 측정 50회(요청 전송~본문 수신), **p95 ≤ 300ms**, 첫 요청의 Hibernate 준비 문장 수 **≤ 3** |
| 계측 | `performanceTest`는 jacoco 에이전트를 붙이지 않고, UP-TO-DATE로 건너뛰지 않고 매번 잰다 |
| 애플리케이션 설정 | Spring 프로필 `local`(`show-sql` 켬, `generate_statistics` 켬, 초기 데이터 3건)에서 DB 연결만 Testcontainers로 바꿈. 요청마다 SQL을 stdout에 찍는 비용이 들어 있어 운영 설정보다 불리한 쪽이다 |
| 측정 PC | AMD Ryzen 7 3800X(8코어), 메모리 32GB, Windows 10, Docker 29.9.3, JDK 21.0.13 |

## 2. 결과

마지막 실행(jacoco 없음, 준비 14.5초). 같은 날 세 번 실행에서 시나리오별 p95는 10~20ms 범위였다.

| # | 요청 | p50(ms) | p95(ms) | max(ms) | SQL 수 | 판정 |
|---|---|---|---|---|---|---|
| S1 기본 | `GET /api/v1/courses` | 12 | 16 | 20 | 3 | 통과 |
| S2 제목 검색 | `?keyword=성능검색` | 11 | 15 | 17 | 3 | 통과 |
| S3 분류 | `?category=분류3` | 9 | 12 | 13 | 3 | 통과 |
| S4 상태 | `?status=OPEN` | 9 | 10 | 11 | 3 | 통과 |
| S5 깊은 페이지 | `?page=999&size=10` | 11 | 13 | 14 | 3 | 통과 |
| S6 최대 크기 | `?size=100` | 9 | 11 | 11 | 3 | 통과 |

SQL 3개는 목록, 전체 개수(count), 회차 수 집계다(D-24). Spring Data는 첫 페이지 또는 마지막 페이지의 결과가 size보다 적으면 count를 생략하고, 서비스는 결과가 없으면 집계를 생략하므로 "최대 3개"다. 과정 수에 따라 늘지 않는 것은 `CourseListQueryCountTest`(H2, `test`에 포함)가 과정 3개·12개·0개로 확인한다(SQL 2·3·1).

### 2.1 동시 부하 (D-67)

교육 자료의 k6 시나리오를 같은 테스트 안에서 JDK로 재현했다. 가상 사용자마다 스레드 하나, 동시에 시작해 10초 동안 보내고 처음 2초(워밍업)는 버린다. 서버의 Tomcat 스레드·Hikari 풀은 기본값 그대로다. 판정은 p95 ≤ 300ms, 실패율 < 1%(200이 아니거나 content 크기가 20이 아닌 비율)이고 S1~S6과 함께 모두 잰 뒤 한꺼번에 한다.

| # | 부하 | 요청 수 | req/s | p50(ms) | p95(ms) | max(ms) | 실패율 | 판정 |
|---|---|---|---|---|---|---|---|---|
| C1 평소 | 20명, 요청 뒤 0.5초 쉼, 무작위 페이지 0~49, size 20 | 320 | 40.0 | 11 | 15 | 21 | 0.00% | 통과 |
| C2 몰림 | 50명, 쉬지 않음, `keyword=성능검색`, 무작위 페이지 0~49, size 20 | 4,641 | 580.1 | 78 | 175 | 691 | 0.00% | 통과 |

C2는 쉬지 않고 요청을 보내 서버가 포화에 가깝고, p95는 순차(약 15ms)의 10배 이상이나 기준(300ms) 안이다. max 691ms는 소수 요청의 꼬리 지연이라 판정 대상이 아니다. 한 번 실행한 값이라 실행마다 달라질 수 있다.

## 3. 쿼리 계획 (EXPLAIN, 판정 없음)

SQL은 Specification 쿼리를 손으로 옮긴 근사다.

| 대상 | type | key | rows | Extra | 해석 |
|---|---|---|---|---|---|
| S1 목록 | index | PRIMARY | 10 | Backward index scan | PK 역순으로 10행만 읽음 |
| S1 count | index | idx_course_category | 10,200 | Using index | 가장 작은 보조 인덱스 전체 스캔(커버링) |
| S2 목록 | index | PRIMARY | 10 | Using where; Backward index scan | 앞에서부터 조건 맞는 10행까지 |
| S2 count | index | idx_course_title | 10,200 | Using where; Using index | `LIKE '%..%'`라 인덱스 전체 스캔(커버링) |
| S3 목록·count | ref | idx_course_category | 1,000 | Backward index scan / Using index | 분류 인덱스 사용 |
| S4 목록 | index | PRIMARY | 10 | Using where; Backward index scan | |
| S4 count | **ALL** | 없음 | 10,200 | Using where | `status` 인덱스가 없어 테이블 전체 스캔 |
| S5 목록 | index | PRIMARY | 10,000 | Backward index scan | offset 9,990까지 인덱스를 훑음 |
| 회차 집계 | range | uk_course_session_no | 18 | Using where; Using index | 과정 id 10개 범위 |

1만 행에서는 전체 스캔(S4 count)과 깊은 offset(S5)도 수 ms라 개선하지 않는다(설계 6장 조건에 해당하지 않음).

## 4. 남은 위험과 범위 밖

| 항목 | 내용 |
|---|---|
| 데이터 증가 | 과정이 수십만 건으로 늘면 S4 count(전체 스캔), S2 count(`LIKE '%..%'`), S5(깊은 offset)가 먼저 느려진다. 그때 `course(status, id)` 인덱스, 검색 방식 변경, 키셋 페이지네이션을 검토한다 |
| tmpfs | 측정 DB는 메모리 디스크다. 1만 행(수 MB)은 InnoDB 버퍼 풀에 모두 올라가므로 디스크 DB(스테이징)와 차이가 작다고 보지만 직접 비교하지는 않았다 |
| 동시 사용자 | S1~S6은 요청을 하나씩 보낸 측정이다. 동시 부하는 2.1(C1 20명, C2 50명, 10초)에서 쟀고 통과했다. 그보다 많은 사용자, 긴 지속 시간, 스테이징 네트워크 조건은 재지 않았다 |
| CI 러너 | CI(ubuntu 러너)에서도 같은 테스트가 돈다. 러너 수치는 실행 화면의 Job Summary(항상)와 실패 시 산출물로 확인한다 |
| 측정하지 않은 경우 | 거의 맞지 않는 검색어(목록이 1만 행을 끝까지 `LIKE`로 훑음), 사용자 지정 정렬(`?sort=title` 등, filesort), 조건 조합(검색어+상태), 긴 설명(최대 1,000자, 시험 데이터는 약 15자). 1만 행에서는 수 ms로 보지만 가정이다. 필요하면 시나리오를 추가한다 |
| 운영 분포 | 분류·상태·제목 분포는 가정이다. 실제 데이터가 쌓이면 같은 테스트의 데이터 모양을 맞춰 다시 잰다 |
