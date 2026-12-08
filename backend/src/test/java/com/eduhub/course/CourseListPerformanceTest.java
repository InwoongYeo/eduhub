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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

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
	private static final int CONCURRENT_PAGES = 50;
	private static final int CONCURRENT_SIZE = 20;
	private static final Duration CONCURRENT_WARMUP = Duration.ofSeconds(2);
	private static final Duration CONCURRENT_DURATION = Duration.ofSeconds(10);
	private static final double MAX_FAILURE_RATE = 0.01;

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
	private final List<ConcurrentResult> concurrentResults = new ArrayList<>();
	private final List<String[]> explainRows = new ArrayList<>();

	private record Scenario(String name, String query, int expectedSize) {
	}

	private record Result(String name, String request, long p50, long p95, long max, long sqlCount, String outcome) {
	}

	private record ConcurrentScenario(String name, int users, long thinkMillis, String keyword) {
	}

	private record ConcurrentResult(String name, int users, long thinkMillis, long requests, double throughput,
			long p50, long p95, long max, double failureRate, String outcome) {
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
	void 과정_목록은_1만_건에서_순차와_동시_시나리오_모두_판정을_통과한다() throws Exception {
		List<String> failures = new ArrayList<>();
		measureSequential(failures);
		measureConcurrent(failures);
		assertThat(failures).as("시나리오별 판정 실패 목록").isEmpty();
	}

	private void measureSequential(List<String> failures) throws Exception {
		int deepPageExpected = (int) Math.max(0, Math.min(10, courseRows - 9_990));
		List<Scenario> scenarios = List.of(
				new Scenario("S1 기본", "", 10),
				new Scenario("S2 제목 검색", "?keyword=" + URLEncoder.encode(KEYWORD, StandardCharsets.UTF_8), 10),
				new Scenario("S3 분류", "?category=" + URLEncoder.encode(CATEGORY, StandardCharsets.UTF_8), 10),
				new Scenario("S4 상태", "?status=OPEN", 10),
				new Scenario("S5 깊은 페이지", "?page=999&size=10", deepPageExpected),
				new Scenario("S6 size=100", "?size=100", 100));

		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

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
	}

	/** 가상 사용자마다 스레드 하나. 동시에 시작하고, 시작 후 처음 2초는 버린다. */
	private void measureConcurrent(List<String> failures) throws Exception {
		List<ConcurrentScenario> scenarios = List.of(
				new ConcurrentScenario("C1 평소", 20, 500, null),
				new ConcurrentScenario("C2 몰림 검색", 50, 0, KEYWORD));
		for (ConcurrentScenario scenario : scenarios) {
			ConcurrentResult result = runConcurrent(scenario);
			concurrentResults.add(result);
			if (!"통과".equals(result.outcome())) {
				failures.add(scenario.name() + ": " + result.outcome() + " (요청 " + result.requests() + ", p50="
						+ result.p50() + "ms, p95=" + result.p95() + "ms, max=" + result.max() + "ms, 실패율="
						+ String.format("%.2f%%", result.failureRate() * 100) + ")");
			}
		}
	}

	private ConcurrentResult runConcurrent(ConcurrentScenario scenario) throws Exception {
		String keywordQuery = scenario.keyword() == null ? ""
				: "&keyword=" + URLEncoder.encode(scenario.keyword(), StandardCharsets.UTF_8);
		String base = "http://localhost:" + port + "/api/v1/courses?size=" + CONCURRENT_SIZE + keywordQuery
				+ "&page=";
		int users = scenario.users();
		List<long[]> latencies = new ArrayList<>();
		AtomicLong failed = new AtomicLong();
		CountDownLatch ready = new CountDownLatch(users);
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(users);
		try {
			List<Future<long[]>> futures = new ArrayList<>();
			for (int u = 0; u < users; u++) {
				futures.add(pool.submit(() -> {
					long[] buffer = new long[1024];
					int count = 0;
					ready.countDown();
					go.await();
					long start = System.nanoTime();
					long warmupEnd = start + CONCURRENT_WARMUP.toNanos();
					long end = start + CONCURRENT_DURATION.toNanos();
					while (System.nanoTime() < end) {
						URI uri = URI.create(base + ThreadLocalRandom.current().nextInt(CONCURRENT_PAGES));
						long begun = System.nanoTime();
						boolean ok;
						long elapsed;
						try {
							Probe probe = call(uri);
							elapsed = probe.nanos();
							ok = probe.status() == 200 && contentSize(probe) == CONCURRENT_SIZE;
						} catch (IOException e) {
							elapsed = System.nanoTime() - begun;
							ok = false;
						}
						if (begun >= warmupEnd) {
							if (!ok) {
								failed.incrementAndGet();
							}
							if (count == buffer.length) {
								buffer = Arrays.copyOf(buffer, count * 2);
							}
							buffer[count++] = elapsed;
						}
						if (scenario.thinkMillis() > 0) {
							Thread.sleep(scenario.thinkMillis());
						}
					}
					return Arrays.copyOf(buffer, count);
				}));
			}
			ready.await();
			go.countDown();
			for (Future<long[]> future : futures) {
				latencies.add(future.get(CONCURRENT_DURATION.toSeconds() + 60, TimeUnit.SECONDS));
			}
		} finally {
			pool.shutdownNow();
		}

		long[] all = latencies.stream().flatMapToLong(Arrays::stream).sorted().toArray();
		int total = all.length;
		if (total == 0) {
			return new ConcurrentResult(scenario.name(), users, scenario.thinkMillis(), 0, 0, -1, -1, -1, 1.0,
					"측정된 요청 없음");
		}
		long p50 = toMillis(all[(int) Math.ceil(0.50 * total) - 1]);
		long p95 = toMillis(all[(int) Math.ceil(0.95 * total) - 1]);
		long max = toMillis(all[total - 1]);
		double seconds = (CONCURRENT_DURATION.toMillis() - CONCURRENT_WARMUP.toMillis()) / 1000.0;
		double failureRate = (double) failed.get() / total;
		String outcome = "통과";
		if (failureRate >= MAX_FAILURE_RATE) {
			outcome = "실패율 초과";
		}
		if (p95 > LIMIT_MS) {
			outcome = "p95 초과";
		}
		return new ConcurrentResult(scenario.name(), users, scenario.thinkMillis(), total, total / seconds, p50,
				p95, max, failureRate, outcome);
	}

	private int contentSize(Probe probe) {
		JsonNode content = jsonMapper.readTree(probe.body()).get("content");
		return content == null ? -1 : content.size();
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
		md.append("\n## 동시 부하\n\n");
		md.append("가상 사용자마다 스레드 하나, 동시에 시작, 시작 후 ").append(CONCURRENT_WARMUP.toSeconds())
				.append("초는 버림, size=").append(CONCURRENT_SIZE).append(", 무작위 페이지 0~")
				.append(CONCURRENT_PAGES - 1).append(", 판정 p95 <= ").append(LIMIT_MS)
				.append("ms, 실패율 < 1% (200이 아니거나 content 크기가 ").append(CONCURRENT_SIZE)
				.append("이 아닌 비율)\n\n");
		md.append("| 시나리오 | 사용자 수 | 쉬기 | 지속 시간 | 요청 수 | req/s | p50(ms) | p95(ms) | max(ms) | 실패율 | 판정 |\n")
				.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
		for (ConcurrentResult r : concurrentResults) {
			md.append("| ").append(r.name()).append(" | ").append(r.users()).append(" | ")
					.append(r.thinkMillis() == 0 ? "없음" : r.thinkMillis() + "ms").append(" | ")
					.append(CONCURRENT_DURATION.toSeconds()).append("초(워밍업 ").append(CONCURRENT_WARMUP.toSeconds())
					.append("초 제외) | ").append(r.requests()).append(" | ")
					.append(String.format("%.1f", r.throughput())).append(" | ").append(r.p50()).append(" | ")
					.append(r.p95()).append(" | ").append(r.max()).append(" | ")
					.append(String.format("%.2f%%", r.failureRate() * 100)).append(" | ").append(r.outcome())
					.append(" |\n");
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
