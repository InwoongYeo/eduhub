package com.eduhub.enrollment.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 사용자 비활성화 API (D-68). 비활성화는 별도 트랜잭션으로 커밋되므로 테스트를 롤백하지 않고,
 * 끝나면 임직원 계정을 다시 활성화해 다른 테스트에 영향이 없게 한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AdminDeactivationControllerTest {

	private static final String EMPLOYEE_EMAIL = "employee@eduhub.local";

	@Autowired
	MockMvc mockMvc;

	@Autowired
	UserRepository userRepository;

	@AfterEach
	void 임직원을_다시_활성화한다() {
		User employee = userRepository.findByEmail(EMPLOYEE_EMAIL).orElseThrow();
		employee.activate();
		userRepository.saveAndFlush(employee);
	}

	@Test
	void 비활성화하면_200과_정리_건수를_돌려주고_그_사용자는_로그인할_수_없다() throws Exception {
		String adminToken = login("admin@eduhub.local", "local-admin-only");
		Long employeeId = userRepository.findByEmail(EMPLOYEE_EMAIL).orElseThrow().getId();

		mockMvc.perform(post("/api/v1/admin/users/{id}/deactivate", employeeId)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.userId").value(employeeId))
				.andExpect(jsonPath("$.active").value(false))
				.andExpect(jsonPath("$.cancelledConfirmed").isNumber())
				.andExpect(jsonPath("$.cancelledWaiting").isNumber())
				.andExpect(jsonPath("$.keptStarted").isNumber());

		mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"%s\", \"password\": \"local-employee-only\"}".formatted(EMPLOYEE_EMAIL)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("A001"));
	}

	@Test
	void 자기_자신은_409_U002이다() throws Exception {
		String adminToken = login("admin@eduhub.local", "local-admin-only");
		Long adminId = userRepository.findByEmail("admin@eduhub.local").orElseThrow().getId();

		mockMvc.perform(post("/api/v1/admin/users/{id}/deactivate", adminId)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("U002"));
	}

	@Test
	void 없는_사용자는_404_U001이다() throws Exception {
		String adminToken = login("admin@eduhub.local", "local-admin-only");

		mockMvc.perform(post("/api/v1/admin/users/{id}/deactivate", 999999L)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("U001"));
	}

	@Test
	void 임직원_토큰은_403_G003이다() throws Exception {
		String employeeToken = login(EMPLOYEE_EMAIL, "local-employee-only");

		mockMvc.perform(post("/api/v1/admin/users/{id}/deactivate", 1L)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("G003"));
	}

	@Test
	void 토큰이_없으면_401_G002이다() throws Exception {
		mockMvc.perform(post("/api/v1/admin/users/{id}/deactivate", 1L))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	private String login(String email, String password) throws Exception {
		String body = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}
}
