package com.eduhub.enrollment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.eduhub.course.dto.CourseRequest;
import com.eduhub.course.dto.SessionRequest;
import com.eduhub.course.dto.SessionResponse;
import com.eduhub.course.service.CourseAdminService;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.dto.EnrollmentResponse;
import com.eduhub.enrollment.service.EnrollmentService;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * 비활성 대기자 자동 승급 통합 테스트 (D-46). 테스트마다 롤백한다.
 * IA1·IA2는 앞 묶음에서 취소한 행이 다음 조회에 다시 나오지 않는다(AUTO flush)는 것을 실제 DB로 증명한다.
 */
@SpringBootTest
@Transactional
class InactiveWaitlistIntegrationTest {

	private static final String EMAIL_SUFFIX = "@test.local";

	@Autowired
	private EnrollmentService enrollmentService;
	@Autowired
	private CourseAdminService courseAdminService;
	@Autowired
	private UserRepository userRepository;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private EntityManager entityManager;

	private final String runId = UUID.randomUUID().toString();
	private int seq = 0;

	private User newEmployee() {
		seq++;
		return userRepository.save(User.create("inactive-" + runId + "-" + seq + EMAIL_SUFFIX, "x", "비활성" + seq, Role.EMPLOYEE));
	}

	private SessionResponse newSession(int capacity) {
		Long courseId = courseAdminService.createCourse(new CourseRequest("비활성 대기자 과정", "설명", "TEST")).id();
		return courseAdminService.addSession(courseId, request(capacity));
	}

	private static SessionRequest request(int capacity) {
		return new SessionRequest(LocalDateTime.of(2099, 1, 1, 10, 0), LocalDateTime.of(2099, 1, 1, 18, 0), "대강당",
				capacity);
	}

	/** 순서대로 신청시킨다. 앞 정원만큼은 확정, 나머지는 대기가 된다. */
	private List<User> enrollInOrder(Long sessionId, int count) {
		List<User> users = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			User user = newEmployee();
			users.add(user);
			enrollmentService.enroll(sessionId, user.getId());
		}
		return users;
	}

	private void deactivate(User user) {
		user.deactivate();
		entityManager.flush();
		// 서비스가 같은 영속성 컨텍스트의 객체가 아니라 DB의 실제 값을 읽게 한다. 이후에는 엔티티 참조 대신 ID만 쓴다
		entityManager.clear();
	}

	/** DB에 저장된 신청 상태를 직접 읽는다. */
	private EnrollmentStatus statusOf(Long sessionId, User user) {
		entityManager.flush();
		return EnrollmentStatus.valueOf(jdbcTemplate.queryForObject(
				"SELECT status FROM enrollment WHERE session_id = ? AND employee_id = ?", String.class, sessionId,
				user.getId()));
	}

	private EnrollmentResponse mine(Long sessionId, User user) {
		return enrollmentService.findMine(sessionId, user.getId());
	}

	private int confirmedCount(Long sessionId) {
		entityManager.flush();
		return jdbcTemplate.queryForObject("SELECT confirmed_count FROM course_session WHERE id = ?", Integer.class,
				sessionId);
	}

	/** 회차에 신청한 사람 기준으로 센다. `employee_id IN (SELECT ...)`는 그 사람이 이 회차 소속인지 확인하는 조건이다. */
	private int promotedNotifications(Long sessionId, User user) {
		entityManager.flush();
		return jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM notification WHERE type = 'WAITLIST_PROMOTED' AND employee_id = ? AND employee_id IN "
						+ "(SELECT employee_id FROM enrollment WHERE session_id = ?)",
				Integer.class, user.getId(), sessionId);
	}

	private int promotedNotificationsTotal(Long sessionId) {
		entityManager.flush();
		return jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM notification WHERE type = 'WAITLIST_PROMOTED' AND employee_id IN "
						+ "(SELECT employee_id FROM enrollment WHERE session_id = ?)",
				Integer.class, sessionId);
	}

	@Test
	@DisplayName("IA1: 취소로 빈 자리는 비활성 1순위를 취소하고 다음 활성 대기자 A가 받으며 알림은 A만 기록된다")
	void IA1_취소로_생긴_자리는_비활성_1순위를_건너뛰고_A가_받는다() {
		SessionResponse session = newSession(1);
		List<User> u = enrollInOrder(session.id(), 3);
		User p = u.get(0);
		User x = u.get(1);
		User a = u.get(2);
		deactivate(x);

		enrollmentService.cancel(session.id(), p.getId());

		assertThat(statusOf(session.id(), p)).isEqualTo(EnrollmentStatus.CANCELLED);
		assertThat(statusOf(session.id(), x)).isEqualTo(EnrollmentStatus.CANCELLED);
		assertThat(statusOf(session.id(), a)).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(confirmedCount(session.id())).isEqualTo(1);
		assertThat(promotedNotifications(session.id(), a)).isEqualTo(1);
		assertThat(promotedNotifications(session.id(), x)).isZero();
		assertThat(promotedNotificationsTotal(session.id())).isEqualTo(1);
	}

	@Test
	@DisplayName("IA2: 정원을 늘리면 비활성 X는 취소되고 A와 B가 확정되며 알림은 A와 B에게만 기록된다")
	void IA2_정원을_늘리면_비활성_X를_취소하고_A와_B가_확정된다() {
		SessionResponse session = newSession(2);
		List<User> u = enrollInOrder(session.id(), 5);
		User x = u.get(2);
		User a = u.get(3);
		User b = u.get(4);
		deactivate(x);

		SessionResponse updated = courseAdminService.updateSession(session.id(), request(4));

		assertThat(updated.remainingSeats()).isZero();
		assertThat(statusOf(session.id(), x)).isEqualTo(EnrollmentStatus.CANCELLED);
		assertThat(statusOf(session.id(), a)).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(statusOf(session.id(), b)).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(confirmedCount(session.id())).isEqualTo(4);
		assertThat(promotedNotifications(session.id(), a)).isEqualTo(1);
		assertThat(promotedNotifications(session.id(), b)).isEqualTo(1);
		assertThat(promotedNotifications(session.id(), x)).isZero();
		assertThat(promotedNotificationsTotal(session.id())).isEqualTo(2);
	}

	@Test
	@DisplayName("IA3: 활성 대기자가 없으면 비활성 X만 취소되고 확정 인원은 0이며 알림은 없다")
	void IA3_활성_대기자가_없으면_빈자리로_남고_알림이_없다() {
		SessionResponse session = newSession(1);
		List<User> u = enrollInOrder(session.id(), 2);
		User p = u.get(0);
		User x = u.get(1);
		deactivate(x);

		enrollmentService.cancel(session.id(), p.getId());

		assertThat(statusOf(session.id(), x)).isEqualTo(EnrollmentStatus.CANCELLED);
		assertThat(confirmedCount(session.id())).isZero();
		assertThat(promotedNotificationsTotal(session.id())).isZero();
	}

	@Test
	@DisplayName("IA4: 비활성 X가 1순위가 아니면 A만 확정되고 X는 대기 순번 1로 그대로 남는다")
	void IA4_차례가_오지_않은_비활성_대기자는_대기로_남는다() {
		SessionResponse session = newSession(1);
		List<User> u = enrollInOrder(session.id(), 3);
		User p = u.get(0);
		User a = u.get(1);
		User x = u.get(2);
		deactivate(x);

		enrollmentService.cancel(session.id(), p.getId());

		assertThat(statusOf(session.id(), a)).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(statusOf(session.id(), x)).isEqualTo(EnrollmentStatus.WAITING);
		EnrollmentResponse xResponse = mine(session.id(), x);
		assertThat(xResponse.waitingNo()).isEqualTo(1);
		assertThat(confirmedCount(session.id())).isEqualTo(1);
		assertThat(promotedNotifications(session.id(), a)).isEqualTo(1);
		assertThat(promotedNotifications(session.id(), x)).isZero();
	}
}
