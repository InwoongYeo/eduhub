package com.eduhub.global.security;

import java.time.Duration;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * 액세스 토큰 쿠키의 이름과 속성을 만드는 한 곳 (D-49).
 */
@Component
public class AuthCookies {

	public static final String ACCESS_TOKEN = "EDUHUB_AT";

	/** CSRF 토큰 쿠키 이름. SecurityConfig의 CookieCsrfTokenRepository도 이 상수를 쓴다. */
	public static final String XSRF_TOKEN = "XSRF-TOKEN";

	private final AuthCookieProperties properties;

	public AuthCookies(AuthCookieProperties properties) {
		this.properties = properties;
	}

	public ResponseCookie accessToken(String jwt, Duration maxAge) {
		return build(jwt, maxAge);
	}

	public ResponseCookie clearAccessToken() {
		return build("", Duration.ZERO);
	}

	/** XSRF-TOKEN 삭제 쿠키. CookieCsrfTokenRepository가 내리는 쿠키와 같은 이름·경로·속성이어야 지워진다. */
	public ResponseCookie clearXsrfToken() {
		return ResponseCookie.from(XSRF_TOKEN, "")
				.httpOnly(false)
				.secure(properties.cookieSecure())
				.sameSite("Strict")
				.path("/")
				.maxAge(Duration.ZERO)
				.build();
	}

	private ResponseCookie build(String value, Duration maxAge) {
		return ResponseCookie.from(ACCESS_TOKEN, value)
				.httpOnly(true)
				.secure(properties.cookieSecure())
				.sameSite("Strict")
				.path("/api")
				.maxAge(maxAge)
				.build();
	}
}
