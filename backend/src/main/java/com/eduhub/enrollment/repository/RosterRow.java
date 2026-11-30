package com.eduhub.enrollment.repository;

import java.time.Instant;

import com.eduhub.enrollment.domain.EnrollmentStatus;

/** 회차 명단 한 행 (FR-08). {@code waitingNo}는 WAITING일 때만 값이 있고 그 밖에는 null. */
public record RosterRow(Long enrollmentId, Long employeeId, String name, String email, EnrollmentStatus status,
		Instant appliedAt, Long waitingNo) {
}
