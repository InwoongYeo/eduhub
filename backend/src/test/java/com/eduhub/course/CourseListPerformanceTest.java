package com.eduhub.course;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 과정 목록 API 성능 검증 (NFR-02, 1만 건 응답 300ms 이내, N+1 없음). 실제 MySQL 8.4와 실제 HTTP로 잰다.
 * performanceTest 작업에서만 실행되고 test에서는 빠진다. Docker가 필요하다.
 * 결과는 build/reports/performance/nfr-02.md에 쓴다.
 */
@Tag("performance")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CourseListPerformanceTest {

	private static final int COURSES = 10_000;
	private static final int BATCH = 1_000;
	private static final int WARMUP = 10;
	private static final int MEASURE = 50;
	private static final long LIMIT_MS = 300;
	private static final int MAX_SQL = 3;
	private static final String KEYWORD = "성능검색";
	private static final String CATEGORY = "분류3";

	@Container
	@ServiceConnection
	// EnrollmentConcurrencyTest와 같은 선언 (MySQL 초기화 지연 대응)
	static MySQLContainer mysql = new MySQLContainer("mysql:8.4")
			.withTmpFs(Map.of("/var/lib/mysql", "rw"))
			.withStartupTimeoutSeconds(300)
			.withConnectTimeoutSeconds(300);

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
	private final JsonMapper jsonMapper = JsonMapper.builder().build();

	private boolean prepared;
	private long prepareMillis;
	private long courseRows;
	private long sessionRows;
	private final List<Result> results = new ArrayList<>();
	private final List<String[]> explainRows = new ArrayList<>();

	private record Scenario(String name, String query, int expectedSize) {
	}

	private record Result(String name, String request, long p50, long p95, long max, long sqlCount, String outcome) {
	}

	private record Probe(int status, String body, long nanos) {
	}

	@BeforeAll
	void 데이터를_준비한다() {
		long start = System.nanoTime();
		Long maxBefore = jdbcTemplate.queryForObject("select coalesce(max(id), 0) from course", Long.class);

		for (int from = 0; from < COURSES; from += BATCH) {
			int offset = from;
			jdbcTemplate.batchUpdate(
					"insert into course (title, description, category, status) values (?, ?, ?, ?)",
					new BatchPreparedStatementSetter() {
						@Override
						public void setValues(PreparedStatement ps, int i) throws SQLException {
							int n = offset + i;
							ps.setString(1, n % 10 == 0 ? KEYWORD + " 과정 " + n : "과정 " + n);
							ps.setString(2, "성능 측정용 설명 " + n);
							ps.setString(3, "분류" + (n % 10));
							ps.setString(4, n % 5 == 0 ? "CLOSED" : "OPEN");
						}

						@Override
						public int getBatchSize() {
							return BATCH;
						}
					});
		}

		// 이번에 넣은 과정만 (로컬 초기 데이터 제외)
		List<Long> courseIds = jdbcTemplate.queryForList(
				"select id from course where id > ? order by id", Long.class, maxBefore);
		assertThat(courseIds).hasSize(COURSES);

		Random random = new Random(20261208);
		List<Object[]> sessions = new ArrayList<>();
		LocalDateTime base = LocalDateTime.of(2099, 1, 1, 9, 0);
		for (Long courseId : courseIds) {
			int count = random.nextInt(4);
			for (int no = 1; no <= count; no++) {
				LocalDateTime startsAt = base.plusDays(no);
				sessions.add(new Object[] { courseId, no, Timestamp.valueOf(startsAt),
						Timestamp.valueOf(startsAt.plusHours(8)), "장소", 30, 0, "OPEN" });
			}
		}
		for (int from = 0; from < sessions.size(); from += BATCH) {
			jdbcTemplate.batchUpdate(
					"insert into course_session (course_id, session_no, starts_at, ends_at, location, capacity, "
							+ "confirmed_count, status) values (?, ?, ?, ?, ?, ?, ?, ?)",
					sessions.subList(from, Math.min(from + BATCH, sessions.size())));
		}
		jdbcTemplate.queryForList("ANALYZE TABLE course, course_session");

		prepareMillis = (System.nanoTime() - start) / 1_000_000;
		courseRows = jdbcTemplate.queryForObject("select count(*) from course", Long.class);
		sessionRows = jdbcTemplate.queryForObject("select count(*) from course_session", Long.class);
		prepared = true;
	}

	@Test
	void 과정_목록은_1만_건에서_시나리오마다_p95가_300ms_이하이고_SQL이_3개_이하이다() throws Exception {
		int deepPageExpected = (int) Math.max(0, Math.min(10, courseRows - 9_990));
		List<Scenario> scenarios = List.of(
				new Scenario("S1 기본", "", 10),
				new Scenario("S2 제목 검색", "?keyword=" + URLEncoder.encode(KEYWORD, StandardCharsets.UTF_8), 10),
				new Scenario("S3 분류", "?category=" + URLEncoder.encode(CATEGORY, StandardCharsets.UTF_8), 10),
				new Scenario("S4 상태", "?status=OPEN", 10),
				new Scenario("S5 깊은 페이지", "?page=999&size=10", deepPageExpected),
				new Scenario("S6 size=100", "?size=100", 100));

		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		List<String> failures = new ArrayList<>();

		for (Scenario scenario : scenarios) {
			String request = "GET /api/v1/courses" + scenario.query();
			URI uri = URI.create("http://localhost:" + port + "/api/v1/courses" + scenario.query());

			// SQL 수: 요청 1회
			statistics.clear();
			Probe first = call(uri);
			long sqlCount = statistics.getPrepareStatementCount();
			String problem = check(first, scenario);
			if (problem != null) {
				failures.add(scenario.name() + ": " + problem);
				results.add(new Result(scenario.name(), request, -1, -1, -1, sqlCount, problem));
				continue;
			}

			for (int i = 0; i < WARMUP; i++) {
				call(uri);
			}
			long[] nanos = new long[MEASURE];
			String measureProblem = null;
			for (int i = 0; i < MEASURE; i++) {
				Probe probe = call(uri);
				nanos[i] = probe.nanos();
				if (probe.status() != 200 && measureProblem == null) {
					measureProblem = "측정 중 응답 " + probe.status();
				}
			}
			Arrays.sort(nanos);
			long p50 = toMillis(nanos[(int) Math.ceil(0.50 * MEASURE) - 1]);
			long p95 = toMillis(nanos[(int) Math.ceil(0.95 * MEASURE) - 1]);
			long max = toMillis(nanos[MEASURE - 1]);

			String outcome = "통과";
			if (measureProblem != null) {
				outcome = measureProblem;
				failures.add(scenario.name() + ": " + measureProblem);
			}
			if (p95 > LIMIT_MS) {
				outcome = "p95 초과";
				failures.add(scenario.name() + ": p95 " + p95 + "ms > " + LIMIT_MS + "ms (p50=" + p50 + "ms, p95="
						+ p95 + "ms, max=" + max + "ms)");
			}
			if (sqlCount > MAX_SQL) {
				outcome = "SQL 수 초과";
				failures.add(scenario.name() + ": SQL " + sqlCount + "개 > " + MAX_SQL + "개");
			}
			results.add(new Result(scenario.name(), request, p50, p95, max, sqlCount, outcome));
		}

		assertThat(failures).as("시나리오별 판정 실패 목록").isEmpty();
	}

	@AfterAll
	void 리포트를_쓴다() {
		// 리포트 작성 실패가 테스트의 원래 실패 원인을 가리지 않게 경고만 남긴다
		try {
			writeReport();
		} catch (Exception e) {
			LoggerFactory.getLogger(CourseListPerformanceTest.class).warn("성능 리포트를 쓰지 못했습니다", e);
		}
	}

	private void writeReport() throws IOException {
		if (prepared) {
			collectExplain();
		}

		StringBuilder md = new StringBuilder();
		md.append("# NFR-02 과정 목록 성능 측정\n\n");
		if (!prepared) {
			md.append("**데이터 준비 실패: 아래 수치는 의미가 없다.**\n\n");
		}
		md.append("## 측정 환경\n\n");
		md.append("- DB: ").append(mysql.getDockerImageName())
				.append(" (Testcontainers, 기본 설정, 데이터 디렉터리 tmpfs(메모리)라 디스크 I/O가 없는 조건)\n");
		md.append("- 과정 ").append(courseRows).append("행, 회차 ").append(sessionRows).append("행\n");
		md.append("- 데이터 준비 시간: ").append(prepareMillis).append("ms\n");
		md.append("- JVM: ").append(System.getProperty("java.version")).append("\n");
		md.append("- 방식: 시나리오마다 워밍업 ").append(WARMUP).append("회, 측정 ").append(MEASURE)
				.append("회, 실제 HTTP, 판정 p95 <= ").append(LIMIT_MS).append("ms, SQL <= ").append(MAX_SQL)
				.append("개\n\n");
		md.append("## 시나리오\n\n");
		md.append("| 시나리오 | 요청 | p50(ms) | p95(ms) | max(ms) | SQL 수 | 결과 |\n|---|---|---|---|---|---|---|\n");
		for (Result r : results) {
			md.append("| ").append(r.name()).append(" | `").append(r.request()).append("` | ")
					.append(r.p50()).append(" | ").append(r.p95()).append(" | ").append(r.max()).append(" | ")
					.append(r.sqlCount()).append(" | ").append(r.outcome()).append(" |\n");
		}
		md.append("\n## EXPLAIN (판정 없음)\n\n");
		md.append("SQL은 Specification 쿼리를 손으로 옮긴 근사다.\n\n");
		md.append("| 대상 | table | type | key | rows | Extra |\n|---|---|---|---|---|---|\n");
		for (String[] row : explainRows) {
			md.append("| ").append(String.join(" | ", row)).append(" |\n");
		}

		Path out = Path.of("build", "reports", "performance", "nfr-02.md");
		Files.createDirectories(out.getParent());
		Files.writeString(out, md.toString(), StandardCharsets.UTF_8);
	}

	private void collectExplain() {
		String list = "select c.id, c.title, c.description, c.category, c.status from course c ";
		String order = " order by c.id desc limit ";
		explain("S1 목록", list + "order by c.id desc limit 10");
		explain("S1 count", "select count(c.id) from course c");
		explain("S2 목록", list + "where c.title like '%" + KEYWORD + "%'" + order + "10");
		explain("S2 count", "select count(c.id) from course c where c.title like '%" + KEYWORD + "%'");
		explain("S3 목록", list + "where c.category = '" + CATEGORY + "'" + order + "10");
		explain("S3 count", "select count(c.id) from course c where c.category = '" + CATEGORY + "'");
		explain("S4 목록", list + "where c.status = 'OPEN'" + order + "10");
		explain("S4 count", "select count(c.id) from course c where c.status = 'OPEN'");
		explain("S5 목록", list + "order by c.id desc limit 9990, 10");
		List<Long> ids = jdbcTemplate.queryForList("select id from course order by id desc limit 10", Long.class);
		String in = String.join(",", ids.stream().map(String::valueOf).toList());
		explain("회차 집계(S1의 id 10개)",
				"select course_id, count(*) from course_session where course_id in (" + in + ") group by course_id");
	}

	private void explain(String label, String sql) {
		try {
			for (Map<String, Object> row : jdbcTemplate.queryForList("EXPLAIN " + sql)) {
				explainRows.add(new String[] { label, value(row, "table"), value(row, "type"), value(row, "key"),
						value(row, "rows"), value(row, "Extra") });
			}
		} catch (RuntimeException e) {
			explainRows.add(new String[] { label, "-", "-", "-", "-", "EXPLAIN 실패: " + e.getMessage() });
		}
	}

	private static String value(Map<String, Object> row, String column) {
		for (Map.Entry<String, Object> entry : row.entrySet()) {
			if (entry.getKey().equalsIgnoreCase(column)) {
				return String.valueOf(entry.getValue()).replace("|", "/");
			}
		}
		return "-";
	}

	private Probe call(URI uri) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(uri).GET().timeout(Duration.ofSeconds(30)).build();
		long start = System.nanoTime();
		HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
		long elapsed = System.nanoTime() - start;
		return new Probe(response.statusCode(), response.body(), elapsed);
	}

	/** 문제가 없으면 null, 있으면 사유. 401이면 사유에 그대로 드러난다. */
	private String check(Probe probe, Scenario scenario) {
		if (probe.status() != 200) {
			return "응답 " + probe.status();
		}
		JsonNode content = jsonMapper.readTree(probe.body()).get("content");
		int size = content == null ? -1 : content.size();
		if (size != scenario.expectedSize()) {
			return "content 크기 " + size + " (기대 " + scenario.expectedSize() + ")";
		}
		return null;
	}

	private static long toMillis(long nanos) {
		return nanos / 1_000_000;
	}
}
