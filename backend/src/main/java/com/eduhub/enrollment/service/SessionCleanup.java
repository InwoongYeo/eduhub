package com.eduhub.enrollment.service;

/** 비활성화 때 회차 하나의 정리 결과 (D-68). */
public enum SessionCleanup {
	/** 열린 신청이 없거나 이미 취소·수료됨. */
	NONE,
	/** 시작했거나 종료된 회차라 건드리지 않음. */
	KEPT,
	CANCELLED_CONFIRMED,
	CANCELLED_WAITING
}
