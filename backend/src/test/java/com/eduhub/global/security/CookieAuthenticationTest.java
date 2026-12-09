package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eduhub.user.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 쿠키에 담긴 토큰으로도 인증된다 (D-49). 토큰은 기존 로그인 API로 받는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CookieAuthenticationTest {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JwtEncoder jwtEncoder;

	@Autowired
	AuthCookieProperties cookieProperties;

	@Autowired
	UserRepository userRepository;

	@Value("${eduhub.employee.email}")
	String employeeEmail;

	@Value("${eduhub.employee.password}")
	String employeePassword;

	@Test
	void 쿠키의_토큰으로_내_신청_내역을_조회하면_200이다() throws Exception {
		String token = login();

		mockMvc.perform(get("/api/v1/me/enrollments")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token)))
				.andExpect(status().isOk());
	}

	@Test
	void 위조된_쿠키_값이면_401_G002다() throws Exception {
		mockMvc.perform(get("/api/v1/me/enrollments")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, "forged.token.value")))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 만료된_토큰_쿠키로_보호_경로를_호출하면_401_G002다() throws Exception {
		Instant past = Instant.now().minus(Duration.ofHours(2));
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.issuer("eduhub")
				.subject(employeeId())
				.issuedAt(past)
				.expiresAt(past.plus(Duration.ofHours(1)))
				.claim(JwtTokenProvider.ROLE_CLAIM, "EMPLOYEE")
				.build();
		String expired = jwtEncoder.encode(
				JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();

		mockMvc.perform(get("/api/v1/me/enrollments")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, expired)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 발급자가_다른_토큰은_같은_키로_서명돼도_401_G002다() throws Exception {
		Instant now = Instant.now();
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.issuer("other-system")
				.subject(employeeId())
				.issuedAt(now)
				.expiresAt(now.plus(Duration.ofHours(1)))
				.claim(JwtTokenProvider.ROLE_CLAIM, "EMPLOYEE")
				.build();
		String foreign = jwtEncoder.encode(
				JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();

		mockMvc.perform(get("/api/v1/me/enrollments")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, foreign)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 위조된_쿠키가_있어도_과정_목록은_로그인_없이_200이다() throws Exception {
		mockMvc.perform(get("/api/v1/courses")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, "forged.token.value")))
				.andExpect(status().isOk());
	}

	@Test
	void 위조된_쿠키가_있어도_health는_200이다() throws Exception {
		mockMvc.perform(get("/api/v1/health")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, "forged.token.value")))
				.andExpect(status().isOk());
	}

	@Test
	void 위조된_쿠키가_있어도_올바른_자격_증명으로_재로그인하면_200이다() throws Exception {
		mockMvc.perform(post("/api/v1/auth/login")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, "forged.token.value"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"" + employeeEmail + "\", \"password\": \"" + employeePassword + "\"}"))
				.andExpect(status().isOk());
	}

	@Test
	void 테스트_프로필에서_cookieSecure는_false로_바인딩된다() {
		assertThat(cookieProperties.cookieSecure()).isFalse();
	}

	/** 위조 토큰의 subject는 local 임직원의 실제 id다 (관리자 id 1이면 DB 역할이 ADMIN이 된다, D-68). */
	private String employeeId() {
		return String.valueOf(userRepository.findByEmail(employeeEmail).orElseThrow().getId());
	}

	private String login() throws Exception {
		String body = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"" + employeeEmail + "\", \"password\": \"" + employeePassword + "\"}"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}
}
