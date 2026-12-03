package com.eduhub.global.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.StringUtils;

/**
 * Authorization 헤더가 있으면 헤더에서, 없으면 EDUHUB_AT 쿠키에서 토큰을 읽는다 (D-49).
 * 헤더 형식이 잘못되면 기본 리졸버의 예외를 그대로 던진다(쿠키로 넘어가지 않음).
 * 공개 경로에서는 쿠키를 읽지 않는다. 만료·위조된 쿠키가 공개 경로를 401로 막지 않게 하기 위함이다.
 * 같은 이름 쿠키가 여럿이면 비어 있지 않은 첫 값을 쓴다.
 */
public class HeaderOrCookieBearerTokenResolver implements BearerTokenResolver {

	private final BearerTokenResolver headerResolver = new DefaultBearerTokenResolver();

	private final RequestMatcher publicPaths;

	public HeaderOrCookieBearerTokenResolver(RequestMatcher publicPaths) {
		this.publicPaths = publicPaths;
	}

	@Override
	public String resolve(HttpServletRequest request) {
		if (!hasBearerHeader(request)) {
			return fromCookie(request);
		}
		return headerResolver.resolve(request);
	}

	/**
	 * Bearer 스킴 헤더가 있는가. DefaultBearerTokenResolver와 같은 기준(대소문자 무시 "bearer"로 시작)이며,
	 * 리졸버(쿠키로 넘어갈지)와 CookieAuthCsrfMatcher(CSRF를 면제할지)가 함께 쓴다.
	 */
	public static boolean hasBearerHeader(HttpServletRequest request) {
		return StringUtils.startsWithIgnoreCase(request.getHeader("Authorization"), "bearer");
	}

	private String fromCookie(HttpServletRequest request) {
		Cookie[] cookies = request.getCookies();
		if (cookies == null || publicPaths.matches(request)) {
			return null;
		}
		for (Cookie cookie : cookies) {
			if (AuthCookies.ACCESS_TOKEN.equals(cookie.getName()) && StringUtils.hasText(cookie.getValue())) {
				return cookie.getValue();
			}
		}
		return null;
	}
}
