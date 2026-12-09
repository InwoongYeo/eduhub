package com.eduhub.enrollment.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.domain.SessionStatus;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 비활성화의 트랜잭션 단위 (D-68). {@link EmployeeDeactivationService}가 다른 빈으로서 호출해야
 * 프록시를 거쳐 각 메서드가 자기 트랜잭션으로 실행된다. 자기 호출하지 않는다.
 */
@Component
public class DeactivationSteps {

	private final UserRepository userRepository;
	private final CourseSessionRepository courseSessionRepository;
	private final EnrollmentRepository enrollmentRepository;
	private final WaitlistPromoter waitlistPromoter;
	private final Clock clock;

	public DeactivationSteps(UserRepository userRepository, CourseSessionRepository courseSessionRepository,
			EnrollmentRepository enrollmentRepository, WaitlistPromoter waitlistPromoter, Clock clock) {
		this.userRepository = userRepository;
		this.courseSessionRepository = courseSessionRepository;
		this.enrollmentRepository = enrollmentRepository;
		this.waitlistPromoter = waitlistPromoter;
		this.clock = clock;
	}

	/**
	 * 사용자 행을 잠그고 비활성으로 바꿔 커밋한다. 자기 자신이면 U002, 대상이 없으면 U001.
	 * 요청자와 대상 두 행을 id 오름차순으로 잠근 뒤 요청자가 아직 활성 ADMIN인지 다시 본다(아니면 403 G003).
	 * 두 관리자가 동시에 서로를 비활성화해도 한쪽만 성공해 활성 관리자가 0명이 되지 않는다 (D-68, 최종 검토 참고 1).
	 * 잠금 순서가 항상 id 오름차순이라 교착하지 않는다.
	 */
	@Transactional
	public void markInactive(Long adminId, Long userId) {
		if (adminId.equals(userId)) {
			throw new BusinessException(ErrorCode.SELF_DEACTIVATION);
		}
		Optional<User> first = userRepository.findByIdForUpdate(Math.min(adminId, userId));
		Optional<User> second = userRepository.findByIdForUpdate(Math.max(adminId, userId));
		Optional<User> admin = adminId < userId ? first : second;
		Optional<User> target = adminId < userId ? second : first;
		if (admin.filter(User::isActive).filter(u -> u.getRole() == Role.ADMIN).isEmpty()) {
			throw new BusinessException(ErrorCode.FORBIDDEN);
		}
		target.orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND)).deactivate();
	}

	/**
	 * 회차 하나의 열린 신청을 정리한다. 첫 쿼리는 반드시 회차 잠금(findByIdForUpdate)이다.
	 * 그 앞에 일반 SELECT를 두지 않는다 (D-36 스냅숏 전제). 취소 가능 판정은 예외를 쓰지 않고 조건을 직접 본다
	 * (예외는 트랜잭션을 롤백시킨다). fillVacancies는 MANDATORY라 이 트랜잭션 안에서 부른다.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public SessionCleanup cleanUpSession(Long sessionId, Long userId) {
		CourseSession session = courseSessionRepository.findByIdForUpdate(sessionId).orElse(null);
		if (session == null) {
			return SessionCleanup.NONE;
		}
		// 정리 도중 다른 관리자가 다시 활성화했으면 그 회차부터는 건드리지 않는다 (최종 검토 참고 2).
		// 회차 잠금 뒤의 첫 일반 읽기이므로 스냅숏은 여기서 만들어진다 (D-36)
		if (userRepository.findById(userId).map(User::isActive).orElse(false)) {
			return SessionCleanup.NONE;
		}
		Enrollment enrollment = enrollmentRepository.findBySessionIdAndEmployeeId(sessionId, userId).orElse(null);
		if (enrollment == null || (enrollment.getStatus() != EnrollmentStatus.CONFIRMED
				&& enrollment.getStatus() != EnrollmentStatus.WAITING)) {
			return SessionCleanup.NONE;
		}
		if (session.getStatus() == SessionStatus.CLOSED || !LocalDateTime.now(clock).isBefore(session.getStartsAt())) {
			return SessionCleanup.KEPT;
		}
		boolean wasConfirmed = enrollment.isConfirmed();
		enrollment.cancel();
		if (wasConfirmed) {
			session.releaseSeat();
			waitlistPromoter.fillVacancies(session);
		}
		enrollmentRepository.saveAndFlush(enrollment);
		return wasConfirmed ? SessionCleanup.CANCELLED_CONFIRMED : SessionCleanup.CANCELLED_WAITING;
	}
}
