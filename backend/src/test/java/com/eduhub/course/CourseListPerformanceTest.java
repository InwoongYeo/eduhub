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
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.locks.LockSupport;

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
	private static final Duration WAIT_MARGIN = Duration.ofSeconds(60);
	private static final Duration WAIT_LIMIT = CONCURRENT_DURATION.plus(WAIT_MARGIN);
	private static final int OPEN_RATE = 150;
	private static final int OPEN_WORKERS = 50;
	private static final double MIN_SENT_RATIO = 0.95;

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

	private record ConcurrentResult(String name, String model, int users, long thinkMillis, double targetRate,
			long requests, double throughput, long p50, long p95, long max, long lateStarts, double failureRate,
			String outcome) {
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

	/**
	 * C1 평소(닫힌 모델, 판정), C2 몰림 검색(열린 모델, 일정 요청률, 판정), C3 포화(닫힌 모델, 기록만, D-72).
	 * 닫힌 모델은 가상 사용자마다 스레드 하나, 동시에 시작하고 처음 2초는 버린다.
	 */
	private void measureConcurrent(List<String> failures) throws Exception {
		List<ConcurrentResult> judged = new ArrayList<>();
		judged.add(runConcurrent(new ConcurrentScenario("C1 평소", 20, 500, null)));
		judged.add(runOpen("C2 몰림 검색", KEYWORD));
		for (ConcurrentResult result : judged) {
			concurrentResults.add(result);
			if (!"통과".equals(result.outcome())) {
				boolean open = "열린".equals(result.model());
				String rate = open ? ", 목표 " + (int) result.targetRate() + " req/s, 실제 "
						+ String.format("%.1f", result.throughput()) + " req/s" : "";
				String late = open ? ", 늦게 출발 " + result.lateStarts() : "";
				failures.add(result.name() + ": " + result.outcome() + " (요청 " + result.requests() + rate + ", p50="
						+ result.p50() + "ms, p95=" + result.p95() + "ms, max=" + result.max() + "ms" + late
						+ ", 실패율=" + String.format("%.2f%%", result.failureRate() * 100) + ")");
			}
		}
		// C3 포화: 판정하지 않고 기록만 한다
		ConcurrentResult saturation = runConcurrent(new ConcurrentScenario("C3 포화", 50, 0, KEYWORD));
		concurrentResults.add(new ConcurrentResult(saturation.name(), saturation.model(), saturation.users(),
				saturation.thinkMillis(), saturation.targetRate(), saturation.requests(), saturation.throughput(),
				saturation.p50(), saturation.p95(), saturation.max(), saturation.lateStarts(),
				saturation.failureRate(), "기록만"));
	}

	/**
	 * 열린 모델: 예정 시각 t0 + i/OPEN_RATE초에 요청을 보낸다. 응답 시간은 응답 수신 시각 - 예정 시각이라
	 * 늦게 출발한 만큼도 들어간다. 판정 대상은 예정 시각이 t0 + 워밍업 이후인 요청이다.
	 */
	private ConcurrentResult runOpen(String name, String keyword) throws Exception {
		String base = "http://localhost:" + port + "/api/v1/courses?size=" + CONCURRENT_SIZE + "&keyword="
				+ URLEncoder.encode(keyword, StandardCharsets.UTF_8) + "&page=";
		long durationNanos = CONCURRENT_DURATION.toNanos();
		long warmupNanos = CONCURRENT_WARMUP.toNanos();
		long perSecond = 1_000_000_000L;
		long total = (durationNanos * OPEN_RATE + perSecond - 1) / perSecond;
		long firstEligible = (warmupNanos * OPEN_RATE + perSecond - 1) / perSecond;
		long expected = total - firstEligible;

		AtomicLong sequence = new AtomicLong();
		AtomicLong sentEligible = new AtomicLong();
		AtomicLong failed = new AtomicLong();
		AtomicLong lateStarts = new AtomicLong();
		AtomicLong inWindow = new AtomicLong();
		AtomicLongArray latencies = new AtomicLongArray((int) expected);
		for (int i = 0; i < expected; i++) {
			latencies.set(i, -1);
		}

		// 작업 스레드가 뜰 시간을 주려고 시작을 조금 미룬다
		long t0 = System.nanoTime() + 100_000_000L;
		ExecutorService pool = Executors.newFixedThreadPool(OPEN_WORKERS);
		try {
			List<Future<Object>> futures = new ArrayList<>();
			for (int w = 0; w < OPEN_WORKERS; w++) {
				futures.add(pool.submit(() -> {
					while (true) {
						long i = sequence.getAndIncrement();
						if (i >= total) {
							return null;
						}
						long scheduled = t0 + i * perSecond / OPEN_RATE;
						boolean eligible = i >= firstEligible;
						// 순번을 받을 때 이미 예정 시각이 1ms 넘게 지났으면 작업 스레드가 모두 바빠 줄을 선 것이다
						if (eligible && System.nanoTime() - scheduled > 1_000_000L) {
							lateStarts.incrementAndGet();
						}
						long wait;
						while ((wait = scheduled - System.nanoTime()) > 0) {
							LockSupport.parkNanos(wait);
							if (Thread.interrupted()) {
								throw new InterruptedException();
							}
						}
						if (eligible) {
							sentEligible.incrementAndGet();
						}
						URI uri = URI.create(base + ThreadLocalRandom.current().nextInt(CONCURRENT_PAGES));
						boolean ok;
						long received;
						try {
							Probe probe = call(uri);
							// 수신 시각은 JSON 파싱 전에 잡는다 (C1·C3와 같은 기준)
							received = System.nanoTime();
							ok = probe.status() == 200 && contentSize(probe) == CONCURRENT_SIZE;
						} catch (IOException | RuntimeException e) {
							received = System.nanoTime();
							ok = false;
						}
						if (eligible) {
							if (!ok) {
								failed.incrementAndGet();
							}
							latencies.set((int) (i - firstEligible), received - scheduled);
							if (received - t0 <= durationNanos) {
								inWindow.incrementAndGet();
							}
						}
					}
				}));
			}
			// 전체 대기 상한: 예정 종료 + 60초. 넘으면 남은 작업을 취소하고 못 보낸 요청은 실패로 센다
			long deadline = t0 + WAIT_LIMIT.toNanos();
			try {
				for (Future<Object> future : futures) {
					future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
				}
			} catch (TimeoutException e) {
				// 아래에서 미완료 요청으로 드러난다
			}
		} finally {
			pool.shutdownNow();
		}
		// 취소된 작업이 결과를 더 쓰기 전에 읽지 않도록 종료를 기다린다
		try {
			pool.awaitTermination(5, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}

		// 끝나지 못한 판정 대상 요청(못 보냈거나 취소됨)은 응답 시간 무한대로 p95에 넣고 실패로 센다
		long[] all = new long[(int) expected];
		long finishedMax = -1;
		long completed = 0;
		for (int i = 0; i < expected; i++) {
			long value = latencies.get(i);
			if (value >= 0) {
				all[i] = value;
				finishedMax = Math.max(finishedMax, value);
				completed++;
			} else {
				all[i] = Long.MAX_VALUE;
			}
		}
		Arrays.sort(all);
		long sent = sentEligible.get();
		if (completed == 0) {
			return new ConcurrentResult(name, "열린", OPEN_WORKERS, 0, OPEN_RATE, 0, 0, -1, -1, -1, lateStarts.get(),
					1.0, "측정된 요청 없음");
		}
		long timeoutMillis = WAIT_LIMIT.toMillis();
		// 표시값은 끝나지 못한 요청을 대기 상한(예정 종료 + 60초)으로 잘라서 보인다
		long p50 = Math.min(toMillis(all[(int) Math.ceil(0.50 * expected) - 1]), timeoutMillis);
		long p95 = Math.min(toMillis(all[(int) Math.ceil(0.95 * expected) - 1]), timeoutMillis);
		long max = toMillis(finishedMax);
		double seconds = (CONCURRENT_DURATION.toMillis() - CONCURRENT_WARMUP.toMillis()) / 1000.0;
		double failureRate = (double) (failed.get() + (expected - completed)) / expected;
		List<String> reasons = new ArrayList<>();
		if (failureRate >= MAX_FAILURE_RATE) {
			reasons.add("실패율 초과");
		}
		if (p95 > LIMIT_MS) {
			reasons.add("p95 초과");
		}
		if (sent < expected * MIN_SENT_RATIO) {
			reasons.add("부하 미달");
		}
		String outcome = reasons.isEmpty() ? "통과" : String.join(", ", reasons);
		return new ConcurrentResult(name, "열린", OPEN_WORKERS, 0, OPEN_RATE, sent, inWindow.get() / seconds, p50, p95,
				max, lateStarts.get(), failureRate, outcome);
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
						} catch (IOException | RuntimeException e) {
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
				latencies.add(future.get(WAIT_LIMIT.toSeconds(), TimeUnit.SECONDS));
			}
		} finally {
			pool.shutdownNow();
		}

		long[] all = latencies.stream().flatMapToLong(Arrays::stream).sorted().toArray();
		int total = all.length;
		if (total == 0) {
			return new ConcurrentResult(scenario.name(), "닫힌", users, scenario.thinkMillis(), 0, 0, 0, -1, -1, -1, 0,
					1.0, "측정된 요청 없음");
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
		return new ConcurrentResult(scenario.name(), "닫힌", users, scenario.thinkMillis(), 0, total, total / seconds,
				p50, p95, max, 0, failureRate, outcome);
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
		md.append("닫힌 모델(C1, C3)은 가상 사용자마다 스레드 하나, 열린 모델(C2)은 목표 req/s로 예정 시각에 보내고 ")
				.append("작업 스레드 ").append(OPEN_WORKERS).append("개가 처리한다. 동시에 시작, 지속 ")
				.append(CONCURRENT_DURATION.toSeconds()).append("초 중 처음 ").append(CONCURRENT_WARMUP.toSeconds())
				.append("초는 버림, size=").append(CONCURRENT_SIZE).append(", 무작위 페이지 0~")
				.append(CONCURRENT_PAGES - 1).append(", 판정 p95 <= ").append(LIMIT_MS)
				.append("ms, 실패율 < 1% (200이 아니거나 content 크기가 ").append(CONCURRENT_SIZE)
				.append("이 아닌 비율). C2는 예정 시각부터 잰 응답 시간, C3는 판정하지 않는 포화 기록(D-72). ")
				.append("늦게 출발: 판정 대상 중 순번을 받을 때 이미 예정 시각이 1ms 넘게 지난 요청 수(작업 스레드가 모두 바빠 줄을 섬). ")
				.append("실제 req/s는 판정 구간 안에 완료된 요청 기준. ")
				.append("C2에서 끝나지 못한 요청은 p50·p95에 ").append(WAIT_LIMIT.toMillis())
				.append("ms(대기 상한)로 보이고, max는 끝난 요청 기준\n\n");
		md.append("| 시나리오 | 모델 | 부하 | 목표 req/s | 실제 req/s | 요청 수 | p50(ms) | p95(ms) | max(ms) | 늦게 출발 | 실패율 | 판정 |\n")
				.append("|---|---|---|---|---|---|---|---|---|---|---|---|\n");
		for (ConcurrentResult r : concurrentResults) {
			String load = r.targetRate() > 0 ? (int) r.targetRate() + " req/s, 작업 스레드 " + r.users()
					: r.users() + "명, 쉬기 " + (r.thinkMillis() == 0 ? "없음" : r.thinkMillis() + "ms");
			md.append("| ").append(r.name()).append(" | ").append(r.model()).append(" | ").append(load).append(" | ")
					.append(r.targetRate() > 0 ? String.valueOf((int) r.targetRate()) : "-").append(" | ")
					.append(String.format("%.1f", r.throughput())).append(" | ").append(r.requests()).append(" | ")
					.append(r.p50()).append(" | ").append(r.p95()).append(" | ").append(r.max()).append(" | ")
					.append("열린".equals(r.model()) ? String.valueOf(r.lateStarts()) : "-").append(" | ").append(String.format("%.2f%%", r.failureRate() * 100))
					.append(" | ").append(r.outcome()).append(" |\n");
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
