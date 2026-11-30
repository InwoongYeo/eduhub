package com.eduhub.enrollment.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.dto.CompletionResponse;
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
 * 수료 처리에서 신청의 사원 ID를 읽을 때 User 프록시가 초기화되어 추가 SQL이 생기지 않아야 한다 (NFR-02).
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Transactional
class CompletionQueryCountTest {

	@Autowired
	CompletionService service;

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

	private User user() {
		return userRepository.save(
				User.create("complete-" + UUID.randomUUID() + "@test.local", "encoded", "임직원", Role.EMPLOYEE));
	}

	@Test
	void 수료_처리는_User를_추가_조회하지_않고_SELECT_2개와_UPDATE_3개만_실행한다() {
		LocalDateTime past = LocalDateTime.now().minusDays(1);
		Course course = courseRepository.save(Course.create("수료 카운트 과정", "설명", "개발"));
		CourseSession session = CourseSession.create(course, 1, past, past.plusHours(8), "장소", 3);
		for (int i = 0; i < 3; i++) {
			session.reserveSeat();
		}
		session = courseSessionRepository.save(session);
		User c1 = user();
		User c2 = user();
		User c3 = user();
		User w = user();
		enrollmentRepository.save(Enrollment.create(c1, session, EnrollmentStatus.CONFIRMED));
		enrollmentRepository.save(Enrollment.create(c2, session, EnrollmentStatus.CONFIRMED));
		enrollmentRepository.save(Enrollment.create(c3, session, EnrollmentStatus.CONFIRMED));
		enrollmentRepository.save(Enrollment.create(w, session, EnrollmentStatus.WAITING));
		Long sessionId = session.getId();
		List<Long> ids = List.of(c1.getId(), c2.getId(), c3.getId(), w.getId());

		entityManager.flush();
		entityManager.clear();
		Statistics statistics = entityManager.getEntityManagerFactory()
				.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();

		CompletionResponse result = service.complete(sessionId, ids);
		entityManager.flush();

		assertThat(result.completed()).containsExactly(c1.getId(), c2.getId(), c3.getId());
		assertThat(result.failed()).hasSize(1);
		assertThat(statistics.getEntityFetchCount()).isZero();
		assertThat(statistics.getEntityStatistics(User.class.getName()).getLoadCount()).isZero();
		assertThat(statistics.getPrepareStatementCount()).isEqualTo(5);
	}
}
