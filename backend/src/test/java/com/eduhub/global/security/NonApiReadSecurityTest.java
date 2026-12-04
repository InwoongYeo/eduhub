package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.net.URI;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** D-56: /api 밖 공개 규칙이 인코딩·변형 경로로 보호된 API를 열지 않는지 고정한다. */
@SpringBootTest
@AutoConfigureMockMvc
class NonApiReadSecurityTest {

	@Autowired
	private MockMvc mockMvc;

	private int status(String uri) throws Exception {
		return mockMvc.perform(get(URI.create(uri))).andReturn().getResponse().getStatus();
	}

	/** URI.create는 //를 호스트로 해석하므로 요청 URI를 직접 지정한다. 방화벽이 거부하면 예외가 던져진다. */
	private int statusOfRawUri(String uri) throws Exception {
		try {
			return mockMvc.perform(get("/").with(request -> {
				request.setRequestURI(uri);
				return request;
			})).andReturn().getResponse().getStatus();
		} catch (jakarta.servlet.ServletException | RuntimeException e) {
			Throwable cause = e;
			while (cause != null) {
				if (cause instanceof org.springframework.security.web.firewall.RequestRejectedException) {
					return 400;
				}
				cause = cause.getCause();
			}
			throw e;
		}
	}

	@Test
	void 비로그인_인코딩된_api_경로의_관리자_API는_401이다() throws Exception {
		assertThat(status("/%61pi/v1/admin/sessions/1/roster")).isEqualTo(401);
	}

	@Test
	void 비로그인_인코딩된_api_경로의_내_신청_내역은_401이다() throws Exception {
		assertThat(status("/%61pi/v1/me/enrollments")).isEqualTo(401);
	}

	@Test
	void 비로그인_대문자_API_경로는_관리자_데이터를_주지_않는다() throws Exception {
		var response = mockMvc.perform(get("/API/v1/admin/sessions/1/roster")).andReturn().getResponse();
		boolean json = String.valueOf(response.getContentType()).contains("json");
		assertThat(response.getStatus() == 401 || response.getStatus() == 404 || !json).isTrue();
		assertThat(response.getContentAsString()).doesNotContain("\"waitlist\"").doesNotContain("\"employeeId\"");
	}

	@Test
	void 슬래시를_겹친_경로는_200이_아니다() throws Exception {
		assertThat(statusOfRawUri("//api/v1/admin/sessions/1/roster")).isIn(400, 401);
	}

	@Test
	void 경로_파라미터를_붙인_경로는_200이_아니다() throws Exception {
		assertThat(status("/api;x/v1/admin/sessions/1/roster")).isIn(400, 401);
	}

	@Test
	void 인코딩된_슬래시_경로는_200이_아니다() throws Exception {
		assertThat(status("/api%2Fv1/admin/sessions/1/roster")).isIn(400, 401);
	}
}
