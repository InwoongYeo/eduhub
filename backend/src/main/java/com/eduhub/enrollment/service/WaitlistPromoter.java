package com.eduhub.enrollment.service;

import java.util.List;

import com.eduhub.course.domain.CourseSession;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.notification.domain.NotificationType;
import com.eduhub.notification.service.NotificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 빈자리만큼 활성 대기자를 순서대로 확정한다 (D-46). 확정자 취소(FR-06)와 정원 증가(D-41)가 함께 쓰는 유일한 승급 경로다.
 * 호출자가 회차 행을 잠근 트랜잭션 안에서만 부른다. 이 클래스는 잠금을 직접 잡지 않으며,
 * D-35의 잠금 순서와 D-36의 "잠금 앞 일반 SELECT 금지" 전제는 호출자가 책임진다.
 * 승급 차례가 된 대기자가 비활성이면 그 신청을 취소하고 다음 대기자로 넘어간다. 알림은 남기지 않고 INFO 로그만 쓴다.
 */
@Component
public class WaitlistPromoter {

	private static final Logger log = LoggerFactory.getLogger(WaitlistPromoter.class);

	private final EnrollmentRepository enrollmentRepository;
	private final NotificationService notificationService;

	public WaitlistPromoter(EnrollmentRepository enrollmentRepository, NotificationService notificationService) {
		this.enrollmentRepository = enrollmentRepository;
		this.notificationService = notificationService;
	}

	/**
	 * 빈자리(정원 - 확정 인원)만큼 대기자를 {@code appliedAt, id} 순으로 확정한다.
	 *
	 * @return 확정(승급)한 인원. 비활성이라 취소한 대기자는 세지 않는다
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public int fillVacancies(CourseSession session) {
		int promoted = 0;
		while (true) {
			int free = session.getCapacity() - session.getConfirmedCount();
			if (free <= 0) {
				break;
			}
			List<Enrollment> batch = enrollmentRepository.findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(
					session.getId(), EnrollmentStatus.WAITING, Limit.of(free));
			if (batch.isEmpty()) {
				break;
			}
			boolean skipped = false;
			for (Enrollment waiter : batch) {
				if (!waiter.getEmployee().isActive()) {
					waiter.cancel();
					log.info("inactive waiter cancelled: employeeId={}, sessionId={}",
							waiter.getEmployee().getId(), session.getId());
					skipped = true;
					continue;
				}
				if (!session.reserveSeat()) {
					throw new IllegalStateException("빈자리가 있는데 자리를 확보하지 못했습니다. sessionId=" + session.getId());
				}
				waiter.promote();
				notificationService.record(waiter.getEmployee(), session, NotificationType.WAITLIST_PROMOTED);
				promoted++;
			}
			// 묶음을 모두 승급했다면 빈자리가 0이거나 대기자가 free보다 적었다는 뜻이다
			if (!skipped) {
				break;
			}
		}
		return promoted;
	}
}
