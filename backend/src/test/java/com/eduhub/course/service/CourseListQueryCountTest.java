package com.eduhub.course.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.function.IntUnaryOperator;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.dto.CourseSummaryResponse;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;

/**
 * 과정 목록 조회는 과정 수와 관계없이 SQL이 일정해야 한다 (NFR-02, N+1 회귀 방지).
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Transactional
class CourseListQueryCountTest {

	@Autowired
	CourseService courseService;

	@Autowired
	CourseRepository courseRepository;

	@Autowired
	CourseSessionRepository courseSessionRepository;

	@Autowired
	EntityManager entityManager;

	private final LocalDateTime base = LocalDateTime.of(2099, 1, 1, 9, 0);

	private String uniqueCategory() {
		return "perf-" + UUID.randomUUID().toString().substring(0, 8);
	}

	/** 과정 count개를 저장한다. i번째 과정의 회차 수는 sessionCountOf(i). */
	private void prepare(String category, int count, IntUnaryOperator sessionCountOf) {
		for (int i = 0; i < count; i++) {
			Course course = courseRepository.save(Course.create("카운트 과정 " + i, "설명", category));
			for (int n = 1; n <= sessionCountOf.applyAsInt(i); n++) {
				courseSessionRepository.save(CourseSession.create(
						course, n, base.plusDays(n), base.plusDays(n).plusHours(8), "장소", 30));
			}
		}
	}

	private record Measured(long prepareStatementCount, Page<CourseSummaryResponse> result) {
	}

	private Measured measure(String category) {
		entityManager.flush();
		entityManager.clear();
		Statistics statistics = entityManager.getEntityManagerFactory()
				.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();

		Page<CourseSummaryResponse> result = courseService.getCourses(
				null, category, null, PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "id")));

		return new Measured(statistics.getPrepareStatementCount(), result);
	}

	@Test
	void 과정_3개를_조회하면_SQL은_2개이고_회차_수가_채워진다() {
		String category = uniqueCategory();
		prepare(category, 3, i -> 2);

		Measured measured = measure(category);

		// 첫 페이지 결과(3)가 size(10)보다 적으면 Spring Data가 count를 생략한다: 목록 + 회차 집계
		assertThat(measured.prepareStatementCount()).isEqualTo(2);
		assertThat(measured.result().getContent()).hasSize(3)
				.allSatisfy(c -> assertThat(c.sessionCount()).isEqualTo(2));
	}

	@Test
	void 과정_12개로_늘어도_첫_페이지_SQL은_3개이고_회차_수가_저장한_수와_같다() {
		String category = uniqueCategory();
		prepare(category, 12, i -> i % 4);

		Measured measured = measure(category);

		assertThat(measured.prepareStatementCount()).isEqualTo(3);
		assertThat(measured.result().getTotalElements()).isEqualTo(12);
		// id 내림차순이므로 content[k]는 저장 순서 11 - k번째 과정이다
		assertThat(measured.result().getContent()).hasSize(10);
		for (int k = 0; k < 10; k++) {
			assertThat(measured.result().getContent().get(k).sessionCount()).isEqualTo((11 - k) % 4);
		}
	}

	@Test
	void 결과가_없으면_회차_집계_쿼리를_부르지_않는다() {
		Measured measured = measure(uniqueCategory());

		assertThat(measured.prepareStatementCount()).isEqualTo(1);
		assertThat(measured.result().getContent()).isEmpty();
		assertThat(measured.result().getTotalElements()).isZero();
	}
}
