package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseCookie;

class AuthCookiesTest {

	@Test
	void 액세스_토큰_쿠키는_HttpOnly_Strict_api_경로_Max_Age를_가진다() {
		ResponseCookie cookie = new AuthCookies(new AuthCookieProperties(true))
				.accessToken("jwt-value", Duration.ofHours(1));

		assertThat(cookie.getName()).isEqualTo("EDUHUB_AT");
		assertThat(cookie.getValue()).isEqualTo("jwt-value");
		assertThat(cookie.isHttpOnly()).isTrue();
		assertThat(cookie.isSecure()).isTrue();
		assertThat(cookie.getSameSite()).isEqualTo("Strict");
		assertThat(cookie.getPath()).isEqualTo("/api");
		assertThat(cookie.getMaxAge()).isEqualTo(Duration.ofHours(1));
	}

	@Test
	void cookieSecure가_false면_Secure_속성이_없다() {
		ResponseCookie cookie = new AuthCookies(new AuthCookieProperties(false))
				.accessToken("jwt-value", Duration.ofHours(1));

		assertThat(cookie.isSecure()).isFalse();
		assertThat(cookie.isHttpOnly()).isTrue();
	}

	@Test
	void 삭제_쿠키는_빈_값과_Max_Age_0이고_같은_속성을_가진다() {
		ResponseCookie cookie = new AuthCookies(new AuthCookieProperties(true)).clearAccessToken();

		assertThat(cookie.getValue()).isEmpty();
		assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);
		assertThat(cookie.isHttpOnly()).isTrue();
		assertThat(cookie.isSecure()).isTrue();
		assertThat(cookie.getSameSite()).isEqualTo("Strict");
		assertThat(cookie.getPath()).isEqualTo("/api");
	}
}
