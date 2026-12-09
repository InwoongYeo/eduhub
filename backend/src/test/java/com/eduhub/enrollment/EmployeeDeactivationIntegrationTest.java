package com.eduhub.enrollment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.dto.DeactivationResponse;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.enrollment.service.DeactivationSteps;
import com.eduhub.enrollment.service.EmployeeDeactivationService;
import com.eduhub.enrollment.service.EnrollmentService;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.mockito.Mockito;

/**
 * 사용자 비활성화 통합 테스트 (D-68, UD6). 조정자가 트랜잭션을 나누므로 테스트를 롤백하지 않고 실제로 커밋한 뒤
 * JDBC로 상태를 확인하고, 만든 데이터는 직접 지운다.
 */
@SpringBootTest
class EmployeeDeactivationIntegrationTest {

	private static final String EMAIL_PREFIX = "deact-";
	private static final String EMAIL_SUFFIX = "@test.local";

	@Autowired
	private EmployeeDeactivationService deactivationService;
	@Autowired
	private EnrollmentService enrollmentService;
	@Autowired
	private UserRepository userRepository;
	@Autowired
	private CourseRepository courseRepository;
	@Autowired
	private CourseSessionRepository courseSessionRepository;
	@Autowired
	private EnrollmentRepository enrollmentRepository;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	private final String runId = UUID.randomUUID().toString();
	private final List<Long> courseIds = new ArrayList<>();
	private int seq = 0;

	@MockitoSpyBean
	private DeactivationSteps steps;

	/** 문장마다 실패해도 끝까지 지우고, 끝에 첫 예외를 다시 던진다. */
	@AfterEach
	void tearDown() {
		Mockito.reset(steps);
		String like = EMAIL_PREFIX + runId + "-%" + EMAIL_SUFFIX;
		String users = "(SELECT id FROM users WHERE email LIKE ?)";
		List<RuntimeException> failures = new ArrayList<>();
		runSafely(failures, "DELETE FROM notification WHERE employee_id IN " + users, like);
		for (Long courseId : courseIds) {
			runSafely(failures, "DELETE FROM enrollment WHERE employee_id IN " + users
					+ " AND session_id IN (SELECT id FROM course_session WHERE course_id = ?)", like, courseId);
			runSafely(failures, "DELETE FROM course_session WHERE course_id = ?", courseId);
			runSafely(failures, "DELETE FROM course WHERE id = ?", courseId);
		}
		runSafely(failures, "DELETE FROM users WHERE email LIKE ?", like);
		if (!failures.isEmpty()) {
			throw failures.get(0);
		}
	}

	private void runSafely(List<RuntimeException> failures, String sql, Object... args) {
		try {
			jdbcTemplate.update(sql, args);
		} catch (RuntimeException e) {
			failures.add(e);
		}
	}

	private Long newAdmin() {
		seq++;
		return userRepository.save(User.create(EMAIL_PREFIX + runId + "-" + seq + EMAIL_SUFFIX, "x", "관리자" + seq,
				Role.ADMIN)).getId();
	}

	private Long newEmployee() {
		seq++;
		return userRepository.save(User.create(EMAIL_PREFIX + runId + "-" + seq + EMAIL_SUFFIX, "x", "비활성화" + seq,
				Role.EMPLOYEE)).getId();
	}

	private Long newSession(LocalDateTime startsAt, int capacity) {
		Course course = courseRepository.save(Course.create("비활성화 통합 과정", "설명", "TEST"));
		courseIds.add(course.getId());
		return courseSessionRepository
				.save(CourseSession.create(course, 1, startsAt, startsAt.plusHours(8), "대강당", capacity)).getId();
	}

	private String statusOf(Long sessionId, Long userId) {
		return jdbcTemplate.queryForObject("SELECT status FROM enrollment WHERE session_id = ? AND employee_id = ?",
				String.class, sessionId, userId);
	}

	private int confirmedCount(Long sessionId) {
		return jdbcTemplate.queryForObject("SELECT confirmed_count FROM course_session WHERE id = ?", Integer.class,
				sessionId);
	}

	private int totalNotifications(Long userId) {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notification WHERE employee_id = ?", Integer.class,
				userId);
	}

	private int notifications(Long userId, String type) {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notification WHERE employee_id = ? AND type = ?",
				Integer.class, userId, type);
	}

	@Test
	@DisplayName("UD6: 비활성화하면 시작 전 회차는 취소되고 대기 1순위가 승급하며 시작한 회차는 그대로 둔다")
	void UD6_비활성화하면_시작_전_회차만_정리하고_대기자가_승급한다() {
		Long admin = newAdmin();
		Long target = newEmployee();
		Long waiter = newEmployee();
		Long future = newSession(LocalDateTime.of(2099, 1, 1, 10, 0), 1);
		enrollmentService.enroll(future, target);
		enrollmentService.enroll(future, waiter);
		Long started = newSession(LocalDateTime.of(2020, 1, 1, 10, 0), 5);
		CourseSession startedSession = courseSessionRepository.findById(started).orElseThrow();
		startedSession.reserveSeat();
		courseSessionRepository.saveAndFlush(startedSession);
		enrollmentRepository.saveAndFlush(Enrollment.create(userRepository.findById(target).orElseThrow(),
				courseSessionRepository.findById(started).orElseThrow(), EnrollmentStatus.CONFIRMED));
		assertThat(statusOf(future, waiter)).isEqualTo("WAITING");

		int targetNotificationsBefore = totalNotifications(target);

		DeactivationResponse response = deactivationService.deactivate(admin, target);

		assertThat(response).isEqualTo(new DeactivationResponse(target, false, 1, 0, 1));
		assertThat(statusOf(future, target)).isEqualTo("CANCELLED");
		assertThat(statusOf(future, waiter)).isEqualTo("CONFIRMED");
		assertThat(confirmedCount(future)).isEqualTo(1);
		assertThat(notifications(waiter, "WAITLIST_PROMOTED")).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notification WHERE employee_id = ? AND type = 'WAITLIST_PROMOTED'",
				Integer.class, target)).isZero();
		assertThat(totalNotifications(target)).isEqualTo(targetNotificationsBefore);
		assertThat(statusOf(started, target)).isEqualTo("CONFIRMED");
		assertThat(confirmedCount(started)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, target)).isFalse();
	}

	@Test
	@DisplayName("다시 비활성화하면 정리만 다시 돌고 이미 정리된 신청은 세지 않는다")
	void 두_번째_비활성화는_멱등이다() {
		Long admin = newAdmin();
		Long target = newEmployee();
		Long future = newSession(LocalDateTime.of(2099, 1, 1, 10, 0), 2);
		enrollmentService.enroll(future, target);

		assertThat(deactivationService.deactivate(admin, target).cancelledConfirmed()).isEqualTo(1);
		DeactivationResponse again = deactivationService.deactivate(admin, target);

		assertThat(again).isEqualTo(new DeactivationResponse(target, false, 0, 0, 0));
		assertThat(confirmedCount(future)).isZero();
	}

	@Test
	@DisplayName("대상이 대기자면 취소만 되고 확정 인원은 그대로이며 승급이 없다")
	void 대기_신청_비활성화는_확정_인원을_바꾸지_않는다() {
		Long admin = newAdmin();
		Long confirmed = newEmployee();
		Long target = newEmployee();
		Long future = newSession(LocalDateTime.of(2099, 1, 1, 10, 0), 1);
		enrollmentService.enroll(future, confirmed);
		enrollmentService.enroll(future, target);
		assertThat(statusOf(future, target)).isEqualTo("WAITING");

		DeactivationResponse response = deactivationService.deactivate(admin, target);

		assertThat(response).isEqualTo(new DeactivationResponse(target, false, 0, 1, 0));
		assertThat(statusOf(future, target)).isEqualTo("CANCELLED");
		assertThat(statusOf(future, confirmed)).isEqualTo("CONFIRMED");
		assertThat(confirmedCount(future)).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notification WHERE type = 'WAITLIST_PROMOTED' AND employee_id IN (?, ?)",
				Integer.class, confirmed, target)).isZero();
	}

	@Test
	@DisplayName("두 번째 회차 정리가 실패해도 앞 단계는 커밋돼 있고, 다시 호출하면 남은 회차를 마저 정리한다")
	void 중간_실패_뒤_재호출하면_마저_정리한다() {
		Long admin = newAdmin();
		Long target = newEmployee();
		Long first = newSession(LocalDateTime.of(2099, 1, 1, 10, 0), 2);
		Long second = newSession(LocalDateTime.of(2099, 2, 1, 10, 0), 2);
		enrollmentService.enroll(first, target);
		enrollmentService.enroll(second, target);
		doThrow(new IllegalStateException("의도한 실패")).when(steps).cleanUpSession(eq(second), anyLong());

		assertThatThrownBy(() -> deactivationService.deactivate(admin, target))
				.isInstanceOf(IllegalStateException.class);

		assertThat(jdbcTemplate.queryForObject("SELECT active FROM users WHERE id = ?", Boolean.class, target)).isFalse();
		assertThat(statusOf(first, target)).isEqualTo("CANCELLED");
		assertThat(statusOf(second, target)).isEqualTo("CONFIRMED");
		assertThat(confirmedCount(second)).isEqualTo(1);

		Mockito.reset(steps);
		DeactivationResponse again = deactivationService.deactivate(admin, target);

		assertThat(again).isEqualTo(new DeactivationResponse(target, false, 1, 0, 0));
		assertThat(statusOf(second, target)).isEqualTo("CANCELLED");
		assertThat(confirmedCount(second)).isZero();
	}
}
