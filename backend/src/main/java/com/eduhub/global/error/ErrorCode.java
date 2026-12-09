package com.eduhub.global.error;

import org.springframework.http.HttpStatus;

/**
 * 애플리케이션 전체에서 쓰는 오류 코드. 응답 형식은 ErrorResponse.
 */
public enum ErrorCode {

	// 공통
	INVALID_INPUT(HttpStatus.BAD_REQUEST, "G001", "입력값이 올바르지 않습니다."),
	UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "G002", "로그인이 필요합니다."),
	FORBIDDEN(HttpStatus.FORBIDDEN, "G003", "접근 권한이 없습니다."),
	RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "G004", "요청한 경로를 찾을 수 없습니다."),
	METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "G005", "지원하지 않는 요청 방식입니다."),
	UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "G006", "지원하지 않는 요청 형식입니다."),
	INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "G999", "서버 오류가 발생했습니다."),

	// 인증
	LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "A001", "이메일 또는 비밀번호가 올바르지 않습니다."),
	CSRF_INVALID(HttpStatus.FORBIDDEN, "A002", "보안 토큰이 올바르지 않습니다. 다시 로그인해 주세요."),
	TOO_MANY_LOGIN_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "A003", "로그인 시도가 너무 많습니다. 잠시 뒤 다시 시도해 주세요."),

	// 교육과정·회차
	COURSE_NOT_FOUND(HttpStatus.NOT_FOUND, "C001", "교육과정을 찾을 수 없습니다."),
	SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "C002", "회차를 찾을 수 없습니다."),
	COURSE_CLOSED(HttpStatus.CONFLICT, "C003", "종료된 교육과정은 변경할 수 없습니다."),
	SESSION_CLOSED(HttpStatus.CONFLICT, "C004", "종료된 회차는 변경할 수 없습니다."),
	CAPACITY_BELOW_CONFIRMED(HttpStatus.CONFLICT, "C005", "정원은 이미 확정된 인원보다 적을 수 없습니다."),
	INVALID_SESSION_TIME(HttpStatus.BAD_REQUEST, "C006", "회차 종료 시각은 시작 시각보다 뒤여야 합니다."),
	SESSION_ALREADY_STARTED(HttpStatus.CONFLICT, "C007", "시작한 회차는 수정할 수 없습니다."),
	SESSION_START_IN_PAST(HttpStatus.BAD_REQUEST, "C008", "회차 시작 시각은 현재 이후여야 합니다."),

	// 수강 신청
	DUPLICATE_ENROLLMENT(HttpStatus.CONFLICT, "E001", "이미 신청한 회차입니다."),
	SESSION_NOT_OPEN(HttpStatus.CONFLICT, "E002", "종료된 회차에는 신청할 수 없습니다."),
	ENROLLMENT_PERIOD_ENDED(HttpStatus.CONFLICT, "E003", "신청 기간이 지난 회차입니다."),
	ENROLLMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "E004", "신청 내역이 없습니다."),
	CANCEL_NOT_ALLOWED(HttpStatus.CONFLICT, "E005", "취소할 수 없는 신청입니다."),
	CANCEL_PERIOD_ENDED(HttpStatus.CONFLICT, "E006", "취소 기간이 지난 회차입니다."),
	COMPLETION_BEFORE_START(HttpStatus.CONFLICT, "E007", "회차 시작 전에는 수료 처리할 수 없습니다."),

	// 사용자
	USER_NOT_FOUND(HttpStatus.NOT_FOUND, "U001", "사용자를 찾을 수 없습니다."),
	SELF_DEACTIVATION(HttpStatus.CONFLICT, "U002", "자기 계정은 비활성화할 수 없습니다.");

	private final HttpStatus status;
	private final String code;
	private final String message;

	ErrorCode(HttpStatus status, String code, String message) {
		this.status = status;
		this.code = code;
		this.message = message;
	}

	public HttpStatus getStatus() {
		return status;
	}

	public String getCode() {
		return code;
	}

	public String getMessage() {
		return message;
	}
}
