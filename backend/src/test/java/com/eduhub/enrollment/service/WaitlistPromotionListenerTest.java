package com.eduhub.enrollment.service;

import static org.assertj.core.api.Assertions.assertThat;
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
import java.util.List;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.domain.SessionUpdatedEvent;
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
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class WaitlistPromotionListenerTest {

	private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 10, 0);
	private static final Long SESSION_ID = 1L;

	@Mock
	EnrollmentRepository enrollmentRepository;

	@Mock
	NotificationService notificationService;

	WaitlistPromotionListener listener;

	private final LocalDateTime startsAt = LocalDateTime.of(2099, 12, 1, 9, 0);

	@BeforeEach
	void setUp() {
		Clock clock = Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
		listener = new WaitlistPromotionListener(new WaitlistPromoter(enrollmentRepository, notificationService), clock);
	}

	private CourseSession session(LocalDateTime start, int capacity, int confirmed) {
		CourseSession session = CourseSession.create(Course.create("자바 기초", "입문", "개발"), 1,
				start, start.plusHours(8), "본사", capacity);
		ReflectionTestUtils.setField(session, "id", SESSION_ID);
		ReflectionTestUtils.setField(session, "confirmedCount", confirmed);
		return session;
	}

	private Enrollment waiter(CourseSession session, String email) {
		return Enrollment.create(User.create(email, "encoded", "임직원", Role.EMPLOYEE), session,
				EnrollmentStatus.WAITING);
	}

	@Test
	void 정원_4_확정_2_대기_3이면_앞_2명만_확정하고_알림_2건을_기록한다() {
		CourseSession session = session(startsAt, 4, 2);
		Enrollment w1 = waiter(session, "w1@eduhub.local");
		Enrollment w2 = waiter(session, "w2@eduhub.local");
		Enrollment w3 = waiter(session, "w3@eduhub.local");
		// 저장소가 Limit만큼만 돌려주는 것을 흉내 낸다
		given(enrollmentRepository.findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(SESSION_ID,
				EnrollmentStatus.WAITING, Limit.of(2))).willReturn(List.of(w1, w2));

		listener.onSessionUpdated(new SessionUpdatedEvent(session));

		assertThat(w1.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(w2.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(w3.getStatus()).isEqualTo(EnrollmentStatus.WAITING);
		assertThat(session.getConfirmedCount()).isEqualTo(4);
		InOrder order = inOrder(notificationService);
		order.verify(notificationService).record(w1.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		order.verify(notificationService).record(w2.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		verify(notificationService, never()).record(eq(w3.getEmployee()), any(), any());
		verify(notificationService, org.mockito.Mockito.times(2)).record(any(), any(), any());
	}

	@Test
	void 정원_5_확정_2_대기_1이면_1명을_확정하고_빈자리는_남는다() {
		CourseSession session = session(startsAt, 5, 2);
		Enrollment w1 = waiter(session, "w1@eduhub.local");
		given(enrollmentRepository.findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(SESSION_ID,
				EnrollmentStatus.WAITING, Limit.of(3))).willReturn(List.of(w1));

		listener.onSessionUpdated(new SessionUpdatedEvent(session));

		assertThat(w1.getStatus()).isEqualTo(EnrollmentStatus.CONFIRMED);
		assertThat(session.getConfirmedCount()).isEqualTo(3);
		verify(notificationService).record(w1.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		verify(notificationService, org.mockito.Mockito.times(1)).record(any(), any(), any());
	}

	@Test
	void 빈자리가_없으면_조회도_알림도_하지_않는다() {
		CourseSession session = session(startsAt, 4, 4);

		listener.onSessionUpdated(new SessionUpdatedEvent(session));

		verifyNoInteractions(enrollmentRepository, notificationService);
		assertThat(session.getConfirmedCount()).isEqualTo(4);
	}

	@Test
	void 시작_시각이_정각_현재이면_승급하지_않는다() {
		CourseSession session = session(NOW, 4, 2);

		listener.onSessionUpdated(new SessionUpdatedEvent(session));

		verifyNoInteractions(enrollmentRepository, notificationService);
		assertThat(session.getConfirmedCount()).isEqualTo(2);
	}

	@Test
	void 시작_시각이_지난_회차는_승급하지_않는다() {
		CourseSession session = session(NOW.minusMinutes(1), 4, 2);

		listener.onSessionUpdated(new SessionUpdatedEvent(session));

		verifyNoInteractions(enrollmentRepository, notificationService);
		assertThat(session.getConfirmedCount()).isEqualTo(2);
	}

	@Test
	void 종료된_회차는_승급하지_않는다() {
		CourseSession session = session(startsAt, 4, 2);
		session.close();

		listener.onSessionUpdated(new SessionUpdatedEvent(session));

		verifyNoInteractions(enrollmentRepository, notificationService);
	}

	@Test
	void 조회에_넘기는_Limit은_빈자리_수와_같다() {
		CourseSession session = session(startsAt, 10, 3);
		given(enrollmentRepository.findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(eq(SESSION_ID),
				eq(EnrollmentStatus.WAITING), any(Limit.class))).willReturn(List.of());
		ArgumentCaptor<Limit> limit = ArgumentCaptor.forClass(Limit.class);

		listener.onSessionUpdated(new SessionUpdatedEvent(session));

		verify(enrollmentRepository).findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(eq(SESSION_ID),
				eq(EnrollmentStatus.WAITING), limit.capture());
		assertThat(limit.getValue().max()).isEqualTo(7);
		verifyNoInteractions(notificationService);
	}
}
