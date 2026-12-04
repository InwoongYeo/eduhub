package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class NonApiReadMatcherTest {

	private final NonApiReadMatcher matcher = new NonApiReadMatcher();

	private boolean matches(String method, String uri) {
		return matcher.matches(new MockHttpServletRequest(method, uri));
	}

	@Test
	void 루트_GET은_일치한다() {
		assertThat(matches("GET", "/")).isTrue();
	}

	@Test
	void 화면_경로_GET은_일치한다() {
		assertThat(matches("GET", "/courses")).isTrue();
	}

	@Test
	void 정적_파일_HEAD는_일치한다() {
		assertThat(matches("HEAD", "/x.js")).isTrue();
	}

	@Test
	void POST는_일치하지_않는다() {
		assertThat(matches("POST", "/courses")).isFalse();
	}

	@Test
	void api_아래_경로는_일치하지_않는다() {
		assertThat(matches("GET", "/api/v1/courses")).isFalse();
	}

	@Test
	void api_경로_자체는_일치하지_않는다() {
		assertThat(matches("GET", "/api")).isFalse();
	}

	@Test
	void api로_시작하는_다른_이름은_일치한다() {
		assertThat(matches("GET", "/apix")).isTrue();
	}

	@Test
	void 인코딩된_api_경로도_api로_판단해_일치하지_않는다() {
		assertThat(matches("GET", "/%61pi/v1/x")).isFalse();
	}

	@Test
	void 컨텍스트_경로가_있어도_api_아래는_일치하지_않는다() {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/app/api/v1/x");
		request.setContextPath("/app");

		assertThat(matcher.matches(request)).isFalse();
	}
}
