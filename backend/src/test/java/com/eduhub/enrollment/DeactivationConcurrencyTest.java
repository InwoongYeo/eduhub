package com.eduhub.enrollment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.dto.DeactivationResponse;
import com.eduhub.enrollment.dto.EnrollmentResponse;
import com.eduhub.enrollment.service.EmployeeDeactivationService;
import com.eduhub.enrollment.service.EnrollmentService;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * 사용자 비활성화 동시성 테스트 (D-68, 설계 4-2·6절). 실제 MySQL 8.4에서 신청·취소와 비활성화가 겹쳐도
 * 정원·대기 불변식이 지켜지고 교착이 없는지 확인한다. 서비스를 직접 호출하며 클래스에 @Transactional을 붙이지 않는다.
 * 컨테이너 구성은 EnrollmentConcurrencyTest와 같다(컨텍스트·컨테이너 재사용).
 */
@SpringBootTest
@Testcontainers
class DeactivationConcurrencyTest {

	private static final int ROUNDS = 40;
	private static final int UC1_APPLICANTS = 5;

	@Container
	@ServiceConnection
	// 이 환경에서는 MySQL 초기화가 2분 이상 걸려 기본 대기 120초를 넘는다. 데이터 디렉터리를 tmpfs로 두어 단축하고 대기를 300초로 늘린다.
	static MySQLContainer mysql = new MySQLContainer("mysql:8.4")
			.withTmpFs(Map.of("/var/lib/mysql", "rw"))
			.withStartupTimeoutSeconds(300)
			.withConnectTimeoutSeconds(300);

	@Autowired
	private EnrollmentService enrollmentService;
	@Autowired
	private EmployeeDeactivationService deactivationService;
	@Autowired
	private CourseRepository courseRepository;
	@Autowired
	private CourseSessionRepository courseSessionRepository;
	@Autowired
	private UserRepository userRepository;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	private Long courseId;
	private int userSeq;

	@BeforeEach
	void setUp() {
		Course course = courseRepository.save(Course.create("비활성화 동시성 과정", "부하 테스트용", "TEST"));
		courseId = course.getId();
	}

	@AfterEach
	void tearDown() {
		if (courseId != null) {
			jdbcTemplate.update("DELETE FROM enrollment WHERE session_id IN (SELECT id FROM course_session WHERE course_id = ?)",
					courseId);
			jdbcTemplate.update("DELETE FROM course_session WHERE course_id = ?", courseId);
			jdbcTemplate.update("DELETE FROM course WHERE id = ?", courseId);
		}
		jdbcTemplate.update(
				"DELETE FROM notification WHERE employee_id IN (SELECT id FROM users WHERE email LIKE 'load-%@test.local')");
		jdbcTemplate.update("DELETE FROM users WHERE email LIKE 'load-%@test.local'");
	}

	private Long createSession(int capacity) {
		Course course = courseRepository.findById(courseId).orElseThrow();
		int nextNo = courseSessionRepository.findMaxSessionNo(courseId) + 1;
		CourseSession session = CourseSession.create(course, nextNo,
				LocalDateTime.of(2099, 1, 1, 10, 0), LocalDateTime.of(2099, 1, 1, 18, 0), "대강당", capacity);
		return courseSessionRepository.save(session).getId();
	}

	private Long createUser(String prefix) {
		return createUser(prefix, Role.EMPLOYEE);
	}

	private Long createUser(String prefix, Role role) {
		User user = User.create("load-" + prefix + "-" + (userSeq++) + "@test.local", "x", prefix, role);
		return userRepository.save(user).getId();
	}

	/** 모든 작업을 같은 순간에(시작 래치 기준, 일부 작업은 0~9ms 지연해 선후 조합을 넓힌다) 출발시키고 결과를 모은다. 예외도 결과로 담는다. */
	private List<Object> runConcurrently(List<Callable<?>> tasks) throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
		try {
			CountDownLatch ready = new CountDownLatch(tasks.size());
			CountDownLatch start = new CountDownLatch(1);
			List<Future<Object>> futures = new ArrayList<>();
			for (Callable<?> task : tasks) {
				futures.add(executor.submit(() -> {
					ready.countDown();
					start.await();
					try {
						return task.call();
					} catch (Throwable t) {
						return t;
					}
				}));
			}
			if (!ready.await(30, TimeUnit.SECONDS)) {
				fail("작업 스레드가 30초 안에 출발 대기 상태가 되지 않았다");
			}
			start.countDown();
			List<Object> results = new ArrayList<>();
			for (Future<Object> future : futures) {
				results.add(future.get(60, TimeUnit.SECONDS));
			}
			return results;
		} finally {
			executor.shutdownNow();
		}
	}

	private static boolean isLockFailure(Throwable t) {
		for (Throwable c = t; c != null; c = c.getCause()) {
			// 교착(DeadlockLoser)은 PessimisticLockingFailureException의 하위라 함께 잡힌다
			if (c instanceof CannotAcquireLockException || c instanceof PessimisticLockingFailureException) {
				return true;
			}
			if (c.getCause() == c) {
				break;
			}
		}
		return false;
	}

	private static boolean isInactiveRejection(Throwable t) {
		return t instanceof BusinessException be && be.getErrorCode() == ErrorCode.UNAUTHORIZED;
	}

	private int count(Long sessionId, Long userId, String... statuses) {
		int total = 0;
		for (String status : statuses) {
			total += jdbcTemplate.queryForObject(
					"SELECT COUNT(*) FROM enrollment WHERE session_id = ? AND employee_id = ? AND status = ?",
					Integer.class, sessionId, userId, status);
		}
		return total;
	}

	private int countAll(Long sessionId, String status) {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM enrollment WHERE session_id = ? AND status = ?",
				Integer.class, sessionId, status);
	}

	private String statusOf(Long sessionId, Long userId) {
		List<String> rows = jdbcTemplate.queryForList(
				"SELECT status FROM enrollment WHERE session_id = ? AND employee_id = ?", String.class, sessionId, userId);
		return rows.isEmpty() ? "NONE" : rows.get(0);
	}

	private int confirmedCountOf(Long sessionId) {
		return jdbcTemplate.queryForObject("SELECT confirmed_count FROM course_session WHERE id = ?",
				Integer.class, sessionId);
	}

	private int capacityOf(Long sessionId) {
		return jdbcTemplate.queryForObject("SELECT capacity FROM course_session WHERE id = ?",
				Integer.class, sessionId);
	}

	@Test
	@DisplayName("UC1: 정원 3에 5명이 동시에 신청하는 순간 그중 1명을 비활성화해도 정원 불변식이 지켜지고 교착이 없다 (40회)")
	void 신청과_비활성화가_동시에_실행돼도_정원과_대기_불변식이_유지된다() throws Exception {
		Map<String, Integer> distribution = new TreeMap<>();
		for (int round = 1; round <= ROUNDS; round++) {
			Long sessionId = createSession(3);
			Long adminId = createUser("admin", Role.ADMIN);
			List<Long> applicants = new ArrayList<>();
			for (int i = 0; i < UC1_APPLICANTS; i++) {
				applicants.add(createUser("uc1"));
			}
			Long target = applicants.get(round % UC1_APPLICANTS);

			// 비활성화 시작 - 대상 신청 시작 간격을 라운드마다 -5ms~+5ms로 훑는다
			long offsetNanos = ((long) (round - 1) * 10_000_000L / (ROUNDS - 1)) - 5_000_000L;
			List<Callable<?>> tasks = new ArrayList<>();
			for (Long userId : applicants) {
				long enrollDelay = userId.equals(target) ? Math.max(0, -offsetNanos) : 0;
				tasks.add(() -> {
					LockSupport.parkNanos(enrollDelay);
					return enrollmentService.enroll(sessionId, userId);
				});
			}
			long deactivateDelay = Math.max(0, offsetNanos);
			tasks.add(() -> {
				LockSupport.parkNanos(deactivateDelay);
				return deactivationService.deactivate(adminId, target);
			});
			List<Object> results = runConcurrently(tasks);

			int targetIndex = applicants.indexOf(target);
			for (int i = 0; i < applicants.size(); i++) {
				Object r = results.get(i);
				if (r instanceof Throwable t) {
					assertThat(isLockFailure(t)).as("라운드 %d 교착·락 실패: %s", round, t).isFalse();
				}
				if (i == targetIndex) {
					assertThat(r instanceof EnrollmentResponse || isInactiveRejection(r instanceof Throwable t ? t : null))
							.as("라운드 %d 대상 신청 결과: %s", round, r).isTrue();
				} else {
					assertThat(r).as("라운드 %d 비대상 신청 결과", round).isInstanceOf(EnrollmentResponse.class);
				}
			}
			assertThat(results.get(UC1_APPLICANTS)).as("라운드 %d 비활성화 결과", round).isInstanceOf(DeactivationResponse.class);
			DeactivationResponse response = (DeactivationResponse) results.get(UC1_APPLICANTS);
			String outcome = results.get(targetIndex) instanceof Throwable ? "대상 신청 거절(UNAUTHORIZED)"
					: "대상 신청 성공 뒤 정리(확정 " + response.cancelledConfirmed() + ", 대기 " + response.cancelledWaiting() + ")";
			distribution.merge(outcome, 1, Integer::sum);

			assertThat(jdbcTemplate.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, target))
					.as("라운드 %d 대상 active", round).isFalse();
			assertThat(count(sessionId, target, "CONFIRMED", "WAITING")).as("라운드 %d 대상의 열린 신청", round).isZero();
			int confirmedRows = countAll(sessionId, "CONFIRMED");
			int waitingRows = countAll(sessionId, "WAITING");
			assertThat(confirmedCountOf(sessionId)).as("라운드 %d confirmed_count", round).isEqualTo(confirmedRows);
			assertThat(confirmedRows).as("라운드 %d 확정 행 ≤ 정원", round).isLessThanOrEqualTo(capacityOf(sessionId));
			if (waitingRows > 0) {
				assertThat(confirmedRows).as("라운드 %d 빈자리가 있는데 대기자가 있다", round).isEqualTo(capacityOf(sessionId));
			}
			// 정원 3에 비대상 4명이 신청하므로 최종 확정 3, 대기 1이다
			assertThat(confirmedRows).as("라운드 %d 확정 행", round).isEqualTo(3);
			assertThat(waitingRows).as("라운드 %d 대기 행 = 비대상 수 - 3", round).isEqualTo(UC1_APPLICANTS - 1 - 3);
		}
		System.out.println("UC1 결과 분포 (" + ROUNDS + "회): " + distribution);
	}

	@Test
	@DisplayName("UC2: 정원 1에서 확정자 A의 취소와 대기 1순위 B의 비활성화가 동시에 실행돼도 B는 확정되지 않고 C가 확정된다 (40회)")
	void 확정자_취소와_대기_1순위_비활성화가_동시에_실행돼도_승급이_올바르다() throws Exception {
		Map<String, Integer> distribution = new TreeMap<>();
		for (int round = 1; round <= ROUNDS; round++) {
			Long sessionId = createSession(1);
			Long adminId = createUser("admin", Role.ADMIN);
			Long a = createUser("uc2a");
			Long b = createUser("uc2b");
			Long c = createUser("uc2c");
			assertThat(enrollmentService.enroll(sessionId, a).status().name()).isEqualTo("CONFIRMED");
			assertThat(enrollmentService.enroll(sessionId, b).status().name()).isEqualTo("WAITING");
			assertThat(enrollmentService.enroll(sessionId, c).status().name()).isEqualTo("WAITING");

			List<Callable<?>> tasks = new ArrayList<>();
			long delay = (round - 1) % 10;
			tasks.add(() -> {
				Thread.sleep(delay);
				return enrollmentService.cancel(sessionId, a);
			});
			tasks.add(() -> deactivationService.deactivate(adminId, b));
			List<Object> results = runConcurrently(tasks);

			for (Object r : results) {
				if (r instanceof Throwable t) {
					assertThat(isLockFailure(t)).as("라운드 %d 교착·락 실패: %s", round, t).isFalse();
					fail("라운드 %d 예상 밖 예외: %s", round, t);
				}
			}
			assertThat(results.get(1)).as("라운드 %d 비활성화 결과", round).isInstanceOf(DeactivationResponse.class);
			DeactivationResponse response = (DeactivationResponse) results.get(1);
			assertThat(response.keptStarted()).as("라운드 %d keptStarted", round).isZero();
			distribution.merge("B 정리: 확정 " + response.cancelledConfirmed() + ", 대기 " + response.cancelledWaiting(), 1,
					Integer::sum);

			assertThat(statusOf(sessionId, b)).as("라운드 %d B 상태", round).isEqualTo("CANCELLED");
			assertThat(statusOf(sessionId, a)).as("라운드 %d A 상태", round).isEqualTo("CANCELLED");
			assertThat(statusOf(sessionId, c)).as("라운드 %d C 상태", round).isEqualTo("CONFIRMED");
			assertThat(countAll(sessionId, "CONFIRMED")).as("라운드 %d 확정 행", round).isEqualTo(1);
			assertThat(confirmedCountOf(sessionId)).as("라운드 %d confirmed_count", round).isEqualTo(1);
			assertThat(jdbcTemplate.queryForObject(
					"SELECT COUNT(*) FROM notification WHERE employee_id = ? AND type = 'WAITLIST_PROMOTED'", Integer.class, c))
					.as("라운드 %d C 승급 알림", round).isEqualTo(1);
		}
		System.out.println("UC2 결과 분포 (" + ROUNDS + "회): " + distribution);
	}
}
