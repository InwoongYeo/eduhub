package com.eduhub.enrollment.dto;

import java.time.Instant;

import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.repository.RosterRow;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 회차 명단의 한 건 (FR-08). 대기 순번은 저장하지 않고 조회 시 계산한 값이다 (D-36).
 */
public record RosterEntry(
		@Schema(description = "신청 ID", example = "12", requiredMode = Schema.RequiredMode.REQUIRED)
		Long enrollmentId,
		@Schema(description = "사원 ID(사번으로 사용)", example = "5", requiredMode = Schema.RequiredMode.REQUIRED)
		Long employeeId,
		@Schema(description = "이름", example = "홍길동", requiredMode = Schema.RequiredMode.REQUIRED)
		String name,
		@Schema(description = "이메일", example = "hong@test.local", requiredMode = Schema.RequiredMode.REQUIRED)
		String email,
		@Schema(description = "신청 상태: CONFIRMED, COMPLETED, WAITING", requiredMode = Schema.RequiredMode.REQUIRED)
		EnrollmentStatus status,
		@Schema(description = "신청(재신청이면 마지막 신청) 시각", requiredMode = Schema.RequiredMode.REQUIRED)
		Instant appliedAt,
		@Schema(description = "WAITING일 때만 현재 대기 순번(1부터), 그 밖은 null", example = "2", nullable = true,
				requiredMode = Schema.RequiredMode.REQUIRED)
		Integer waitingNo) {

	public static RosterEntry from(RosterRow row) {
		return new RosterEntry(
				row.enrollmentId(),
				row.employeeId(),
				row.name(),
				row.email(),
				row.status(),
				row.appliedAt(),
				row.waitingNo() == null ? null : Math.toIntExact(row.waitingNo()));
	}
}
