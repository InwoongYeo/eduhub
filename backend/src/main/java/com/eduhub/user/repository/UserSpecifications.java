package com.eduhub.user.repository;

import java.util.ArrayList;
import java.util.List;

import com.eduhub.user.domain.User;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

/**
 * 관리자 사용자 목록 검색 조건 (D-68): 이름 또는 이메일 부분 일치, 활성 여부는 지정하면 일치. 값이 없으면 조건에서 뺀다.
 */
public final class UserSpecifications {

	/** LIKE 이스케이프 문자. CourseSpecifications와 같다 (D-66). */
	private static final char ESCAPE = '!';

	private UserSpecifications() {
	}

	static String escapeLike(String value) {
		return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
	}

	public static Specification<User> search(String keyword, Boolean active) {
		return (root, query, cb) -> {
			List<Predicate> predicates = new ArrayList<>();
			if (StringUtils.hasText(keyword)) {
				String pattern = "%" + escapeLike(keyword.trim()) + "%";
				predicates.add(cb.or(cb.like(root.get("name"), pattern, ESCAPE),
						cb.like(root.get("email"), pattern, ESCAPE)));
			}
			if (active != null) {
				predicates.add(cb.equal(root.get("active"), active));
			}
			return cb.and(predicates.toArray(Predicate[]::new));
		};
	}
}
