package com.eduhub.enrollment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.CompletionFailureReason;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.dto.CompletionFailure;
import com.eduhub.enrollment.dto.CompletionResponse;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class CompletionServiceTest {

	private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
	private static final Long SESSION_ID = 1L;

	@Mock
	CourseSessionRepository courseSessionRepository;

	@Mock
	EnrollmentRepository enrollmentRepository;

	// 2026-12-01 09:00 서울
	private final LocalDateTime startsAt = LocalDateTime.of(2026, 12, 1, 9, 0);
	private Course course;

	@BeforeEach
	void 준비() {
		course = Course.create("자바 기초", "입문", "개발");
	}

	private CompletionService serviceAt(LocalDateTime now) {
		Clock clock = Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL);
		return new CompletionService(courseSessionRepository, enrollmentRepository, clock);
	}

	private CourseSession session(int capacity) {
		CourseSession session = CourseSession.create(course, 1, startsAt, startsAt.plusHours(8), "본사", capacity);
		ReflectionTestUtils.setField(session, "id", SESSION_ID);
		return session;
	}

	private void givenLockedSession(CourseSession session) {
		given(courseSessionRepository.findByIdForUpdate(SESSION_ID)).willReturn(Optional.of(session));
	}

	private Enrollment enrollment(long employeeId, CourseSession session, EnrollmentStatus status) {
		User user = User.create("emp" + employeeId + "@test.local", "x", "사원" + employeeId, Role.EMPLOYEE);
		ReflectionTestUtils.setField(user, "id", employeeId);
		return Enrollment.create(user, session, status);
	}

	@Test
	void 회차_잠금_조회가_다른_리포지토리_호출보다_먼저_일어난다() {
		CourseSession session = session(5);
		givenLockedSession(session);
		given(enrollmentRepository.findBySessionIdAndEmployeeIdIn(eq(SESSION_ID), any()))
				.willReturn(List.of(enrollment(1, session, EnrollmentStatus.CONFIRMED)));

		serviceAt(startsAt.plusHours(1)).complete(SESSION_ID, List.of(1L));

		InOrder inOrder = inOrder(courseSessionRepository, enrollmentRepository);
		inOrder.verify(courseSessionRepository).findByIdForUpdate(SESSION_ID);
		inOrder.verify(enrollmentRepository).findBySessionIdAndEmployeeIdIn(eq(SESSION_ID), any());
		inOrder.verifyNoMoreInteractions();
	}

	@Test
	void 사원_ID_목록이_null이면_G001이고_리포지토리를_부르지_않는다() {
		assertThatThrownBy(() -> serviceAt(startsAt.plusHours(1)).complete(SESSION_ID, null))
				.isInstanceOfSatisfying(BusinessException.class,
						e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
		verifyNoInteractions(courseSessionRepository, enrollmentRepository);
	}

	@Test
	void 사원_ID_목록이_비어_있으면_G001이고_리포지토리를_부르지_않는다() {
		assertThatThrownBy(() -> serviceAt(startsAt.plusHours(1)).complete(SESSION_ID, List.of()))
				.isInstanceOfSatisfying(BusinessException.class,
						e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
		verifyNoInteractions(courseSessionRepository, enrollmentRepository);
	}

	@Test
	void 회차가_없으면_C002이고_신청은_조회하지_않는다() {
		given(courseSessionRepository.findByIdForUpdate(SESSION_ID)).willReturn(Optional.empty());

		assertThatThrownBy(() -> serviceAt(startsAt.plusHours(1)).complete(SESSION_ID, List.of(1L)))
				.isInstanceOfSatisfying(BusinessException.class,
						e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SESSION_NOT_FOUND));
		verifyNoInteractions(enrollmentRepository);
	}

	@Test
	void 회차_시작_전이면_E007이고_신청은_조회하지_않는다() {
		givenLockedSession(session(5));

		assertThatThrownBy(() -> serviceAt(startsAt.minusMinutes(1)).complete(SESSION_ID, List.of(1L)))
				.isInstanceOfSatisfying(BusinessException.class,
						e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.COMPLETION_BEFORE_START));
		verifyNoInteractions(enrollmentRepository);
	}

	@Test
	void 회차_시작_정각에는_수료_처리된다() {
		CourseSession session = session(5);
		givenLockedSession(session);
		given(enrollmentRepository.findBySessionIdAndEmployeeIdIn(eq(SESSION_ID), any()))
				.willReturn(List.of(enrollment(1, session, EnrollmentStatus.CONFIRMED)));

		CompletionResponse result = serviceAt(startsAt).complete(SESSION_ID, List.of(1L));

		assertThat(result.completed()).containsExactly(1L);
		assertThat(result.failed()).isEmpty();
	}

	@Test
	void 종료된_회차도_시작_후면_수료_처리된다() {
		CourseSession session = session(5);
		session.close();
		givenLockedSession(session);
		given(enrollmentRepository.findBySessionIdAndEmployeeIdIn(eq(SESSION_ID), any()))
				.willReturn(List.of(enrollment(1, session, EnrollmentStatus.CONFIRMED)));

		CompletionResponse result = serviceAt(startsAt.plusDays(1)).complete(SESSION_ID, List.of(1L));

		assertThat(result.completed()).containsExactly(1L);
	}

	@Test
	void 중복_ID는_한_번만_조회하고_결과는_요청_순서를_유지한다() {
		CourseSession session = session(5);
		givenLockedSession(session);
		// 1: 확정(성공), 2: 대기(실패), 3: 신청 없음. 요청은 [1, 2, 1, 3]
		given(enrollmentRepository.findBySessionIdAndEmployeeIdIn(eq(SESSION_ID), any())).willReturn(List.of(
				enrollment(2, session, EnrollmentStatus.WAITING),
				enrollment(1, session, EnrollmentStatus.CONFIRMED)));

		CompletionResponse result = serviceAt(startsAt.plusHours(1)).complete(SESSION_ID, List.of(1L, 2L, 1L, 3L));

		@SuppressWarnings("unchecked")
		ArgumentCaptor<Collection<Long>> captor = ArgumentCaptor.forClass(Collection.class);
		verify(enrollmentRepository).findBySessionIdAndEmployeeIdIn(eq(SESSION_ID), captor.capture());
		assertThat(captor.getValue()).containsExactly(1L, 2L, 3L);
		assertThat(Set.copyOf(captor.getValue())).hasSize(captor.getValue().size());
		assertThat(result.completed()).containsExactly(1L);
		assertThat(result.failed()).containsExactly(
				new CompletionFailure(2L, CompletionFailureReason.WAITING),
				new CompletionFailure(3L, CompletionFailureReason.NOT_ENROLLED));
	}

	@Test
	void 취소와_이미_수료한_신청은_사유와_함께_실패로_나온다() {
		CourseSession session = session(5);
		givenLockedSession(session);
		given(enrollmentRepository.findBySessionIdAndEmployeeIdIn(eq(SESSION_ID), any())).willReturn(List.of(
				enrollment(1, session, EnrollmentStatus.CANCELLED),
				enrollment(2, session, EnrollmentStatus.COMPLETED)));

		CompletionResponse result = serviceAt(startsAt.plusHours(1)).complete(SESSION_ID, List.of(2L, 1L));

		assertThat(result.completed()).isEmpty();
		assertThat(result.failed()).containsExactly(
				new CompletionFailure(2L, CompletionFailureReason.ALREADY_COMPLETED),
				new CompletionFailure(1L, CompletionFailureReason.CANCELLED));
	}

	@Test
	void 성공한_신청은_COMPLETED가_되고_확정_인원은_그대로다() {
		CourseSession session = session(5);
		session.reserveSeat();
		session.reserveSeat();
		Enrollment first = enrollment(1, session, EnrollmentStatus.CONFIRMED);
		Enrollment second = enrollment(2, session, EnrollmentStatus.CONFIRMED);
		givenLockedSession(session);
		given(enrollmentRepository.findBySessionIdAndEmployeeIdIn(eq(SESSION_ID), any()))
				.willReturn(List.of(first, second));

		CompletionResponse result = serviceAt(startsAt.plusHours(1)).complete(SESSION_ID, List.of(1L, 2L));

		assertThat(result.completed()).containsExactly(1L, 2L);
		assertThat(first.getStatus()).isEqualTo(EnrollmentStatus.COMPLETED);
		assertThat(second.getStatus()).isEqualTo(EnrollmentStatus.COMPLETED);
		assertThat(session.getConfirmedCount()).isEqualTo(2);
		verify(enrollmentRepository, never()).save(any());
	}
}
