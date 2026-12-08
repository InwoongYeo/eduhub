package com.eduhub.course.repository;

import java.util.ArrayList;
import java.util.List;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseStatus;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

/**
 * FR-01 검색 조건 (D-18): 제목은 부분 일치, 분류는 정확히 일치, 상태는 지정하면 일치. 값이 없으면 조건에서 뺀다.
 */
public final class CourseSpecifications {

	/** LIKE 이스케이프 문자(MySQL에서 역슬래시는 문자열 이스케이프와 겹쳐 !를 쓴다). 검색어의 %·_는 와일드카드가 아니라 글자로 찾는다 (NFR-03, D-66). */
	private static final char ESCAPE = '!';

	private CourseSpecifications() {
	}

	static String escapeLike(String value) {
		return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
	}

	public static Specification<Course> search(String keyword, String category, CourseStatus status) {
		return (root, query, cb) -> {
			List<Predicate> predicates = new ArrayList<>();
			if (StringUtils.hasText(keyword)) {
				predicates.add(cb.like(root.get("title"), "%" + escapeLike(keyword.trim()) + "%", ESCAPE));
			}
			if (StringUtils.hasText(category)) {
				predicates.add(cb.equal(root.get("category"), category.trim()));
			}
			if (status != null) {
				predicates.add(cb.equal(root.get("status"), status));
			}
			return cb.and(predicates.toArray(Predicate[]::new));
		};
	}
}
