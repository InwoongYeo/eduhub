# 구현계획: NFR-02 과정 목록 성능 검증

- 설계명세: `docs/design/nfr-02-course-list-performance.md` (2026-12-08 승인, Q1~Q6 제안대로). **계획과 설계가 다르면 설계를 따르고 보고한다**
- 브랜치: `perf/nfr-02-course-list` (main `5f9ef5f`에서 시작)
- 상태: **승인** (2026-12-08)
- 공통: 루트·`backend/CLAUDE.md`. 명령은 `backend/`에서 (PowerShell이면 `.\gradlew.bat`). 커밋 전 `spotlessApply` (D-34). 테스트 메서드 이름은 한글 문장
- **테스트 실행 충돌 주의**: 서브에이전트는 작업의 완료 명령만 돌리고 전체 `gradlew test`는 메인이 돌린다
- **제품 코드(`src/main`)는 바꾸지 않는다.** T3 측정에서 설계 6장 조건에 해당할 때만 메인이 개발자에게 보고하고 별도 작업을 만든다

| 작업 | 담당 | 완료 명령 |
|---|---|---|
| T1 과정 목록 SQL 수 테스트 (H2) | implementer → reviewer | `gradlew test --tests "*CourseListQueryCountTest"` 후 `spotlessCheck` |
| T2 `performanceTest` 작업 + 1만 건 성능 테스트 (MySQL) | implementer → reviewer | `gradlew performanceTest` (Docker 필요), `gradlew test --tests "*CourseServiceTest"`로 `test`에서 빠지는지 확인, `spotlessCheck` |
| T3 로컬 측정과 성능 리포트 | 메인 | `gradlew performanceTest` → `build/reports/performance/nfr-02.md`를 `docs/performance/nfr-02.md`로 정리 |
| T4 CI 단계와 문서 (D-65, CLAUDE.md, 설계 완료) | 메인 | actionlint, PR CI에서 `performanceTest` 단계 통과 |

## T1. 과정 목록 SQL 수 테스트

| 파일 | 변경 |
|---|---|
| `src/test/java/com/eduhub/course/service/CourseListQueryCountTest.java` (신규) | `@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")` + `@Transactional`. `MyEnrollmentQueryCountTest`와 같은 측정 방식(`flush` → `clear` → `Statistics.clear()` → 호출 → `getPrepareStatementCount()`) |

- 준비: `CourseRepository`·`CourseSessionRepository`로 저장. `Course.create(title, "설명", category)`, `CourseSession.create(course, n, base.plusDays(..), base.plusDays(..).plusHours(8), "장소", 30)` (`base = 2099-01-01T09:00`)
- `local` 초기 데이터(과정 3개)를 피하려고 테스트마다 **고유 분류**(`"perf-" + UUID` 앞 8자리 등, 50자 이하)로 저장하고 `getCourses(null, 그분류, null, PageRequest.of(0, 10, Sort.by(DESC, "id")))`로 조회한다
- 호출 대상: `CourseService.getCourses(keyword, category, status, pageable)`

**테스트**
- Q1 과정 3개(회차 각 2개) → SQL 2개(구현 중 확인: 첫 페이지가 size보다 적어 count 생략. 처음 계획은 3개), 결과 3건, 모든 `sessionCount() == 2`
- Q2 과정 12개(회차 `i % 4`개: 0~3) → 첫 페이지(size 10) SQL 3개, 결과 10건, `totalElements() == 12`, 각 항목의 `sessionCount`가 저장한 회차 수와 같음(회차 0개 과정은 0)
- Q3 결과가 없는 분류 → 집계 쿼리를 부르지 않는다. SQL 수는 실제 값으로 고정해 단언하고(Spring Data가 첫 페이지 결과가 size보다 적으면 count를 생략하므로 **1**이 예상값), 값이 다르면 실제 값으로 바꾸되 2 이하인지 확인하고 **보고**한다. 결과 0건, `totalElements() == 0`
- `CourseSummaryResponse`의 접근자 이름(`sessionCount` 등)은 실제 record를 확인해 맞춘다

## T2. `performanceTest` 작업 + 성능 테스트

### Gradle (`backend/build.gradle.kts`)

```kotlin
tasks.test {
	useJUnitPlatform { excludeTags("performance") }
	finalizedBy(tasks.jacocoTestReport)   // 기존 줄 유지
}

// 과정 목록 1만 건 성능 검증 (NFR-02, D-65). Testcontainers MySQL이라 Docker가 필요하다. check에는 넣지 않고 CI가 따로 부른다
tasks.register<Test>("performanceTest") {   // 최종 검토 W3: registering 위임 문법은 Gradle 10에서 제거 예정
	description = "NFR-02 성능 테스트 (@Tag(\"performance\"))"
	group = "verification"
	testClassesDirs = sourceSets.test.get().output.classesDirs
	classpath = sourceSets.test.get().runtimeClasspath
	useJUnitPlatform { includeTags("performance") }
	shouldRunAfter(tasks.test)
}
```
- 기존 `tasks.withType<Test> { useJUnitPlatform() }`와 겹쳐도 태그 설정은 각 작업 블록이 정한다. `./gradlew test` 실행 목록에 성능 테스트가 없는지 확인한다
- jacoco 리포트·검증은 `test` 실행 결과만 쓴다(지금과 같음)

### 테스트 (`src/test/java/com/eduhub/course/CourseListPerformanceTest.java`, 신규)

- 애너테이션: `@Tag("performance")`, `@SpringBootTest(webEnvironment = RANDOM_PORT, properties = "spring.jpa.properties.hibernate.generate_statistics=true")`, `@Testcontainers`, `@TestInstance(PER_CLASS)`(`@BeforeAll`에서 주입 빈을 쓰려고)
- 컨테이너: `@Container @ServiceConnection static MySQLContainer mysql = new MySQLContainer("mysql:8.4")` — `EnrollmentConcurrencyTest`의 선언을 그대로 따른다(추가 설정이 있으면 같게)
- `@LocalServerPort int port`, `JdbcTemplate`, `EntityManagerFactory`
- **데이터 준비 (`@BeforeAll`)**: 설계 Q5
  - `Random random = new Random(20261208)`
  - `course`: 10,000행 `batchUpdate("insert into course (title, description, category, status) values (?, ?, ?, ?)")`, 1,000행씩. 분류 `"분류" + (i % 10)`, 상태 `i % 5 == 0 ? "CLOSED" : "OPEN"`, 제목 `i % 10 == 0 ? "성능검색 과정 " + i : "과정 " + i`
  - 넣은 과정 id를 `select id from course where title like '성능검색 과정 %' or title like '과정 %'`로 읽어(로컬 초기 데이터 제외) 과정마다 회차 `random.nextInt(4)`개를 `course_session (course_id, session_no, starts_at, ends_at, location, capacity, confirmed_count, status)`로 batch insert(`status = 'OPEN'`, `confirmed_count = 0`, `capacity = 30`)
  - `ANALYZE TABLE course, course_session`
  - 준비에 걸린 시간을 기록한다(리포트용)
- **시나리오**: 설계 4-2의 S1~S6. 기대 `content` 크기: S1·S3·S4 = 10, S2 = 10(검색 결과 1,000건), S5 = 10(전체 10,003건 기준 page 999 = 9,990번째부터, 10건 이상 남음 — 실제 전체 수로 계산해 단언), S6 = 100
- **측정**: JDK `HttpClient`(하나를 재사용), `GET http://localhost:{port}/api/v1/courses?...`. 시나리오마다 워밍업 10회 → 측정 50회, `System.nanoTime()`으로 요청 전송부터 본문(`BodyHandlers.ofString()`)까지. 매 응답이 200인지 확인하고, 측정 첫 회에 본문을 `ObjectMapper`로 읽어 `content` 크기를 단언
  - p50·p95·max 계산: 정렬 후 `p95 = sorted[(int) Math.ceil(0.95 * n) - 1]`
  - **단언**: 시나리오마다 `p95 ≤ 300ms`. 실패 메시지에 시나리오·p50·p95·max를 넣는다. 모든 시나리오를 잰 뒤 한꺼번에 판정(`SoftAssertions` 또는 실패 목록)해 리포트가 항상 완성되게 한다
- **SQL 수**: 시나리오마다 측정 전에 한 번 `Statistics.clear()` → 요청 1회 → `getPrepareStatementCount() ≤ 3` 단언(서버 스레드에서 실행돼도 통계는 팩토리 전체 값)
- **EXPLAIN**: S1~S5 각각 목록·count SQL과 같은 모양의 SQL을 직접 써서 `jdbcTemplate.queryForList("EXPLAIN " + sql, args)`로 실행하고 `table, type, key, rows, Extra`를 리포트에 적는다. 판정 없음
  - 예: S1 `select ... from course c order by c.id desc limit 10`, S2 `... where c.title like '%성능검색%' order by c.id desc limit 10` + `select count(c.id) from course c where c.title like '%성능검색%'`, S3 `where c.category = '분류3'`, S4 `where c.status = 'OPEN'`, S5 `order by c.id desc limit 9990, 10`, 회차 집계 `select course_id, count(*) from course_session where course_id in (...) group by course_id`(S1의 id 10개)
- **리포트 (`@AfterAll`)**: `build/reports/performance/nfr-02.md`에 마크다운으로 측정 환경(MySQL 이미지, 과정·회차 행 수, 준비 시간, JVM 버전), 시나리오 표(요청, p50, p95, max, SQL 수, 결과), EXPLAIN 표를 쓴다. 디렉터리가 없으면 만든다
- 보안 설정상 `GET /api/v1/courses`는 공개라 토큰이 필요 없다. 401이 나면 **보고**한다

## T3. 로컬 측정과 성능 리포트 (메인)

1. Docker Desktop 실행 확인 → `gradlew performanceTest`
2. `build/reports/performance/nfr-02.md`를 바탕으로 `docs/performance/nfr-02.md` 작성(설계 5장): 환경(PC 사양 요약, Docker MySQL 8.4 기본 설정), 데이터 모양, 시나리오별 수치, SQL 수, EXPLAIN 요약, 결론, 남은 위험(운영 데이터 분포·동시 사용자는 측정 범위 밖)
3. 설계 6장 조건(어느 시나리오든 p95 > 300ms 또는 EXPLAIN에서 1만 행 전체 정렬 등 눈에 띄는 문제)에 해당하면 **개발자에게 보고하고 멈춘다**

## T4. CI와 문서 (메인)

- `.github/workflows/ci.yml` backend 잡: 기존 단계 뒤에 `- name: NFR-02 performance (course list, 10k rows)` / `run: ./gradlew performanceTest`. 실패 시 업로드 경로에 `backend/build/reports/tests/performanceTest/`, `backend/build/reports/performance/` 추가. 맨 위 주석의 로컬 명령에도 추가
- `docs/requirements.md` D-65: NFR-02 검증 방식(쿼리 수 테스트, MySQL 1만 건 HTTP p95 ≤ 300ms, `performanceTest` 작업과 CI 단계, 리포트 위치)과 측정 결과 요약
- `CLAUDE.md` CI 줄, `backend/CLAUDE.md` 테스트 명령에 `./gradlew performanceTest`(Docker 필요, `test`에서 제외) 한 줄
- 설계명세 상태를 "완료"로

## 위험 영역 (reviewer 확인 포인트)

| 위험 | 확인 |
|---|---|
| 성능 테스트가 `test`에 섞여 로컬·CI `test`가 느려짐 | `excludeTags` 적용, `test` 결과 XML에 `CourseListPerformanceTest`가 없음 |
| 측정이 서버 처리 외 시간(첫 요청 지연, 클라이언트 생성)을 포함 | 워밍업 10회, `HttpClient` 재사용 |
| 기대 결과 크기를 고정값으로 써서 초기 데이터가 바뀌면 깨짐 | S5 등은 실제 `totalElements`로 계산 |
| 리포트가 실패 시 안 써짐 | 판정을 모두 측정한 뒤에, 리포트는 `@AfterAll` |
| 쿼리 수 테스트가 초기 데이터를 함께 셈 | 고유 분류로 조회 |
| 임계값 조정 유혹 | 300ms는 요구사항 값. 바꾸지 않는다 |
