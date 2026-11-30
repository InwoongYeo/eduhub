package com.eduhub.enrollment.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.CompletionFailureReason;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.dto.CompletionFailure;
import com.eduhub.enrollment.dto.CompletionResponse;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자의 일괄 수료 처리 (FR-08). 회차 행을 비관적 락으로 먼저 잠가 같은 사람을 동시에 처리해도
 * 한쪽만 성공으로 보고되게 한다 (설계 Q5). 수량(confirmedCount)은 바꾸지 않는다 (Q4).
 */
@Service
@Transactional(readOnly = true)
public class CompletionService {

	private static final Logger log = LoggerFactory.getLogger(CompletionService.class);

	private final CourseSessionRepository courseSessionRepository;
	private final EnrollmentRepository enrollmentRepository;
	private final Clock clock;

	public CompletionService(CourseSessionRepository courseSessionRepository,
			EnrollmentRepository enrollmentRepository, Clock clock) {
		this.courseSessionRepository = courseSessionRepository;
		this.enrollmentRepository = enrollmentRepository;
		this.clock = clock;
	}

	/**
	 * 사원별로 수료 처리하고 결과를 요청 순서(중복 제거 후)로 돌려준다.
	 * 첫 쿼리는 회차 잠금이어야 한다. 잠금 전에 일반 SELECT를 하면 스냅숏 전제가 깨진다 (D-36).
	 */
	@Transactional
	public CompletionResponse complete(Long sessionId, List<Long> employeeIds) {
		// DB를 읽지 않는 입력 검사라서 잠금보다 앞에 둬도 D-36(잠금 전 SELECT 금지)에 어긋나지 않는다.
		// 컨트롤러의 Bean Validation을 거치지 않는 호출에서 NPE(500)가 나지 않게 하는 방어다.
		if (employeeIds == null || employeeIds.isEmpty()) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		CourseSession session = courseSessionRepository.findByIdForUpdate(sessionId)
				.orElseThrow(() -> new BusinessException(ErrorCode.SESSION_NOT_FOUND));
		session.checkCompletable(LocalDateTime.now(clock));

		Set<Long> ids = new LinkedHashSet<>(employeeIds);
		Map<Long, Enrollment> byEmployee = enrollmentRepository.findBySessionIdAndEmployeeIdIn(sessionId, ids).stream()
				.collect(Collectors.toMap(e -> e.getEmployee().getId(), Function.identity()));

		List<Long> completed = new ArrayList<>();
		List<CompletionFailure> failed = new ArrayList<>();
		for (Long employeeId : ids) {
			Enrollment enrollment = byEmployee.get(employeeId);
			Optional<CompletionFailureReason> failure = enrollment == null
					? Optional.of(CompletionFailureReason.NOT_ENROLLED)
					: enrollment.complete();
			failure.ifPresentOrElse(
					reason -> failed.add(new CompletionFailure(employeeId, reason)),
					() -> completed.add(employeeId));
		}

		log.info("수료 처리: sessionId={}, completed={}, failed={}", sessionId, completed.size(), failed.size());
		return new CompletionResponse(completed, failed);
	}
}
