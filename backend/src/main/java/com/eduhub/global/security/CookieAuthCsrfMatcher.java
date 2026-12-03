package com.eduhub.global.security;

import java.util.Set;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * CSRF 검사가 필요한 요청: 안전하지 않은 메서드이고, Bearer 헤더 없이 토큰 쿠키(EDUHUB_AT)로 인증하려는 요청 (D-49).
 * Bearer 헤더로 보내는 요청은 브라우저가 자동으로 붙이지 않으므로 검사하지 않는다.
 * Authorization 헤더가 "있기만 하면" 면제하지 않는 이유: 사내 Basic/Negotiate 프록시가 모든 요청에 Authorization을
 * 자동으로 붙이는 환경에서도 리졸버는 쿠키로 인증하므로, Bearer가 아닌 헤더는 CSRF 우회 수단이 되면 안 된다.
 * 리졸버를 "헤더가 있으면 쿠키 금지"로 바꾸지 않은 것도 그 환경에서 쿠키 로그인이 되게 하기 위해서다.
 */
public class CookieAuthCsrfMatcher implements RequestMatcher {

	private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

	@Override
	public boolean matches(HttpServletRequest request) {
		if (SAFE_METHODS.contains(request.getMethod())) {
			return false;
		}
		if (HeaderOrCookieBearerTokenResolver.hasBearerHeader(request)) {
			return false;
		}
		Cookie[] cookies = request.getCookies();
		if (cookies == null) {
			return false;
		}
		for (Cookie cookie : cookies) {
			if (AuthCookies.ACCESS_TOKEN.equals(cookie.getName())) {
				return true;
			}
		}
		return false;
	}
}
