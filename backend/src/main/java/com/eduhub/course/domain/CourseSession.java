package com.eduhub.course.domain;

import java.time.LocalDateTime;

import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 교육과정의 회차. 수강 신청 단위다 (D-17). 회차 번호는 과정 안에서 유일하다.
 * 확정 인원은 confirmedCount에 두어 남은 자리를 추가 조회 없이 계산한다 (D-21).
 */
@Entity
@Table(name = "course_session",
		uniqueConstraints = @UniqueConstraint(name = "uk_course_session_no", columnNames = {"course_id", "session_no"}))
public class CourseSession {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "course_id", nullable = false)
	private Course course;

	@Column(name = "session_no", nullable = false)
	private int sessionNo;

	@Column(nullable = false)
	private LocalDateTime startsAt;

	@Column(nullable = false)
	private LocalDateTime endsAt;

	@Column(nullable = false, length = 100)
	private String location;

	@Column(nullable = false)
	private int capacity;

	@Column(nullable = false)
	private int confirmedCount;

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.VARCHAR)
	@Column(nullable = false, length = 20)
	private SessionStatus status;

	protected CourseSession() {
	}

	private CourseSession(Course course, int sessionNo, LocalDateTime startsAt, LocalDateTime endsAt,
			String location, int capacity) {
		validateTime(startsAt, endsAt);
		this.course = course;
		this.sessionNo = sessionNo;
		this.startsAt = startsAt;
		this.endsAt = endsAt;
		this.location = location;
		this.capacity = capacity;
		this.confirmedCount = 0;
		this.status = SessionStatus.OPEN;
	}

	/**
	 * 회차를 만든다. 시작 시각이 현재 이후인지는 검사하지 않는다: 테스트·초기 데이터가 과거 회차를 만들어야 한다.
	 * 시각 검사는 서비스가 {@link #validateFutureStart}로 한다 (D-45).
	 */
	public static CourseSession create(Course course, int sessionNo, LocalDateTime startsAt, LocalDateTime endsAt,
			String location, int capacity) {
		course.checkOpen();
		return new CourseSession(course, sessionNo, startsAt, endsAt, location, capacity);
	}

	/**
	 * 회차를 수정한다 (D-45). 시작한 회차(저장된 startsAt이 now 이전이거나 같음)는 수정할 수 없다.
	 * 판정 순서: 종료(C004) → 시작 이후(C007) → 시각 순서(C006) → 시작 시각이 과거(C008) → 정원 < 확정 인원(C005).
	 */
	public void update(LocalDateTime startsAt, LocalDateTime endsAt, String location, int capacity,
			LocalDateTime now) {
		checkOpen();
		if (!now.isBefore(this.startsAt)) {
			throw new BusinessException(ErrorCode.SESSION_ALREADY_STARTED);
		}
		validateTime(startsAt, endsAt);
		validateFutureStart(startsAt, now);
		if (capacity < confirmedCount) {
			throw new BusinessException(ErrorCode.CAPACITY_BELOW_CONFIRMED);
		}
		this.startsAt = startsAt;
		this.endsAt = endsAt;
		this.location = location;
		this.capacity = capacity;
	}

	/**
	 * 회차 시작 시각이 현재 이후인지 검사한다 (C008, D-45). 같은 시각도 거절한다. 추가·수정 요청 값 검사용.
	 */
	public static void validateFutureStart(LocalDateTime startsAt, LocalDateTime now) {
		if (!startsAt.isAfter(now)) {
			throw new BusinessException(ErrorCode.SESSION_START_IN_PAST);
		}
	}

	public void close() {
		this.status = SessionStatus.CLOSED;
	}

	/**
	 * 수강 신청이 가능한지 검사한다 (D-30). 종료된 회차(E002)를 먼저, 시작 시각 이후(E003)를 다음에 판정한다.
	 */
	public void checkEnrollable(LocalDateTime now) {
		if (status == SessionStatus.CLOSED) {
			throw new BusinessException(ErrorCode.SESSION_NOT_OPEN);
		}
		if (!now.isBefore(startsAt)) {
			throw new BusinessException(ErrorCode.ENROLLMENT_PERIOD_ENDED);
		}
	}

	/**
	 * 자리가 있으면 확정 인원을 1 늘리고 true, 정원이 차면 false를 반환한다 (NFR-01).
	 * 회차 행 잠금(findByIdForUpdate) 안에서만 호출해야 한다.
	 */
	public boolean reserveSeat() {
		if (confirmedCount < capacity) {
			confirmedCount++;
			return true;
		}
		return false;
	}

	/**
	 * 취소가 가능한지 검사한다 (FR-06, D-02). 종료된 회차이거나 시작 시각 이후면 E006이다.
	 */
	public void checkCancellable(LocalDateTime now) {
		if (status == SessionStatus.CLOSED || !now.isBefore(startsAt)) {
			throw new BusinessException(ErrorCode.CANCEL_PERIOD_ENDED);
		}
	}

	/**
	 * 수료 처리가 가능한지 검사한다 (FR-08). 시작 시각 전이면 E007이다.
	 * 종료(CLOSED)된 회차는 검사하지 않는다: 회차 종료는 운영을 마친 뒤의 정리이고,
	 * D-03의 수정 불가는 회차 자체(일정·정원)에 대한 것이지 신청 상태 변경이 아니다 (설계 Q3).
	 */
	public void checkCompletable(LocalDateTime now) {
		if (now.isBefore(startsAt)) {
			throw new BusinessException(ErrorCode.COMPLETION_BEFORE_START);
		}
	}

	/**
	 * 확정 인원을 1 줄인다 (FR-06). 0이면 서비스의 버그다.
	 * 회차 행 잠금(findByIdForUpdate) 안에서만 호출해야 한다.
	 */
	public void releaseSeat() {
		if (confirmedCount <= 0) {
			throw new IllegalStateException("확정 인원이 0인 회차의 자리를 반환할 수 없습니다.");
		}
		confirmedCount--;
	}

	public int getRemainingSeats() {
		return capacity - confirmedCount;
	}

	private void checkOpen() {
		if (status == SessionStatus.CLOSED) {
			throw new BusinessException(ErrorCode.SESSION_CLOSED);
		}
	}

	private static void validateTime(LocalDateTime startsAt, LocalDateTime endsAt) {
		if (!endsAt.isAfter(startsAt)) {
			throw new BusinessException(ErrorCode.INVALID_SESSION_TIME);
		}
	}

	public Long getId() {
		return id;
	}

	public Course getCourse() {
		return course;
	}

	public int getSessionNo() {
		return sessionNo;
	}

	public LocalDateTime getStartsAt() {
		return startsAt;
	}

	public LocalDateTime getEndsAt() {
		return endsAt;
	}

	public String getLocation() {
		return location;
	}

	public int getCapacity() {
		return capacity;
	}

	public int getConfirmedCount() {
		return confirmedCount;
	}

	public SessionStatus getStatus() {
		return status;
	}
}
