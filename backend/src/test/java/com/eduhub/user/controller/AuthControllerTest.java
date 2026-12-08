package com.eduhub.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.eduhub.global.security.AuthCookies;
import com.jayway.jsonpath.JsonPath;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

/**
 * 쿠키 세션 API (D-49). local 초기 데이터의 임직원 계정을 쓰고, 테스트마다 롤백한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AuthControllerTest {

	@Autowired
	MockMvc mockMvc;
	@Autowired
	UserRepository userRepository;
	@Autowired
	PasswordEncoder passwordEncoder;
	@Autowired
	EntityManager entityManager;

	@Value("${eduhub.employee.email}")
	String employeeEmail;
	@Value("${eduhub.employee.password}")
	String employeePassword;

	private static String credentials(String email, String password) {
		return "{\"email\": \"" + email + "\", \"password\": \"" + password + "\"}";
	}

	private MvcResult session(String email, String password) throws Exception {
		return mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials(email, password)))
				.andExpect(status().isOk())
				.andReturn();
	}

	private static String tokenOf(MvcResult result) {
		Cookie cookie = result.getResponse().getCookie(AuthCookies.ACCESS_TOKEN);
		assertThat(cookie).isNotNull();
		return cookie.getValue();
	}

	@Test
	void 세션_로그인은_사용자_정보를_본문에_주고_토큰은_쿠키로만_준다() throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials(employeeEmail, employeePassword)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.employeeId").isNumber())
				.andExpect(jsonPath("$.name").isString())
				.andExpect(jsonPath("$.role").value("EMPLOYEE"))
				.andExpect(jsonPath("$.accessToken").doesNotExist())
				.andExpect(jsonPath("$.token").doesNotExist())
				.andReturn();

		String setCookie = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
				.filter(h -> h.startsWith(AuthCookies.ACCESS_TOKEN + "=")).findFirst().orElse(null);
		assertThat(setCookie).startsWith(AuthCookies.ACCESS_TOKEN + "=")
				.contains("HttpOnly")
				.contains("SameSite=Strict")
				.contains("Path=/api")
				.contains("Max-Age=3600");
		assertThat(result.getResponse().getContentAsString()).doesNotContain(tokenOf(result));
		assertThat(result.getResponse().getCookie("XSRF-TOKEN")).isNotNull();
	}

	@Test
	void 로그인에_지원하지_않는_요청_형식이면_415_G006이다() throws Exception {
		mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.TEXT_PLAIN)
						.content("hello"))
				.andExpect(status().isUnsupportedMediaType())
				.andExpect(jsonPath("$.code").value("G006"));
	}

	@Test
	void 지원하지_않는_요청_방식이면_405_G005다() throws Exception {
		String body = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials(employeeEmail, employeePassword)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		String token = JsonPath.read(body, "$.accessToken");

		mockMvc.perform(delete("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isMethodNotAllowed())
				.andExpect(jsonPath("$.code").value("G005"));
	}

	@Test
	void 비밀번호가_72자를_넘으면_400_G001이다() throws Exception {
		mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials(employeeEmail, "a".repeat(73))))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("G001"));
	}

	@Test
	void 세션_로그인은_비밀번호가_틀리면_401_A001이다() throws Exception {
		MvcResult failed = mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials(employeeEmail, "wrong-password")))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("A001"))
				.andReturn();
		assertThat(failed.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).isEmpty();
	}

	@Test
	void 세션_로그인은_없는_이메일이면_401_A001이다() throws Exception {
		mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials("nobody-" + UUID.randomUUID() + "@test.local", "pw-1234")))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("A001"));
	}

	@Test
	void 세션_로그인은_비활성_계정이면_401_A001이다() throws Exception {
		String email = "inactive-" + UUID.randomUUID() + "@test.local";
		User user = userRepository.save(User.create(email, passwordEncoder.encode("pw-1234"), "비활성", Role.EMPLOYEE));
		user.deactivate();
		entityManager.flush();
		entityManager.clear();

		mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials(email, "pw-1234")))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("A001"));
	}

	@Test
	void 세션_로그인은_위조된_쿠키가_있어도_성공한다() throws Exception {
		mockMvc.perform(post("/api/v1/auth/session")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, "forged.token.value"))
						.contentType(MediaType.APPLICATION_JSON)
						.content(credentials(employeeEmail, employeePassword)))
				.andExpect(status().isOk());
	}

	@Test
	void 내_정보는_쿠키로_조회하면_200이다() throws Exception {
		String token = tokenOf(session(employeeEmail, employeePassword));

		MvcResult me = mockMvc.perform(get("/api/v1/auth/me").cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.role").value("EMPLOYEE"))
				.andExpect(jsonPath("$.name").isString())
				.andReturn();
		assertThat(me.getResponse().getCookie("XSRF-TOKEN")).isNotNull();
	}

	@Test
	void 내_정보는_Bearer_헤더로_조회해도_200이다() throws Exception {
		String token = tokenOf(session(employeeEmail, employeePassword));

		mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.employeeId").isNumber());
	}

	@Test
	void 내_정보는_인증이_없으면_401_G002다() throws Exception {
		mockMvc.perform(get("/api/v1/auth/me"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 내_정보는_비활성화된_사용자의_토큰이면_401_G002다() throws Exception {
		String email = "deactivated-" + UUID.randomUUID() + "@test.local";
		userRepository.save(User.create(email, passwordEncoder.encode("pw-1234"), "비활성", Role.EMPLOYEE));
		String token = tokenOf(session(email, "pw-1234"));

		User user = userRepository.findByEmail(email).orElseThrow();
		user.deactivate();
		entityManager.flush();
		entityManager.clear();

		mockMvc.perform(get("/api/v1/auth/me").cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 로그아웃은_쿠키를_지우고_204다() throws Exception {
		String token = tokenOf(session(employeeEmail, employeePassword));

		MvcResult result = mockMvc.perform(post("/api/v1/auth/logout")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token)))
				.andExpect(status().isNoContent())
				.andReturn();

		assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE))
				.startsWith(AuthCookies.ACCESS_TOKEN + "=;")
				.contains("Max-Age=0")
				.contains("HttpOnly")
				.contains("Path=/api");
		Cookie cleared = result.getResponse().getCookie(AuthCookies.ACCESS_TOKEN);
		assertThat(cleared).isNotNull();
		assertThat(cleared.getMaxAge()).isZero();
		assertThat(cleared.getValue()).isEmpty();
	}

	@Test
	void 로그아웃은_쿠키가_없어도_204다() throws Exception {
		mockMvc.perform(post("/api/v1/auth/logout"))
				.andExpect(status().isNoContent());
	}
}
