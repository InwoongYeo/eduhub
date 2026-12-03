package com.eduhub.global.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 인증 쿠키 설정 (D-49). cookieSecure는 쿠키의 Secure 속성이며 기본 true, http 개발 서버(local, dev)만 false.
 */
@ConfigurationProperties("eduhub.auth")
public record AuthCookieProperties(@DefaultValue("true") boolean cookieSecure) {
}
