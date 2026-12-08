# 설계명세: 과정 목록 성능 검증 (NFR-02)

- 상태: **완료** (2026-12-08 승인·구현, Q1~Q6 제안대로. 결정 D-65. 1만 건 p95 10~20ms, SQL 최대 3개, 제품 코드 변경 없음(주석만). 리포트 `docs/performance/nfr-02.md`)
- 구현계획: `docs/plans/nfr-02.md`
- 브랜치: `perf/nfr-02-course-list`
- 관련: NFR-02(1만 건 300ms, N+1 없음), FR-01(목록·검색·페이지), NFR-05(CI), D-18(검색 범위), D-22(목록 공개), D-24(목록 응답 `sessionCount`, 집계 쿼리 1번)

## 1. 목표와 현재 상태

NFR-02: "과정 목록 API는 데이터 1만 건에서 응답 300ms 이내, N+1 쿼리 없음". 검증 방법은 "쿼리 로그, 성능 테스트".

| 항목 | 현재 | 이번에 할 것 |
|---|---|---|
| N+1 방지 구현 | 됨. `CourseService.getCourses`가 목록·개수·회차 수 집계 3개 SQL(D-24) | 바꾸지 않는다 |
| 쿼리 수 회귀 테스트 | 내 신청·명단·수료에는 있음, **과정 목록에는 없음** | 추가(3장) |
| 1만 건 응답 시간 | **측정한 적 없음** | MySQL 8.4에서 측정하는 성능 테스트 추가(4장) |
| 쿼리 계획 | 확인한 적 없음. 인덱스: `course(title)`, `course(category)`, `course_session(course_id, session_no)` 유니크 | 성능 테스트가 EXPLAIN을 기록(4-4) |
| 성능 리포트 | 없음 | `docs/performance/nfr-02.md`(5장) |

이 작업은 **검증 장치를 만드는 것**이다. 측정에서 300ms를 넘거나 계획이 나쁘면 그때 인덱스·쿼리를 고치고(6장), 넘지 않으면 제품 코드는 바꾸지 않는다.

## 2. 질문 (개발자 결정 필요, 제안 포함)

| # | 질문 | 제안 |
|---|---|---|
| Q1 | 성능 테스트를 어디서 돌리나 | **Testcontainers MySQL 8.4**(동시성 테스트와 같은 방식). H2는 운영 DB와 계획·속도가 달라 근거가 되지 않는다. 스테이징 PC 측정은 자동화가 어렵고 PC 상태에 좌우된다 |
| Q2 | 어떤 경로로 재나 | **실제 HTTP**: `@SpringBootTest(webEnvironment = RANDOM_PORT)` + JDK `HttpClient`로 `GET /api/v1/courses`. 필터 체인·직렬화까지 포함한 "API 응답"이다. MockMvc는 Tomcat·네트워크를 건너뛴다 |
| Q3 | 300ms를 어떤 통계로 판정하나 | 시나리오마다 **워밍업 10회 뒤 50회 측정, p95 ≤ 300ms면 통과**. 최댓값은 GC·CI 잡음에 흔들려 판정에 쓰지 않고 리포트에만 적는다 |
| Q4 | 언제 돌리나 | **`@Tag("performance")`로 묶어 별도 Gradle 작업 `performanceTest`**를 만들고, `test`에서는 뺀다. CI `backend` 잡에 단계로 추가해 회귀를 막는다. 로컬 `./gradlew test`는 지금처럼 빠르게 유지한다(Docker 필요는 동시성 테스트와 같음) |
| Q5 | 1만 건 데이터 모양 | 과정 10,000개(분류 10종 고르게, 상태 OPEN 80%·CLOSED 20%, 제목에 검색어가 약 10% 포함), 회차는 과정마다 0~3개(합계 약 15,000). JDBC batch insert로 한 번만 넣는다(`@BeforeAll`) |
| Q6 | 결과를 어디에 남기나 | 테스트가 `build/reports/performance/nfr-02.md`에 표(시나리오별 p50·p95·max, SQL 수, EXPLAIN)를 쓰고, 사람이 한 번 실행한 결과를 `docs/performance/nfr-02.md`에 옮긴다. CI 산출물 업로드는 하지 않는다(필요해지면 추가). **구현 뒤 바뀜(최종 검토 W2):** CI는 리포트를 항상 실행 화면의 Job Summary에 붙이고, 실패할 때는 테스트 리포트와 함께 산출물로 올린다 |

## 3. 쿼리 수 테스트 (H2, `test` 작업)

`course/service/CourseListQueryCountTest` (신규). 기존 `MyEnrollmentQueryCountTest`와 같은 방식: `@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")` + `@Transactional`, `Statistics.getPrepareStatementCount()`.

| 시나리오 | 기대 |
|---|---|
| 과정 3개(회차 각 2개) 한 페이지 조회 | SQL 2개(목록, 회차 수 집계). 첫 페이지 결과가 size보다 적으면 Spring Data가 count를 생략한다(구현 중 확인, 처음 설계는 3개로 적었음). `sessionCount` 정확 |
| 과정 12개(회차 0~3개)로 늘려 한 페이지(size 10) 조회 | 여전히 SQL 3개, 회차 없는 과정은 `sessionCount = 0` |
| 결과가 없는 검색 | SQL 1~2개(목록만 또는 목록+count). 집계 쿼리를 부르지 않음. 정확한 값은 Spring Data 동작으로 테스트에 고정 |

주의: `local` 초기 데이터(과정 3개)가 있으므로 검색어·분류를 고유값으로 줘서 테스트 데이터만 잡는다.

## 4. 성능 테스트 (MySQL, `performanceTest` 작업)

`course/CourseListPerformanceTest` (신규, `@Tag("performance")`, `@Testcontainers`, `@ServiceConnection MySQLContainer("mysql:8.4")`).

### 4-1. 데이터 준비
- Flyway로 스키마를 만든 뒤 `JdbcTemplate.batchUpdate`로 Q5의 데이터를 넣는다(엔티티 저장보다 빠르고 결정적). 난수는 고정 시드
- 넣은 뒤 `ANALYZE TABLE course, course_session`으로 통계를 갱신한다(첫 측정의 계획이 흔들리지 않게)
- `local` 초기 데이터가 함께 들어가도 1만 건 기준에 영향이 없다(3건)

### 4-2. 시나리오 (모두 로그인 없이, D-22)

| # | 요청 | 의미 |
|---|---|---|
| S1 | `GET /api/v1/courses` | 기본(첫 페이지, size 10, id 내림차순) |
| S2 | `?keyword=<검색어>` | 제목 부분 일치(`LIKE '%..%'`, 인덱스를 못 씀) + count |
| S3 | `?category=<분류>` | 분류 일치(`idx_course_category`) |
| S4 | `?status=OPEN` | 상태 일치(인덱스 없음) |
| S5 | `?page=999&size=10` | 깊은 페이지(offset 9,990) |
| S6 | `?size=100` | 최대 페이지 크기 |

### 4-3. 판정
- 시나리오마다 워밍업 10회, 측정 50회, 요청 시작~응답 본문 수신까지(`System.nanoTime`)
- 응답 200이고 `content` 크기가 기대와 같아야 측정값으로 인정
- **p95 ≤ 300ms**를 시나리오마다 단언. 하나라도 넘으면 실패
- 시나리오마다 한 번 Hibernate `Statistics`로 SQL 수가 3개 이하인지도 단언(성능 테스트에서도 N+1이 없음을 MySQL로 확인)

### 4-4. EXPLAIN 기록
- S1~S5의 목록 SQL과 count SQL에 해당하는 `EXPLAIN`을 `JdbcTemplate`로 실행해 리포트에 적는다(type, key, rows, Extra). 판정에는 쓰지 않는다(옵티마이저 버전에 따라 바뀌는 값이라)

## 5. 성능 리포트

`docs/performance/nfr-02.md` (신규): 측정 환경(로컬 PC·CI 러너, MySQL 8.4, 데이터 모양), 시나리오별 p50·p95·max, SQL 수, EXPLAIN 요약, 결론(통과/개선 필요)과 남은 위험. NFR-02의 "성능 리포트" 산출물이다.

## 6. 측정 결과에 따른 후속 (조건부)

| 측정 결과 | 대응 |
|---|---|
| 모두 p95 ≤ 300ms | 제품 코드 변경 없음. 리포트만 |
| S4(상태)·S1 정렬이 느림 | `course(status, id)` 복합 인덱스 등 V6 마이그레이션(규칙: MySQL·H2 양쪽, 기존 파일 수정 금지) |
| S2(검색어) count가 느림 | 1만 건에서는 가능성이 낮다. 넘으면 별도 결정(전문 검색·count 생략 등)으로 개발자에게 보고 |
| S5(깊은 페이지)가 느림 | 1만 건에서는 가능성이 낮다. 넘으면 키셋 페이지네이션 검토를 보고 |

조건부 변경이 생기면 그 내용과 측정 전후 수치를 리포트와 결정 사항에 함께 적는다.

## 7. 변경 파일 (예상)

| 파일 | 변경 |
|---|---|
| `backend/src/test/java/com/eduhub/course/service/CourseListQueryCountTest.java` | 신규(3장) |
| `backend/src/test/java/com/eduhub/course/CourseListPerformanceTest.java` | 신규(4장) |
| `backend/build.gradle.kts` | `test`에서 `performance` 태그 제외, `performanceTest` 작업 추가 |
| `.github/workflows/ci.yml` | backend 잡에 `./gradlew performanceTest` 단계 |
| `docs/performance/nfr-02.md` | 신규(5장) |
| `docs/requirements.md` | D-65 기록 |
| `CLAUDE.md`, `backend/CLAUDE.md` | 성능 테스트 명령·CI 설명 한 줄 |

제품 코드(`src/main`)는 6장 조건에 해당할 때만 바뀐다.

## 8. 위험

| 위험 | 대응 |
|---|---|
| CI 러너 잡음으로 간헐 실패 | p95 판정, 워밍업. 그래도 흔들리면 실패 로그의 수치로 판단하고 임계값을 바꾸지 않는다(요구사항 값) |
| 데이터 준비 시간이 CI를 늘림 | batch insert. 예상 수 초~수십 초. 리포트에 적는다 |
| Testcontainers 이미지 내려받기 | 동시성 테스트와 같은 이미지(`mysql:8.4`)라 추가 부담 없음 |
| 측정이 MySQL 기본 설정 기준 | 스테이징도 docker-compose MySQL 8.4 기본값이라 같은 조건. 리포트에 명시 |
