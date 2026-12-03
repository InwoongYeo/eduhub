package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * eduhub.auth.cookie-secure=true이면 두 쿠키 모두 Secure다 (D-49). 읽기만 하므로 롤백이 필요 없다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "eduhub.auth.cookie-secure=true")
class CsrfCookieSecureTest {

	@Autowired
	MockMvc mockMvc;

	@Value("${eduhub.employee.email}")
	String employeeEmail;
	@Value("${eduhub.employee.password}")
	String employeePassword;

	@Test
	void cookieSecure가_true이면_XSRF_쿠키와_토큰_쿠키가_Secure다() throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"" + employeeEmail + "\", \"password\": \"" + employeePassword + "\"}"))
				.andExpect(status().isOk())
				.andReturn();

		Cookie xsrf = result.getResponse().getCookie("XSRF-TOKEN");
		assertThat(xsrf).isNotNull();
		assertThat(xsrf.getSecure()).isTrue();
		assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
				.anyMatch(h -> h.startsWith(AuthCookies.ACCESS_TOKEN + "=") && h.contains("Secure"));
	}
}
