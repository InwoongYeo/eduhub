package com.eduhub.user.service;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 로그인 시도 제한 설정. 이메일별·주소별 실패 한도, 실패를 세는 창(잠금 시간과 같다), 기록 키 최대 개수.
 * 잘못된 값(0 이하)은 시작할 때 거부한다.
 */
@ConfigurationProperties("eduhub.auth.login-limit")
public record LoginLimitProperties(
		@DefaultValue("5") int emailMaxFailures,
		@DefaultValue("30") int ipMaxFailures,
		@DefaultValue("15m") Duration window,
		@DefaultValue("10000") int maxKeys) {

	public LoginLimitProperties {
		if (emailMaxFailures < 1) {
			throw new IllegalArgumentException("eduhub.auth.login-limit.email-max-failures는 1 이상이어야 합니다.");
		}
		if (ipMaxFailures < 1) {
			throw new IllegalArgumentException("eduhub.auth.login-limit.ip-max-failures는 1 이상이어야 합니다.");
		}
		if (window == null || window.isZero() || window.isNegative()) {
			throw new IllegalArgumentException("eduhub.auth.login-limit.window는 0보다 커야 합니다.");
		}
		if (maxKeys < 1) {
			throw new IllegalArgumentException("eduhub.auth.login-limit.max-keys는 1 이상이어야 합니다.");
		}
	}
}
