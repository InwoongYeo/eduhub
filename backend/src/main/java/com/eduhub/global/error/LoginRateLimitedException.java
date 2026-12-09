package com.eduhub.global.error;

/**
 * 로그인 시도 제한에 걸렸을 때 던진다 (A003). GlobalExceptionHandler가 Retry-After 헤더(초)를 붙인다.
 */
public class LoginRateLimitedException extends BusinessException {

	private final long retryAfterSeconds;

	public LoginRateLimitedException(long retryAfterSeconds) {
		super(ErrorCode.TOO_MANY_LOGIN_ATTEMPTS);
		this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
	}

	public long getRetryAfterSeconds() {
		return retryAfterSeconds;
	}
}
