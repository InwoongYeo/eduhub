package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.mock.web.MockHttpServletRequest;

class CookieAuthCsrfMatcherTest {

	private final CookieAuthCsrfMatcher matcher = new CookieAuthCsrfMatcher();

	private static MockHttpServletRequest post(String authorization, boolean withCookie) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/x");
		if (authorization != null) {
			request.addHeader("Authorization", authorization);
		}
		if (withCookie) {
			request.setCookies(new Cookie(AuthCookies.ACCESS_TOKEN, "t"));
		}
		return request;
	}

	@Test
	void Bearer_헤더는_CSRF_대상이_아니다() {
		assertThat(matcher.matches(post("Bearer abc", true))).isFalse();
		assertThat(matcher.matches(post("bEaReR abc", true))).isFalse();
	}

	@Test
	void Basic_헤더와_쿠키면_CSRF_대상이다() {
		assertThat(matcher.matches(post("Basic xxx", true))).isTrue();
	}

	@Test
	void 빈_Authorization_헤더와_쿠키면_CSRF_대상이다() {
		assertThat(matcher.matches(post("", true))).isTrue();
	}

	@Test
	void 헤더_없이_쿠키만_있으면_CSRF_대상이다() {
		assertThat(matcher.matches(post(null, true))).isTrue();
	}

	@Test
	void 쿠키가_없으면_CSRF_대상이_아니다() {
		assertThat(matcher.matches(post(null, false))).isFalse();
		assertThat(matcher.matches(post("Basic xxx", false))).isFalse();
	}

	@Test
	void 안전한_메서드는_CSRF_대상이_아니다() {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/x");
		request.setCookies(new Cookie(AuthCookies.ACCESS_TOKEN, "t"));

		assertThat(matcher.matches(request)).isFalse();
	}

	@Test
	void cookieSecure는_속성이_없으면_true로_바인딩된다() {
		AuthCookieProperties bound = new Binder(new MapConfigurationPropertySource(java.util.Map.of()))
				.bindOrCreate("eduhub.auth", AuthCookieProperties.class);

		assertThat(bound.cookieSecure()).isTrue();
	}
}
