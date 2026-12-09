package com.eduhub.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자 사용자 목록·재활성화 API (D-68, 설계 UD9·UD10 일부). local 초기 데이터(관리자 1, 임직원 2, 명단용 4)에 의존한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminUserControllerTest {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	UserRepository userRepository;

	@Test
	void 목록은_전체_사용자를_id_오름차순으로_돌려준다() throws Exception {
		long total = userRepository.count();

		mockMvc.perform(users("").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(total))
				.andExpect(jsonPath("$.content[0].email").value("admin@eduhub.local"))
				.andExpect(jsonPath("$.content[0].role").value("ADMIN"))
				.andExpect(jsonPath("$.content[0].active").value(true))
				.andExpect(jsonPath("$.content[0].createdAt").exists());
	}

	@Test
	void 응답에_password_필드가_없다() throws Exception {
		mockMvc.perform(users("").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content[0].password").doesNotExist());
	}

	@Test
	void keyword는_이름으로_검색한다() throws Exception {
		mockMvc.perform(users("?keyword=김사").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.content[0].name").value("김사원"));
	}

	@Test
	void keyword는_이메일로도_검색한다() throws Exception {
		mockMvc.perform(users("?keyword=admin@eduhub").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.content[0].email").value("admin@eduhub.local"));
	}

	@Test
	void keyword의_와일드카드_문자는_글자로_찾는다() throws Exception {
		mockMvc.perform(users("?keyword=%25").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(0));
	}

	@Test
	void active_false_필터는_비활성_사용자만_돌려준다() throws Exception {
		String token = adminToken();
		User employee = userRepository.findByEmail("employee@eduhub.local").orElseThrow();
		employee.deactivate();
		userRepository.flush();

		mockMvc.perform(users("?active=false").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.content[0].id").value(employee.getId()))
				.andExpect(jsonPath("$.content[0].active").value(false));

		mockMvc.perform(users("?active=true").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalElements").value(userRepository.count() - 1));
	}

	@Test
	void 허용되지_않은_정렬_속성은_400_G001이다() throws Exception {
		mockMvc.perform(users("?sort=password").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("G001"));
	}

	@Test
	void 허용된_정렬_속성은_통과한다() throws Exception {
		mockMvc.perform(users("?sort=name,desc").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isOk());
	}

	@Test
	void 백한_자_초과_keyword는_400_G001이다() throws Exception {
		mockMvc.perform(users("?keyword=" + "a".repeat(101)).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("G001"));
	}

	@Test
	void 임직원_토큰은_403_G003이다() throws Exception {
		String employeeToken = login("employee@eduhub.local", "local-employee-only");

		mockMvc.perform(users("").header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("G003"));
		mockMvc.perform(post("/api/v1/admin/users/1/activate").header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("G003"));
	}

	@Test
	void 토큰이_없으면_401_G002이다() throws Exception {
		mockMvc.perform(users(""))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 비활성_사용자를_재활성화하면_active가_true이고_로그인할_수_있다() throws Exception {
		String token = adminToken();
		User employee = userRepository.findByEmail("employee@eduhub.local").orElseThrow();
		employee.deactivate();
		userRepository.flush();

		mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"employee@eduhub.local\", \"password\": \"local-employee-only\"}"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("A001"));

		mockMvc.perform(post("/api/v1/admin/users/{id}/activate", employee.getId())
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(employee.getId()))
				.andExpect(jsonPath("$.active").value(true))
				.andExpect(jsonPath("$.password").doesNotExist());

		assertThat(login("employee@eduhub.local", "local-employee-only")).isNotBlank();
	}

	@Test
	void 없는_사용자를_재활성화하면_404_U001이다() throws Exception {
		mockMvc.perform(post("/api/v1/admin/users/{id}/activate", 999999L)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("U001"));
	}

	private MockHttpServletRequestBuilder users(String query) {
		return get("/api/v1/admin/users" + query);
	}

	private String adminToken() throws Exception {
		return login("admin@eduhub.local", "local-admin-only");
	}

	private String login(String email, String password) throws Exception {
		ResultActions result = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password)))
				.andExpect(status().isOk());
		String body = result.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}
}
