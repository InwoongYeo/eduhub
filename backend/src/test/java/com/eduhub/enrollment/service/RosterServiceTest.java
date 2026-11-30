package com.eduhub.enrollment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.domain.SessionStatus;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.dto.RosterEntry;
import com.eduhub.enrollment.dto.RosterResponse;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.enrollment.repository.RosterRow;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class RosterServiceTest {

	private static final Long SESSION_ID = 3L;

	@Mock
	CourseSessionRepository courseSessionRepository;

	@Mock
	EnrollmentRepository enrollmentRepository;

	private RosterService rosterService;
	private CourseSession session;

	private final LocalDateTime startsAt = LocalDateTime.of(2026, 12, 1, 9, 0);

	@BeforeEach
	void 준비() {
		rosterService = new RosterService(courseSessionRepository, enrollmentRepository);
		Course course = Course.create("자바 기초", "입문", "개발");
		session = CourseSession.create(course, 2, startsAt, startsAt.plusHours(8), "본사 5층", 10);
		ReflectionTestUtils.setField(session, "id", SESSION_ID);
	}

	private RosterRow row(long enrollmentId, long employeeId, EnrollmentStatus status, Long waitingNo) {
		return new RosterRow(enrollmentId, employeeId, "사원" + employeeId, "e" + employeeId + "@test.local",
				status, Instant.parse("2026-11-01T00:00:00Z").plusSeconds(enrollmentId), waitingNo);
	}

	@Test
	void 회차가_없으면_C002이고_명단은_조회하지_않는다() {
		given(courseSessionRepository.findWithCourseById(SESSION_ID)).willReturn(Optional.empty());

		assertThatThrownBy(() -> rosterService.getRoster(SESSION_ID))
				.isInstanceOfSatisfying(BusinessException.class,
						e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SESSION_NOT_FOUND));
		verifyNoInteractions(enrollmentRepository);
	}

	@Test
	void 확정과_수료는_confirmed로_대기는_waiting으로_나뉘고_순서가_유지된다() {
		given(courseSessionRepository.findWithCourseById(SESSION_ID)).willReturn(Optional.of(session));
		given(enrollmentRepository.findRoster(SESSION_ID)).willReturn(List.of(
				row(1, 11, EnrollmentStatus.CONFIRMED, null),
				row(2, 12, EnrollmentStatus.WAITING, 1L),
				row(3, 13, EnrollmentStatus.COMPLETED, null),
				row(4, 14, EnrollmentStatus.WAITING, 2L)));

		RosterResponse result = rosterService.getRoster(SESSION_ID);

		assertThat(result.confirmed()).extracting(RosterEntry::enrollmentId).containsExactly(1L, 3L);
		assertThat(result.confirmed()).extracting(RosterEntry::status)
				.containsExactly(EnrollmentStatus.CONFIRMED, EnrollmentStatus.COMPLETED);
		assertThat(result.waiting()).extracting(RosterEntry::enrollmentId).containsExactly(2L, 4L);
	}

	@Test
	void 회차_필드가_응답에_매핑된다() {
		session.reserveSeat();
		given(courseSessionRepository.findWithCourseById(SESSION_ID)).willReturn(Optional.of(session));
		given(enrollmentRepository.findRoster(SESSION_ID)).willReturn(List.of());

		RosterResponse result = rosterService.getRoster(SESSION_ID);

		assertThat(result.sessionId()).isEqualTo(SESSION_ID);
		assertThat(result.courseTitle()).isEqualTo("자바 기초");
		assertThat(result.sessionNo()).isEqualTo(2);
		assertThat(result.startsAt()).isEqualTo(startsAt);
		assertThat(result.endsAt()).isEqualTo(startsAt.plusHours(8));
		assertThat(result.location()).isEqualTo("본사 5층");
		assertThat(result.sessionStatus()).isEqualTo(SessionStatus.OPEN);
		assertThat(result.capacity()).isEqualTo(10);
		assertThat(result.confirmedCount()).isEqualTo(1);
		assertThat(result.confirmed()).isEmpty();
		assertThat(result.waiting()).isEmpty();
	}

	@Test
	void 대기_순번은_정수로_바뀌고_그_밖의_상태는_null이다() {
		given(courseSessionRepository.findWithCourseById(SESSION_ID)).willReturn(Optional.of(session));
		given(enrollmentRepository.findRoster(SESSION_ID)).willReturn(List.of(
				row(1, 11, EnrollmentStatus.CONFIRMED, null),
				row(2, 12, EnrollmentStatus.WAITING, 3L)));

		RosterResponse result = rosterService.getRoster(SESSION_ID);

		assertThat(result.confirmed().get(0).waitingNo()).isNull();
		RosterEntry waiting = result.waiting().get(0);
		assertThat(waiting.waitingNo()).isEqualTo(3);
		assertThat(waiting.employeeId()).isEqualTo(12L);
		assertThat(waiting.name()).isEqualTo("사원12");
		assertThat(waiting.email()).isEqualTo("e12@test.local");
	}
}
