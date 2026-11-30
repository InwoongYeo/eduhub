package com.eduhub.enrollment.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.UUID;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.dto.RosterResponse;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/**
 * 명단 조회는 행 수와 관계없이 SQL 2개(회차+과정, 명단 행)여야 한다 (NFR-02, N+1 회귀 방지).
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Transactional
class RosterQueryCountTest {

	@Autowired
	RosterService service;

	@Autowired
	UserRepository userRepository;

	@Autowired
	CourseRepository courseRepository;

	@Autowired
	CourseSessionRepository courseSessionRepository;

	@Autowired
	EnrollmentRepository enrollmentRepository;

	@Autowired
	EntityManager entityManager;

	private final LocalDateTime base = LocalDateTime.of(2099, 1, 1, 9, 0);

	private User user() {
		return userRepository.save(
				User.create("roster-" + UUID.randomUUID() + "@test.local", "encoded", "임직원", Role.EMPLOYEE));
	}

	/** 한 회차에 확정·수료·대기를 돌아가며 count건 준비한다. */
	private CourseSession prepare(int count) {
		Course course = courseRepository.save(Course.create("명단 카운트 과정", "설명", "개발"));
		// 확정·수료 수(= 정원)만큼 자리를 쓰고, 대기는 정원이 찬 뒤에만 만든다 (D-21)
		int seats = count - count / 3;
		CourseSession session = CourseSession.create(course, 1, base, base.plusHours(8), "장소", seats);
		for (int i = 0; i < seats; i++) {
			session.reserveSeat();
		}
		session = courseSessionRepository.save(session);
		EnrollmentStatus[] statuses = {
				EnrollmentStatus.CONFIRMED, EnrollmentStatus.COMPLETED, EnrollmentStatus.WAITING };
		for (int i = 0; i < count; i++) {
			EnrollmentStatus status = statuses[i % 3];
			Enrollment enrollment = Enrollment.create(
					user(), session, status == EnrollmentStatus.COMPLETED ? EnrollmentStatus.CONFIRMED : status);
			if (status == EnrollmentStatus.COMPLETED) {
				enrollment.complete();
			}
			enrollmentRepository.save(enrollment);
		}
		return session;
	}

	private long measuredSqlCount(Long sessionId, RosterResponse[] holder) {
		entityManager.flush();
		entityManager.clear();
		Statistics statistics = entityManager.getEntityManagerFactory()
				.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();

		holder[0] = service.getRoster(sessionId);

		return statistics.getPrepareStatementCount();
	}

	private void assertWaitingNoFilled(RosterResponse response, int expectedWaiting) {
		assertThat(response.waiting()).hasSize(expectedWaiting)
				.allSatisfy(entry -> assertThat(entry.waitingNo()).isNotNull());
		assertThat(response.waiting()).extracting(e -> e.waitingNo())
				.containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, expectedWaiting).boxed().toList());
		assertThat(response.confirmed()).allSatisfy(entry -> assertThat(entry.waitingNo()).isNull());
	}

	@Test
	void 신청_3건을_조회해도_SQL은_2개이고_대기_순번이_채워진다() {
		CourseSession session = prepare(3);
		RosterResponse[] holder = new RosterResponse[1];

		long count = measuredSqlCount(session.getId(), holder);

		assertThat(count).isEqualTo(2);
		assertThat(holder[0].confirmed()).hasSize(2);
		assertWaitingNoFilled(holder[0], 1);
	}

	@Test
	void 신청_6건으로_늘어도_SQL은_2개이고_대기_순번이_채워진다() {
		CourseSession session = prepare(6);
		RosterResponse[] holder = new RosterResponse[1];

		long count = measuredSqlCount(session.getId(), holder);

		assertThat(count).isEqualTo(2);
		assertThat(holder[0].confirmed()).hasSize(4);
		assertWaitingNoFilled(holder[0], 2);
	}
}
