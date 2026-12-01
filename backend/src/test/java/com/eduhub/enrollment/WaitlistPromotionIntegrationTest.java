package com.eduhub.enrollment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.notification.domain.NotificationType;
import com.eduhub.notification.repository.NotificationRepository;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 정원 증가 승급 통합 테스트 (D-41). 리스너가 회차 수정과 같은 트랜잭션에서 실행되는지 확인한다.
 * 기본은 테스트마다 롤백하고, 롤백 자체를 검증하는 I5만 트랜잭션 없이 실제 커밋·롤백한 뒤 직접 정리한다.
 */
@SpringBootTest
@Transactional
class WaitlistPromotionIntegrationTest {

	private static final String EMAIL_PREFIX = "promo-";
	private static final String EMAIL_SUFFIX = "@test.local";

	@Autowired
	private EnrollmentService enrollmentService;
	@Autowired
	private CourseAdminService courseAdminService;
	@Autowired
	private UserRepository userRepository;
	@Autowired
	private NotificationRepository notificationRepository;
	@Autowired
	private TransactionTemplate transactionTemplate;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private EntityManager entityManager;

	private final String runId = UUID.randomUUID().toString();
	private final List<Long> courseIds = new ArrayList<>();

	/** I5처럼 커밋된 데이터만 지운다. 롤백되는 다른 테스트에서는 지울 행이 없다. 순서: 알림 -> 신청 -> 회차 -> 과정 -> 사용자. */
	@AfterEach
	void tearDown() {
		String like = EMAIL_PREFIX + runId + "-%" + EMAIL_SUFFIX;
		jdbcTemplate.update("DELETE FROM notification WHERE employee_id IN (SELECT id FROM users WHERE email LIKE ?)", like);
		for (Long courseId : courseIds) {
			jdbcTemplate.update(
					"DELETE FROM enrollment WHERE session_id IN (SELECT id FROM course_session WHERE course_id = ?)", courseId);
			jdbcTemplate.update("DELETE FROM course_session WHERE course_id = ?", courseId);
			jdbcTemplate.update("DELETE FROM course WHERE id = ?", courseId);
		}
		jdbcTemplate.update("DELETE FROM users WHERE email LIKE ?", like);
	}

	private Long newEmployee(int n) {
		return userRepository.save(User.create(EMAIL_PREFIX + runId + "-" + n + EMAIL_SUFFIX, "x", "승급" + n, Role.EMPLOYEE))
				.getId();
	}

	private SessionResponse newSession(int capacity) {
		Long courseId = courseAdminService.createCourse(new CourseRequest("승급 통합 테스트 과정", "설명", "TEST")).id();
		courseIds.add(courseId);
		return courseAdminService.addSession(courseId, request(capacity, "대강당"));
	}

	private static SessionRequest request(int capacity, String location) {
		return new SessionRequest(LocalDateTime.of(2099, 1, 1, 10, 0), LocalDateTime.of(2099, 1, 1, 18, 0), location,
				capacity);
	}

	/** 직원 n명을 순서대로 만들고 신청시킨다. */
	private List<Long> enrollInOrder(Long sessionId, int count) {
		List<Long> employees = new ArrayList<>();
		for (int i = 1; i <= count; i++) {
			Long id = newEmployee(i);
			employees.add(id);
			enrollmentService.enroll(sessionId, id);
		}
		return employees;
	}

	private long promoted(Long employeeId) {
		return notificationRepository.countByEmployeeIdAndType(employeeId, NotificationType.WAITLIST_PROMOTED);
	}

	private int confirmedCount(Long sessionId) {
		return jdbcTemplate.queryForObject("SELECT confirmed_count FROM course_session WHERE id = ?", Integer.class,
				sessionId);
	}

	private int waitingCount(Long sessionId) {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM enrollment WHERE session_id = ? AND status = 'WAITING'",
				Integer.class, sessionId);
	}

	private long promotedTotal(List<Long> employees) {
		return employees.stream().mapToLong(this::promoted).sum();
	}

	@Test
	@DisplayName("I1: 정원 2에 5명 신청 후 정원을 4로 늘리면 대기 1·2순위가 확정되고 승급 알림을 받는다")
	void 정원을_늘리면_대기_앞순번이_승급하고_알림이_기록된다() {
		SessionResponse session = newSession(2);
		List<Long> e = enrollInOrder(session.id(), 5);

		SessionResponse updated = courseAdminService.updateSession(session.id(), request(4, "대강당"));

		assertThat(updated.remainingSeats()).isZero();
		EnrollmentResponse third = enrollmentService.findMine(session.id(), e.get(2));
		EnrollmentResponse fourth = enrollmentService.findMine(session.id(), e.get(3));
		EnrollmentResponse fifth = enrollmentService.findMine(session.id(), e.get(4));
		assertThat(third.status()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(third.waitingNo()).isNull();
		assertThat(fourth.status()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(fourth.waitingNo()).isNull();
		assertThat(fifth.status()).isEqualTo(EnrollmentStatus.WAITING);
		assertThat(fifth.waitingNo()).isEqualTo(1);
		assertThat(promoted(e.get(2))).isEqualTo(1);
		assertThat(promoted(e.get(3))).isEqualTo(1);
		assertThat(promoted(e.get(4))).isZero();
		assertThat(promotedTotal(e)).isEqualTo(2);
		entityManager.flush();
		assertThat(confirmedCount(session.id())).isEqualTo(4);
	}

	@Test
	@DisplayName("I2: 빈자리와 대기자가 함께 있는 기존 회차는 장소만 바꾸는 수정으로도 채워진다")
	void 빈자리와_대기자가_있는_회차는_장소만_수정해도_승급한다() {
		SessionResponse session = newSession(2);
		List<Long> e = enrollInOrder(session.id(), 4);
		entityManager.flush();
		jdbcTemplate.update("UPDATE course_session SET capacity = 4 WHERE id = ?", session.id());
		entityManager.flush();
		entityManager.clear();

		SessionResponse updated = courseAdminService.updateSession(session.id(), request(4, "소강당"));

		assertThat(updated.remainingSeats()).isZero();
		assertThat(enrollmentService.findMine(session.id(), e.get(2)).status()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(enrollmentService.findMine(session.id(), e.get(3)).status()).isEqualTo(EnrollmentStatus.CONFIRMED);
		entityManager.flush();
		assertThat(confirmedCount(session.id())).isEqualTo(4);
		assertThat(promoted(e.get(2))).isEqualTo(1);
		assertThat(promoted(e.get(3))).isEqualTo(1);
		assertThat(promotedTotal(e)).isEqualTo(2);
	}

	@Test
	@DisplayName("I3: 이미 시작한 회차의 정원 증가는 C007이고 대기·확정 인원·알림이 그대로다")
	void 시작한_회차는_정원을_늘려도_승급하지_않고_C007이다() {
		SessionResponse session = newSession(2);
		List<Long> e = enrollInOrder(session.id(), 4);
		entityManager.flush();
		jdbcTemplate.update("UPDATE course_session SET starts_at = ?, ends_at = ? WHERE id = ?",
				LocalDateTime.of(2000, 1, 1, 10, 0), LocalDateTime.of(2000, 1, 1, 18, 0), session.id());
		entityManager.flush();
		entityManager.clear();

		assertThatThrownBy(() -> courseAdminService.updateSession(session.id(), request(4, "대강당")))
				.isInstanceOfSatisfying(BusinessException.class,
						ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.SESSION_ALREADY_STARTED));

		assertThat(waitingCount(session.id())).isEqualTo(2);
		assertThat(confirmedCount(session.id())).isEqualTo(2);
		assertThat(promotedTotal(e)).isZero();
	}

	@Test
	@DisplayName("I4: 정원을 확정 인원보다 줄이면 C005이고 상태·인원·알림이 그대로다")
	void 정원을_확정_인원보다_줄이면_C005이고_상태가_그대로다() {
		SessionResponse session = newSession(2);
		List<Long> e = enrollInOrder(session.id(), 3);
		entityManager.flush();

		assertThatThrownBy(() -> courseAdminService.updateSession(session.id(), request(1, "대강당")))
				.isInstanceOfSatisfying(BusinessException.class,
						ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CAPACITY_BELOW_CONFIRMED));

		assertThat(waitingCount(session.id())).isEqualTo(1);
		assertThat(confirmedCount(session.id())).isEqualTo(2);
		assertThat(promotedTotal(e)).isZero();
	}

	/**
	 * 클래스의 @Transactional을 끄고 실제 커밋된 준비 데이터 위에서, 수정 트랜잭션을 롤백한다.
	 * 승급과 알림이 수정과 같은 트랜잭션이면 함께 사라지고, 트랜잭션 안에서는 보인다.
	 */
	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	@DisplayName("I5: 승급 뒤 수정 트랜잭션을 롤백하면 승급과 알림이 함께 롤백된다")
	void 수정_트랜잭션이_롤백되면_승급과_알림도_롤백된다() {
		SessionResponse session = newSession(2);
		List<Long> e = enrollInOrder(session.id(), 5);

		transactionTemplate.executeWithoutResult(status -> {
			courseAdminService.updateSession(session.id(), request(4, "대강당"));
			// 같은 트랜잭션 안에서는 승급과 알림이 보인다: 만들어진 뒤 함께 롤백됨을 증명한다
			entityManager.flush();
			assertThat(confirmedCount(session.id())).isEqualTo(4);
			assertThat(waitingCount(session.id())).isEqualTo(1);
			assertThat(promoted(e.get(2))).isEqualTo(1);
			assertThat(promoted(e.get(3))).isEqualTo(1);
			status.setRollbackOnly();
		});

		assertThat(waitingCount(session.id())).isEqualTo(3);
		assertThat(confirmedCount(session.id())).isEqualTo(2);
		assertThat(promotedTotal(e)).isZero();
		Integer notifications = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM notification WHERE type = 'WAITLIST_PROMOTED' AND employee_id IN "
						+ "(SELECT employee_id FROM enrollment WHERE session_id = ?)",
				Integer.class, session.id());
		assertThat(notifications).isZero();
	}
}
