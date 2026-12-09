package com.eduhub.enrollment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class DeactivationStepsTest {

	private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
	private static final Long SESSION_ID = 1L;
	private static final Long USER_ID = 10L;
	private static final Long ADMIN_ID = 1L;

	@Mock
	UserRepository userRepository;
	@Mock
	CourseSessionRepository courseSessionRepository;
	@Mock
	EnrollmentRepository enrollmentRepository;
	@Mock
	WaitlistPromoter waitlistPromoter;

	private final LocalDateTime now = LocalDateTime.of(2026, 11, 16, 10, 0);
	private DeactivationSteps steps;
	private Course course;
	private User user;
	private User admin;

	@BeforeEach
	void 준비() {
		Clock clock = Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL);
		steps = new DeactivationSteps(userRepository, courseSessionRepository, enrollmentRepository, waitlistPromoter,
				clock);
		course = Course.create("자바 기초", "입문", "개발");
		user = User.create("emp@test.local", "x", "임직원", Role.EMPLOYEE);
		admin = User.create("admin@test.local", "x", "관리자", Role.ADMIN);
	}

	private CourseSession session(LocalDateTime startsAt) {
		CourseSession session = CourseSession.create(course, 1, startsAt, startsAt.plusHours(8), "본사", 2);
		ReflectionTestUtils.setField(session, "id", SESSION_ID);
		return session;
	}

	private void givenEnrollment(CourseSession session, EnrollmentStatus status) {
		given(courseSessionRepository.findByIdForUpdate(SESSION_ID)).willReturn(Optional.of(session));
		Enrollment enrollment = Enrollment.create(user, session, status);
		given(enrollmentRepository.findBySessionIdAndEmployeeId(SESSION_ID, USER_ID))
				.willReturn(Optional.of(enrollment));
	}

	@Test
	void 사용자를_비활성으로_바꾼다() {
		given(userRepository.findByIdForUpdate(ADMIN_ID)).willReturn(Optional.of(admin));
		given(userRepository.findByIdForUpdate(USER_ID)).willReturn(Optional.of(user));

		steps.markInactive(ADMIN_ID, USER_ID);

		assertThat(user.isActive()).isFalse();
	}

	@Test
	void 자기_자신이면_U002이고_아무것도_조회하지_않는다() {
		assertThatThrownBy(() -> steps.markInactive(ADMIN_ID, ADMIN_ID)).isInstanceOfSatisfying(
				BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SELF_DEACTIVATION));
		verifyNoInteractions(userRepository);
	}

	@Test
	void 없는_사용자면_U001이다() {
		given(userRepository.findByIdForUpdate(ADMIN_ID)).willReturn(Optional.of(admin));
		given(userRepository.findByIdForUpdate(USER_ID)).willReturn(Optional.empty());

		assertThatThrownBy(() -> steps.markInactive(ADMIN_ID, USER_ID)).isInstanceOfSatisfying(
				BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND));
	}

	@Test
	void 요청자와_대상을_id_오름차순으로_잠근다() {
		// 요청자(id 10)가 대상(id 1)보다 id가 커도 대상부터 잠근다
		given(userRepository.findByIdForUpdate(ADMIN_ID)).willReturn(Optional.of(user));
		given(userRepository.findByIdForUpdate(USER_ID)).willReturn(Optional.of(admin));

		steps.markInactive(USER_ID, ADMIN_ID);

		assertThat(user.isActive()).isFalse();

		InOrder order = inOrder(userRepository);
		order.verify(userRepository).findByIdForUpdate(ADMIN_ID);
		order.verify(userRepository).findByIdForUpdate(USER_ID);
	}

	@Test
	void 요청자가_비활성이면_G003이고_대상은_그대로다() {
		admin.deactivate();
		given(userRepository.findByIdForUpdate(ADMIN_ID)).willReturn(Optional.of(admin));
		given(userRepository.findByIdForUpdate(USER_ID)).willReturn(Optional.of(user));

		assertThatThrownBy(() -> steps.markInactive(ADMIN_ID, USER_ID)).isInstanceOfSatisfying(
				BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
		assertThat(user.isActive()).isTrue();
	}

	@Test
	void 요청자가_관리자가_아니면_G003이다() {
		User employee = User.create("other@test.local", "x", "다른 임직원", Role.EMPLOYEE);
		given(userRepository.findByIdForUpdate(ADMIN_ID)).willReturn(Optional.of(employee));
		given(userRepository.findByIdForUpdate(USER_ID)).willReturn(Optional.of(user));

		assertThatThrownBy(() -> steps.markInactive(ADMIN_ID, USER_ID)).isInstanceOfSatisfying(
				BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
		assertThat(user.isActive()).isTrue();
	}

	@Test
	void 정리_도중_다시_활성화된_사용자의_신청은_건드리지_않는다() {
		given(courseSessionRepository.findByIdForUpdate(SESSION_ID)).willReturn(Optional.of(session(now.plusDays(10))));
		given(userRepository.findById(USER_ID)).willReturn(Optional.of(user));

		assertThat(steps.cleanUpSession(SESSION_ID, USER_ID)).isEqualTo(SessionCleanup.NONE);
		verifyNoInteractions(waitlistPromoter, enrollmentRepository);
	}

	@Test
	void 시작_전_회차의_확정은_취소하고_자리를_돌려주고_승급을_채운다() {
		CourseSession session = session(now.plusDays(10));
		session.reserveSeat();
		givenEnrollment(session, EnrollmentStatus.CONFIRMED);

		SessionCleanup result = steps.cleanUpSession(SESSION_ID, USER_ID);

		assertThat(result).isEqualTo(SessionCleanup.CANCELLED_CONFIRMED);
		assertThat(session.getConfirmedCount()).isZero();
		verify(waitlistPromoter).fillVacancies(session);
		verify(enrollmentRepository).saveAndFlush(any(Enrollment.class));
	}

	@Test
	void 시작_전_회차의_대기는_취소만_하고_승급하지_않는다() {
		CourseSession session = session(now.plusDays(10));
		givenEnrollment(session, EnrollmentStatus.WAITING);

		SessionCleanup result = steps.cleanUpSession(SESSION_ID, USER_ID);

		assertThat(result).isEqualTo(SessionCleanup.CANCELLED_WAITING);
		verify(waitlistPromoter, never()).fillVacancies(any());
	}

	@Test
	void 이미_시작한_회차는_그대로_둔다() {
		CourseSession session = session(now.minusHours(1));
		session.reserveSeat();
		givenEnrollment(session, EnrollmentStatus.CONFIRMED);

		assertThat(steps.cleanUpSession(SESSION_ID, USER_ID)).isEqualTo(SessionCleanup.KEPT);
		assertThat(session.getConfirmedCount()).isEqualTo(1);
		verify(enrollmentRepository, never()).saveAndFlush(any());
	}

	@Test
	void 종료된_회차의_대기는_그대로_둔다() {
		CourseSession session = session(now.plusDays(10));
		session.close();
		givenEnrollment(session, EnrollmentStatus.WAITING);

		assertThat(steps.cleanUpSession(SESSION_ID, USER_ID)).isEqualTo(SessionCleanup.KEPT);
		verify(waitlistPromoter, never()).fillVacancies(any());
	}

	@Test
	void 이미_취소됐거나_수료한_신청은_건너뛴다() {
		for (EnrollmentStatus status : new EnrollmentStatus[] { EnrollmentStatus.CANCELLED,
				EnrollmentStatus.COMPLETED }) {
			CourseSession session = session(now.plusDays(10));
			givenEnrollment(session, status);

			assertThat(steps.cleanUpSession(SESSION_ID, USER_ID)).isEqualTo(SessionCleanup.NONE);
		}
		verify(enrollmentRepository, never()).saveAndFlush(any());
	}

	@Test
	void 신청이_없으면_NONE이다() {
		given(courseSessionRepository.findByIdForUpdate(SESSION_ID))
				.willReturn(Optional.of(session(now.plusDays(10))));
		given(enrollmentRepository.findBySessionIdAndEmployeeId(SESSION_ID, USER_ID)).willReturn(Optional.empty());

		assertThat(steps.cleanUpSession(SESSION_ID, USER_ID)).isEqualTo(SessionCleanup.NONE);
	}

	@Test
	void 시작_시각이_정확히_현재이면_시작한_것으로_보고_그대로_둔다() {
		CourseSession session = session(now);
		session.reserveSeat();
		givenEnrollment(session, EnrollmentStatus.CONFIRMED);

		assertThat(steps.cleanUpSession(SESSION_ID, USER_ID)).isEqualTo(SessionCleanup.KEPT);
		assertThat(session.getConfirmedCount()).isEqualTo(1);
		verify(waitlistPromoter, never()).fillVacancies(any());
	}
}
