package com.eduhub.enrollment.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.domain.SessionStatus;
import com.eduhub.course.domain.SessionUpdatedEvent;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.notification.domain.NotificationType;
import com.eduhub.notification.service.NotificationService;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회차 수정 뒤 빈자리만큼 대기자를 승급한다 (D-41). 회차 수정({@code CourseAdminService.updateSession})이
 * 발행한 이벤트를 같은 스레드·같은 트랜잭션에서 받아 회차 행 잠금을 그대로 공유한다.
 * {@code @TransactionalEventListener}(커밋 뒤)와 {@code @Async}는 쓰지 않는다. 잠금을 놓은 뒤 승급하면 정합성이 깨진다.
 * 트랜잭션 밖에서 발행되면 즉시 실패하도록 MANDATORY로 둔다.
 */
@Component
public class WaitlistPromotionListener {

	private final EnrollmentRepository enrollmentRepository;
	private final NotificationService notificationService;
	private final Clock clock;

	public WaitlistPromotionListener(EnrollmentRepository enrollmentRepository,
			NotificationService notificationService, Clock clock) {
		this.enrollmentRepository = enrollmentRepository;
		this.notificationService = notificationService;
		this.clock = clock;
	}

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void onSessionUpdated(SessionUpdatedEvent event) {
		CourseSession session = event.session();
		if (session.getStatus() != SessionStatus.OPEN) {
			return;
		}
		// 시작한 회차는 승급하지 않는다 (D-02, Q3). D-45로 시작한 회차의 수정은 C007로 막혀 이벤트가 오지 않으므로
		// 회차 수정 외의 경로가 이벤트를 발행할 때를 대비한 방어선이다.
		if (!LocalDateTime.now(clock).isBefore(session.getStartsAt())) {
			return;
		}
		int free = session.getRemainingSeats();
		if (free <= 0) {
			return;
		}
		List<Enrollment> waiters = enrollmentRepository.findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(
				session.getId(), EnrollmentStatus.WAITING, Limit.of(free));
		for (Enrollment waiter : waiters) {
			if (!session.reserveSeat()) {
				throw new IllegalStateException("빈자리가 있는데 자리를 확보하지 못했습니다. sessionId=" + session.getId());
			}
			waiter.promote();
			notificationService.record(waiter.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
		}
	}
}
