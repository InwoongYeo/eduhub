package com.eduhub.enrollment.service;

import java.util.List;

import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.dto.RosterResponse;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.enrollment.repository.RosterRow;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자의 회차 명단 조회 (FR-08). SQL 2개 고정(회차+과정, 명단 행), 잠금 없음 (NFR-02).
 */
@Service
@Transactional(readOnly = true)
public class RosterService {

	private final CourseSessionRepository courseSessionRepository;
	private final EnrollmentRepository enrollmentRepository;

	public RosterService(CourseSessionRepository courseSessionRepository, EnrollmentRepository enrollmentRepository) {
		this.courseSessionRepository = courseSessionRepository;
		this.enrollmentRepository = enrollmentRepository;
	}

	public RosterResponse getRoster(Long sessionId) {
		CourseSession session = courseSessionRepository.findWithCourseById(sessionId)
				.orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
		List<RosterRow> rows = enrollmentRepository.findRoster(sessionId);
		return RosterResponse.of(session, rows);
	}
}
