package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

class HeaderOrCookieBearerTokenResolverTest {

	private final HeaderOrCookieBearerTokenResolver resolver =
			new HeaderOrCookieBearerTokenResolver(PathPatternRequestMatcher.withDefaults().matcher("/public/**"));

	private static MockHttpServletRequest request(String uri) {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
		request.setServletPath(uri);
		return request;
	}

	@Test
	void 헤더만_있으면_헤더_값을_읽는다() {
		MockHttpServletRequest request = request("/api/x");
		request.addHeader("Authorization", "Bearer header-token");

		assertThat(resolver.resolve(request)).isEqualTo("header-token");
	}

	@Test
	void 쿠키만_있으면_쿠키_값을_읽는다() {
		MockHttpServletRequest request = request("/api/x");
		request.setCookies(new Cookie("EDUHUB_AT", "cookie-token"));

		assertThat(resolver.resolve(request)).isEqualTo("cookie-token");
	}

	@Test
	void 헤더와_쿠키가_모두_있으면_헤더를_우선한다() {
		MockHttpServletRequest request = request("/api/x");
		request.addHeader("Authorization", "Bearer header-token");
		request.setCookies(new Cookie("EDUHUB_AT", "cookie-token"));

		assertThat(resolver.resolve(request)).isEqualTo("header-token");
	}

	@Test
	void 헤더와_쿠키가_모두_없으면_null이다() {
		assertThat(resolver.resolve(request("/api/x"))).isNull();
	}

	@Test
	void 다른_이름의_쿠키만_있으면_null이다() {
		MockHttpServletRequest request = request("/api/x");
		request.setCookies(new Cookie("OTHER", "x"));

		assertThat(resolver.resolve(request)).isNull();
	}

	@Test
	void 쿠키_값이_비어_있으면_null이다() {
		MockHttpServletRequest request = request("/api/x");
		request.setCookies(new Cookie("EDUHUB_AT", ""));

		assertThat(resolver.resolve(request)).isNull();
	}

	@Test
	void 같은_이름_쿠키가_여럿이면_비어_있지_않은_첫_값을_쓴다() {
		MockHttpServletRequest request = request("/api/x");
		request.setCookies(new Cookie("EDUHUB_AT", ""), new Cookie("EDUHUB_AT", "first"),
				new Cookie("EDUHUB_AT", "second"));

		assertThat(resolver.resolve(request)).isEqualTo("first");
	}

	@Test
	void 공개_경로에서는_쿠키를_읽지_않는다() {
		MockHttpServletRequest request = request("/public/x");
		request.setCookies(new Cookie("EDUHUB_AT", "cookie-token"));

		assertThat(resolver.resolve(request)).isNull();
	}

	@Test
	void 공개_경로에서도_헤더는_읽는다() {
		MockHttpServletRequest request = request("/public/x");
		request.addHeader("Authorization", "Bearer header-token");
		request.setCookies(new Cookie("EDUHUB_AT", "cookie-token"));

		assertThat(resolver.resolve(request)).isEqualTo("header-token");
	}

	@Test
	void Bearer_뒤가_비어_있으면_쿠키로_넘어가지_않고_예외다() {
		MockHttpServletRequest request = request("/api/x");
		request.addHeader("Authorization", "Bearer ");
		request.setCookies(new Cookie("EDUHUB_AT", "cookie-token"));

		assertThatThrownBy(() -> resolver.resolve(request)).isInstanceOf(OAuth2AuthenticationException.class);
	}

	@Test
	void Bearer_값에_공백이_있으면_쿠키로_넘어가지_않고_예외다() {
		MockHttpServletRequest request = request("/api/x");
		request.addHeader("Authorization", "Bearer a b");
		request.setCookies(new Cookie("EDUHUB_AT", "cookie-token"));

		assertThatThrownBy(() -> resolver.resolve(request)).isInstanceOf(OAuth2AuthenticationException.class);
	}

	@Test
	void Bearer가_아닌_스킴이면_쿠키_값을_읽는다() {
		MockHttpServletRequest request = request("/api/x");
		request.addHeader("Authorization", "Basic xxx");
		request.setCookies(new Cookie("EDUHUB_AT", "cookie-token"));

		assertThat(resolver.resolve(request)).isEqualTo("cookie-token");
	}
}
