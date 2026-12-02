package com.eduhub.enrollment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDateTime;
import java.util.List;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.notification.domain.NotificationType;
import com.eduhub.notification.service.NotificationService;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class WaitlistPromoterTest {

	private static final Long SESSION_ID = 1L;
	private static final LocalDateTime STARTS_AT = LocalDateTime.of(2099, 12, 1, 9, 0);

	@Mock
	EnrollmentRepository enrollmentRepository;

	@Mock
	NotificationService notificationService;

	WaitlistPromoter promoter;

	@BeforeEach
	void setUp() {
		promoter = new WaitlistPromoter(enrollmentRepository, notificationService);
	}

	private CourseSession session(int capacity, int confirmed) {
		CourseSession session = CourseSession.create(Course.create("자바 기초", "입문", "개발"), 1,
				STARTS_AT, STARTS_AT.plusHours(8), "본사", capacity);
		ReflectionTestUtils.setField(session, "id", SESSION_ID);
		ReflectionTestUtils.setField(session, "confirmedCount", confirmed);
		return session;
	}

	private Enrollment waiter(CourseSession session, String email, boolean active) {
		User user = User.create(email, "encoded", "임직원", Role.EMPLOYEE);
		if (!active) {
			user.deactivate();
		}
		return Enrollment.create(user, session, EnrollmentStatus.WAITING);
	}

	@SafeVarargs
	private void stubBatch(int limit, List<Enrollment> first, List<Enrollment>... rest) {
		given(enrollmentRepository.findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(SESSION_ID,
				EnrollmentStatus.WAITING, Limit.of(limit))).willReturn(first, rest);
	}

	@Test
	void PR1_빈자리_2에_활성_대기자가_있으면_앞_2명을_확정하고_알림을_기록한다() {
		CourseSession session = session(4, 2);
		Enrollment a = waiter(session, "a@eduhub.local", true);
		Enrollment b = waiter(session, "b@eduhub.local", true);
		stubBatch(2, List.of(a, b));

		int promoted = promoter.fillVacancies(session);

		assertThat(promoted).isEqualTo(2);
		assertThat(a.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(b.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(session.getConfirmedCount()).isEqualTo(4);
		verify(notificationService).record(a.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		verify(notificationService).record(b.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		verify(enrollmentRepository, times(1)).findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(any(), any(),
				any(Limit.class));
	}

	@Test
	void PR2_1순위가_비활성이면_취소하고_다음_활성_대기자를_확정한다() {
		CourseSession session = session(3, 2);
		Enrollment x = waiter(session, "x@eduhub.local", false);
		Enrollment a = waiter(session, "a@eduhub.local", true);
		stubBatch(1, List.of(x), List.of(a));

		int promoted = promoter.fillVacancies(session);

		assertThat(promoted).isEqualTo(1);
		assertThat(x.getStatus()).isEqualTo(EnrollmentStatus.CANCELLED);
		assertThat(a.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(session.getConfirmedCount()).isEqualTo(3);
		verify(notificationService).record(a.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		verify(notificationService, never()).record(eq(x.getEmployee()), any(), any());
	}

	@Test
	void PR3_묶음이_모두_비활성이면_다시_읽어_다음_묶음을_확정한다() {
		CourseSession session = session(4, 2);
		Enrollment x = waiter(session, "x@eduhub.local", false);
		Enrollment y = waiter(session, "y@eduhub.local", false);
		Enrollment a = waiter(session, "a@eduhub.local", true);
		Enrollment b = waiter(session, "b@eduhub.local", true);
		stubBatch(2, List.of(x, y), List.of(a, b));

		int promoted = promoter.fillVacancies(session);

		assertThat(promoted).isEqualTo(2);
		assertThat(x.getStatus()).isEqualTo(EnrollmentStatus.CANCELLED);
		assertThat(y.getStatus()).isEqualTo(EnrollmentStatus.CANCELLED);
		assertThat(a.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(b.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(session.getConfirmedCount()).isEqualTo(4);
		verify(enrollmentRepository, times(2)).findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(SESSION_ID,
				EnrollmentStatus.WAITING, Limit.of(2));
		verify(notificationService, times(2)).record(any(), eq(session), eq(NotificationType.WAITLIST_PROMOTED));
		verify(notificationService, never()).record(eq(x.getEmployee()), any(), any());
		verify(notificationService, never()).record(eq(y.getEmployee()), any(), any());
	}

	@Test
	void PR4_활성_대기자가_없으면_비활성만_취소하고_확정_인원과_알림은_그대로이다() {
		CourseSession session = session(3, 2);
		Enrollment x = waiter(session, "x@eduhub.local", false);
		stubBatch(1, List.of(x), List.of());

		int promoted = promoter.fillVacancies(session);

		assertThat(promoted).isZero();
		assertThat(x.getStatus()).isEqualTo(EnrollmentStatus.CANCELLED);
		assertThat(session.getConfirmedCount()).isEqualTo(2);
		verify(enrollmentRepository, times(2)).findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(SESSION_ID,
				EnrollmentStatus.WAITING, Limit.of(1));
		verifyNoInteractions(notificationService);
	}

	@Test
	void PR7_묶음_안에서_일부만_확정되면_다음_조회의_Limit은_남은_빈자리로_다시_계산한다() {
		CourseSession session = session(4, 2);
		Enrollment a = waiter(session, "a@eduhub.local", true);
		Enrollment x = waiter(session, "x@eduhub.local", false);
		Enrollment b = waiter(session, "b@eduhub.local", true);
		given(enrollmentRepository.findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(SESSION_ID,
				EnrollmentStatus.WAITING, Limit.of(2))).willReturn(List.of(a, x));
		given(enrollmentRepository.findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(SESSION_ID,
				EnrollmentStatus.WAITING, Limit.of(1))).willReturn(List.of(b));

		int promoted = promoter.fillVacancies(session);

		assertThat(promoted).isEqualTo(2);
		assertThat(a.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(b.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(x.getStatus()).isEqualTo(EnrollmentStatus.CANCELLED);
		assertThat(session.getConfirmedCount()).isEqualTo(4);
		verify(enrollmentRepository, times(2)).findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(eq(SESSION_ID),
				eq(EnrollmentStatus.WAITING), any(Limit.class));
		verify(enrollmentRepository).findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(SESSION_ID,
				EnrollmentStatus.WAITING, Limit.of(2));
		verify(enrollmentRepository).findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(SESSION_ID,
				EnrollmentStatus.WAITING, Limit.of(1));
		verify(notificationService).record(a.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		verify(notificationService).record(b.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		verify(notificationService, times(2)).record(any(), any(), any());
		verify(notificationService, never()).record(eq(x.getEmployee()), any(), any());
	}

	@Test
	void PR5_빈자리가_없으면_조회도_알림도_하지_않는다() {
		CourseSession session = session(4, 4);

		int promoted = promoter.fillVacancies(session);

		assertThat(promoted).isZero();
		verifyNoInteractions(enrollmentRepository, notificationService);
	}

	@Test
	void PR6_저장소가_limit보다_많이_돌려주면_IllegalStateException을_던지고_초과분은_승급하지_않는다() {
		CourseSession session = session(3, 2);
		Enrollment a = waiter(session, "a@eduhub.local", true);
		Enrollment b = waiter(session, "b@eduhub.local", true);
		stubBatch(1, List.of(a, b));

		assertThatThrownBy(() -> promoter.fillVacancies(session)).isInstanceOf(IllegalStateException.class);

		// 예외 발생 시점의 상태다. 실제로는 이 예외로 트랜잭션 전체가 롤백된다
		assertThat(a.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(b.getStatus()).isEqualTo(EnrollmentStatus.WAITING);
		assertThat(session.getConfirmedCount()).isEqualTo(3);
		verify(notificationService).record(a.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		verify(notificationService, never()).record(eq(b.getEmployee()), any(), any());
	}
}
