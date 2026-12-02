package com.eduhub.enrollment.service;

import java.time.Clock;
import java.time.LocalDateTime;

import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.domain.SessionStatus;
import com.eduhub.course.domain.SessionUpdatedEvent;
import org.springframework.context.event.EventListener;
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

	private final WaitlistPromoter waitlistPromoter;
	private final Clock clock;

	public WaitlistPromotionListener(WaitlistPromoter waitlistPromoter, Clock clock) {
		this.waitlistPromoter = waitlistPromoter;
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
		waitlistPromoter.fillVacancies(session);
	}
}
