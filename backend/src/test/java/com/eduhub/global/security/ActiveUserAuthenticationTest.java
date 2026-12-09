package com.eduhub.global.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;

import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 요청마다 사용자 활성·역할을 DB로 확인한다 (D-68, 설계 UD7·UD8). 진입점이 변환기 예외를 401 G002로 쓰는지도 고정한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ActiveUserAuthenticationTest {

	@Autowired
	MockMvc mockMvc;
	@Autowired
	UserRepository userRepository;
	@Autowired
	EntityManager entityManager;
	@Autowired
	JwtEncoder jwtEncoder;

	@Value("${eduhub.employee.email}")
	String employeeEmail;
	@Value("${eduhub.employee.password}")
	String employeePassword;

	@Test
	void 비활성화하면_이미_받은_쿠키_토큰도_401_G002다() throws Exception {
		String cookieToken = mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON).content(body()))
				.andExpect(status().isOk()).andReturn()
				.getResponse().getCookie(AuthCookies.ACCESS_TOKEN).getValue();

		mockMvc.perform(get("/api/v1/me/enrollments").cookie(new Cookie(AuthCookies.ACCESS_TOKEN, cookieToken)))
				.andExpect(status().isOk());
		deactivateEmployee();

		mockMvc.perform(get("/api/v1/me/enrollments").cookie(new Cookie(AuthCookies.ACCESS_TOKEN, cookieToken)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 비활성화하면_이미_받은_Bearer_토큰도_401_G002다() throws Exception {
		String loginBody = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON).content(body()))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String token = JsonPath.read(loginBody, "$.accessToken");

		mockMvc.perform(get("/api/v1/me/enrollments").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk());
		deactivateEmployee();

		mockMvc.perform(get("/api/v1/me/enrollments").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 없는_사용자의_토큰은_401_G002다() throws Exception {
		mockMvc.perform(get("/api/v1/me/enrollments")
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + forgedToken("999999", "EMPLOYEE")))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 숫자가_아닌_subject_토큰은_401_G002다() throws Exception {
		mockMvc.perform(get("/api/v1/me/enrollments")
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + forgedToken("abc", "EMPLOYEE")))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 임직원_id로_role_ADMIN을_위조해도_관리자_API는_403_G003이다() throws Exception {
		String token = forgedToken(String.valueOf(employee().getId()), "ADMIN");

		mockMvc.perform(get("/api/v1/admin/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("G003"));
	}

	@Test
	void 관리자에서_임직원으로_강등되면_예전_관리자_토큰은_403_G003이다() throws Exception {
		String loginBody = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"admin@eduhub.local\", \"password\": \"local-admin-only\"}"))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String token = JsonPath.read(loginBody, "$.accessToken");
		mockMvc.perform(get("/api/v1/admin/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk());

		User admin = userRepository.findByEmail("admin@eduhub.local").orElseThrow();
		ReflectionTestUtils.setField(admin, "role", Role.EMPLOYEE);
		entityManager.flush();

		mockMvc.perform(get("/api/v1/admin/users").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("G003"));
	}

	@Test
	void 비활성_사용자의_Bearer_헤더는_공개_경로에서도_401_G002다() throws Exception {
		String token = forgedToken(String.valueOf(employee().getId()), "EMPLOYEE");
		deactivateEmployee();

		mockMvc.perform(get("/api/v1/courses").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 비활성_사용자의_쿠키는_공개_경로에서_읽지_않아_200이다() throws Exception {
		String token = forgedToken(String.valueOf(employee().getId()), "EMPLOYEE");
		deactivateEmployee();

		mockMvc.perform(get("/api/v1/courses").cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token)))
				.andExpect(status().isOk());
	}

	private User employee() {
		return userRepository.findByEmail(employeeEmail).orElseThrow();
	}

	private void deactivateEmployee() {
		employee().deactivate();
		entityManager.flush();
	}

	private String body() {
		return "{\"email\": \"" + employeeEmail + "\", \"password\": \"" + employeePassword + "\"}";
	}

	private String forgedToken(String subject, String role) {
		Instant now = Instant.now();
		JwtClaimsSet claims = JwtClaimsSet.builder().issuer("eduhub").subject(subject)
				.issuedAt(now).expiresAt(now.plus(Duration.ofHours(1)))
				.claim(JwtTokenProvider.ROLE_CLAIM, role).build();
		return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue();
	}
}
