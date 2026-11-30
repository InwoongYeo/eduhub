package com.eduhub.enrollment.domain;

/**
 * 수료 처리에서 한 사람이 처리되지 않은 사유 (FR-08).
 */
public enum CompletionFailureReason {

	/** 이 회차에 신청이 없음(없는 사원 ID, 다른 회차만 신청한 사원 포함). */
	NOT_ENROLLED,

	/** 대기 중인 신청. */
	WAITING,

	/** 취소한 신청. */
	CANCELLED,

	/** 이미 수료한 신청. */
	ALREADY_COMPLETED
}
