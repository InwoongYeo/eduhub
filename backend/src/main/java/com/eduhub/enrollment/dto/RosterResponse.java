package com.eduhub.enrollment.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.domain.SessionStatus;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.repository.RosterRow;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 회차 명단 (FR-08). 확정·수료자와 대기자를 나눠 담는다.
 */
public record RosterResponse(
		@Schema(description = "회차 ID", example = "3", requiredMode = Schema.RequiredMode.REQUIRED)
		Long sessionId,
		@Schema(description = "과정 제목", example = "자바 기초", requiredMode = Schema.RequiredMode.REQUIRED)
		String courseTitle,
		@Schema(description = "회차 번호", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
		int sessionNo,
		@Schema(description = "회차 시작 일시", requiredMode = Schema.RequiredMode.REQUIRED)
		LocalDateTime startsAt,
		@Schema(description = "회차 종료 일시", requiredMode = Schema.RequiredMode.REQUIRED)
		LocalDateTime endsAt,
		@Schema(description = "장소", example = "본사 5층", requiredMode = Schema.RequiredMode.REQUIRED)
		String location,
		@Schema(description = "회차 상태: OPEN, CLOSED", requiredMode = Schema.RequiredMode.REQUIRED)
		SessionStatus sessionStatus,
		@Schema(description = "정원", example = "30", requiredMode = Schema.RequiredMode.REQUIRED)
		int capacity,
		@Schema(description = "확정 인원(수료자 포함)", example = "28", requiredMode = Schema.RequiredMode.REQUIRED)
		int confirmedCount,
		@Schema(description = "CONFIRMED·COMPLETED 신청. 신청순", requiredMode = Schema.RequiredMode.REQUIRED)
		List<RosterEntry> confirmed,
		@Schema(description = "WAITING 신청. 대기 순번순", requiredMode = Schema.RequiredMode.REQUIRED)
		List<RosterEntry> waiting) {

	/** 행의 순서는 그대로 유지한다. 호출 전에 회차의 과정이 로딩되어 있어야 한다. */
	public static RosterResponse of(CourseSession session, List<RosterRow> rows) {
		List<RosterEntry> confirmed = rows.stream()
				.filter(row -> row.status() != EnrollmentStatus.WAITING)
				.map(RosterEntry::from)
				.toList();
		List<RosterEntry> waiting = rows.stream()
				.filter(row -> row.status() == EnrollmentStatus.WAITING)
				.map(RosterEntry::from)
				.toList();
		return new RosterResponse(
				session.getId(),
				session.getCourse().getTitle(),
				session.getSessionNo(),
				session.getStartsAt(),
				session.getEndsAt(),
				session.getLocation(),
				session.getStatus(),
				session.getCapacity(),
				session.getConfirmedCount(),
				confirmed,
				waiting);
	}
}
