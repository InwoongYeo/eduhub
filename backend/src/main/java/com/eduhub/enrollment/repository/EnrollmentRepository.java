package com.eduhub.enrollment.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EnrollmentRepository extends JpaRepository<Enrollment, Long> {

	/** (회차, 임직원) 쌍의 신청 이력을 조회한다. 쌍은 유일하다. */
	Optional<Enrollment> findBySessionIdAndEmployeeId(Long sessionId, Long employeeId);

	/** 회차의 특정 상태 신청 수. */
	long countBySessionIdAndStatus(Long sessionId, EnrollmentStatus status);

	/**
	 * 정원 증가 승급 대상 (D-41): 같은 회차 대기자 중 appliedAt, id 오름차순 앞에서 {@code limit}명.
	 * 대기 순번(D-36)과 같은 정렬이다.
	 */
	@EntityGraph(attributePaths = "employee")
	List<Enrollment> findBySessionIdAndStatusOrderByAppliedAtAscIdAsc(Long sessionId, EnrollmentStatus status,
			Limit limit);

	/** 같은 회차에서 나보다 앞선 대기자 수 (appliedAt, id 순). waitingNo = 이 값 + 1 (FR-05) */
	@Query("""
			select count(e) from Enrollment e
			where e.session.id = :sessionId
			  and e.status = com.eduhub.enrollment.domain.EnrollmentStatus.WAITING
			  and (e.appliedAt < :appliedAt or (e.appliedAt = :appliedAt and e.id < :id))""")
	long countWaitingAhead(@Param("sessionId") Long sessionId, @Param("appliedAt") Instant appliedAt,
			@Param("id") Long id);

	/**
	 * 임직원의 신청 내역 (FR-07). SQL 1개로 과정·회차를 조인하고 대기 순번을 상관 서브쿼리로 계산한다.
	 * 정렬은 신청 시각 내림차순, 같으면 id 내림차순. {@code status}가 null이면 전체.
	 * 대기 순번 비교식은 {@link #countWaitingAhead}와 같아야 한다(D-36). 한쪽을 바꾸면 다른 쪽도 함께 바꾼다.
	 */
	@Query("""
			select new com.eduhub.enrollment.repository.MyEnrollmentRow(
			         e.id, s.id, c.title, s.startsAt, s.location, e.status, e.appliedAt,
			         case when e.status = com.eduhub.enrollment.domain.EnrollmentStatus.WAITING then
			           (select count(w) + 1 from Enrollment w
			             where w.session = s
			               and w.status = com.eduhub.enrollment.domain.EnrollmentStatus.WAITING
			               and (w.appliedAt < e.appliedAt or (w.appliedAt = e.appliedAt and w.id < e.id)))
			         end)
			from Enrollment e join e.session s join s.course c
			where e.employee.id = :employeeId
			  and (:status is null or e.status = :status)
			order by e.appliedAt desc, e.id desc""")
	List<MyEnrollmentRow> findMyEnrollments(@Param("employeeId") Long employeeId,
			@Param("status") EnrollmentStatus status);

	/**
	 * 회차 명단 (FR-08). CONFIRMED·COMPLETED·WAITING 행만, SQL 1개로 사용자 정보와 대기 순번을 함께 읽는다.
	 * 정렬은 신청 시각 오름차순, 같으면 id 오름차순.
	 * 대기 순번 비교식은 {@link #countWaitingAhead}·{@link #findMyEnrollments}와 같아야 한다(D-36).
	 * 바꾸면 셋을 함께 바꾼다.
	 */
	@Query("""
			select new com.eduhub.enrollment.repository.RosterRow(
			         e.id, u.id, u.name, u.email, e.status, e.appliedAt,
			         case when e.status = com.eduhub.enrollment.domain.EnrollmentStatus.WAITING then
			           (select count(w) + 1 from Enrollment w
			             where w.session = e.session
			               and w.status = com.eduhub.enrollment.domain.EnrollmentStatus.WAITING
			               and (w.appliedAt < e.appliedAt or (w.appliedAt = e.appliedAt and w.id < e.id)))
			         end)
			from Enrollment e join e.employee u
			where e.session.id = :sessionId
			  and e.status in (com.eduhub.enrollment.domain.EnrollmentStatus.CONFIRMED,
			                   com.eduhub.enrollment.domain.EnrollmentStatus.COMPLETED,
			                   com.eduhub.enrollment.domain.EnrollmentStatus.WAITING)
			order by e.appliedAt asc, e.id asc""")
	List<RosterRow> findRoster(@Param("sessionId") Long sessionId);

	/** 임직원의 해당 상태 신청이 있는 회차 ID (오름차순, 중복 없음). 비활성화 정리 후보 조회 (D-68). */
	@Query("select distinct e.session.id from Enrollment e where e.employee.id = :employeeId "
			+ "and e.status in :statuses order by e.session.id")
	List<Long> findSessionIdsByEmployeeIdAndStatusIn(@Param("employeeId") Long employeeId,
			@Param("statuses") Collection<EnrollmentStatus> statuses);

	/** 회차에서 주어진 임직원들의 신청을 한 번에 조회한다 (FR-08). 잠금 없음: 회차 잠금은 호출하는 서비스가 먼저 잡는다. */
	List<Enrollment> findBySessionIdAndEmployeeIdIn(Long sessionId, Collection<Long> employeeIds);
}
