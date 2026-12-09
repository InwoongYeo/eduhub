package com.eduhub.enrollment.service;

import java.util.List;

import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.dto.DeactivationResponse;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 사용자 비활성화 조정자 (D-68). 클래스·메서드에 {@code @Transactional}을 두지 않는다: 사용자 비활성화를 먼저
 * 커밋하고 회차마다 별도 트랜잭션(REQUIRES_NEW)으로 정리해야 하기 때문이다. 한 트랜잭션이 되면 FOR SHARE 경쟁
 * 처리와 부분 실패 재시도가 깨진다. 트랜잭션은 반드시 다른 빈 {@link DeactivationSteps}를 거쳐 건다.
 */
@Service
public class EmployeeDeactivationService {

	private static final Logger log = LoggerFactory.getLogger(EmployeeDeactivationService.class);

	private final DeactivationSteps steps;
	private final EnrollmentRepository enrollmentRepository;

	public EmployeeDeactivationService(DeactivationSteps steps, EnrollmentRepository enrollmentRepository) {
		this.steps = steps;
		this.enrollmentRepository = enrollmentRepository;
	}

	public DeactivationResponse deactivate(Long adminId, Long userId) {
		// 바깥 트랜잭션 안에서 부르면 markInactive가 합류해 커밋되지 않은 채 정리가 돌고 사용자 행 잠금도 길어진다.
		// 인사 연동 등에서 부를 때도 트랜잭션 밖에서 부른다 (최종 검토 참고 3)
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("EmployeeDeactivationService.deactivate는 트랜잭션 밖에서 호출해야 한다");
		}
		steps.markInactive(adminId, userId);
		List<Long> sessionIds = enrollmentRepository.findSessionIdsByEmployeeIdAndStatusIn(userId,
				List.of(EnrollmentStatus.CONFIRMED, EnrollmentStatus.WAITING));
		int cancelledConfirmed = 0;
		int cancelledWaiting = 0;
		int kept = 0;
		for (Long sessionId : sessionIds) {
			SessionCleanup result = steps.cleanUpSession(sessionId, userId);
			switch (result) {
				case CANCELLED_CONFIRMED -> cancelledConfirmed++;
				case CANCELLED_WAITING -> cancelledWaiting++;
				case KEPT -> kept++;
				case NONE -> {
				}
			}
		}
		log.info("user deactivated: userId={}, cancelledConfirmed={}, cancelledWaiting={}, keptStarted={}", userId,
				cancelledConfirmed, cancelledWaiting, kept);
		return new DeactivationResponse(userId, false, cancelledConfirmed, cancelledWaiting, kept);
	}
}
