package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

import com.eduhub.global.error.ErrorCode;
import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.user.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * 쿠키로만 인증하는 쓰기 요청의 CSRF 검사 (D-49). 테스트마다 롤백하므로 같은 회차에 반복 신청해도 된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CsrfProtectionTest {

	private static final String XSRF = "XSRF-TOKEN";

	@Autowired
	MockMvc mockMvc;
	@Autowired
	CourseRepository courseRepository;
	@Autowired
	CourseSessionRepository courseSessionRepository;
	@Autowired
	JwtEncoder jwtEncoder;
	@Autowired
	UserRepository userRepository;

	@Value("${eduhub.employee.email}")
	String employeeEmail;
	@Value("${eduhub.employee.password}")
	String employeePassword;

	long sessionId;

	@BeforeEach
	void 신청_가능한_회차를_만든다() {
		Course course = courseRepository.saveAndFlush(Course.create("CSRF 테스트", "D-49", "개발"));
		LocalDateTime start = LocalDateTime.now().plusDays(30);
		sessionId = courseSessionRepository.saveAndFlush(
				CourseSession.create(course, 1, start, start.plusHours(8), "본사 5층", 10)).getId();
	}

	private MvcResult sessionLogin() throws Exception {
		return mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"" + employeeEmail + "\", \"password\": \"" + employeePassword + "\"}"))
				.andExpect(status().isOk())
				.andReturn();
	}

	private static String cookieValue(MvcResult result, String name) {
		Cookie cookie = result.getResponse().getCookie(name);
		assertThat(cookie).as(name + " 쿠키").isNotNull();
		return cookie.getValue();
	}

	private MockHttpServletRequestBuilder enroll() {
		return post("/api/v1/sessions/{id}/enrollments", sessionId);
	}

	@Test
	void 세션_로그인은_토큰_쿠키와_XSRF_쿠키를_둘_다_내린다() throws Exception {
		MvcResult result = sessionLogin();

		assertThat(cookieValue(result, AuthCookies.ACCESS_TOKEN)).isNotEmpty();
		assertThat(cookieValue(result, XSRF)).isNotEmpty();
		Cookie xsrf = result.getResponse().getCookie(XSRF);
		assertThat(xsrf.getPath()).isEqualTo("/");
		assertThat(xsrf.isHttpOnly()).isFalse();
		assertThat(xsrf.getAttribute("SameSite")).isEqualTo("Strict");
		// 이전에는 ResponseEntity가 XSRF Set-Cookie 헤더를 덮어써서 헤더에 없었다. SameSite는 MockHttpServletResponse가 헤더 문자열에 쓰지 않아 Cookie 속성으로 확인한다.
		assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
				.anyMatch(h -> h.startsWith(XSRF + "=") && h.contains("Path=/"))
				.anyMatch(h -> h.startsWith(AuthCookies.ACCESS_TOKEN + "="));
		assertThat(xsrf.getSecure()).isFalse();
	}

	@Test
	void 쿠키와_XSRF_헤더가_맞으면_신청이_성공한다() throws Exception {
		MvcResult login = sessionLogin();

		mockMvc.perform(enroll()
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, cookieValue(login, AuthCookies.ACCESS_TOKEN)),
								new Cookie(XSRF, cookieValue(login, XSRF)))
						.header("X-XSRF-TOKEN", cookieValue(login, XSRF)))
				.andExpect(status().isCreated());
	}

	@Test
	void XSRF_헤더가_없으면_403_A002다() throws Exception {
		MvcResult login = sessionLogin();

		mockMvc.perform(enroll()
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, cookieValue(login, AuthCookies.ACCESS_TOKEN)),
								new Cookie(XSRF, cookieValue(login, XSRF))))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("A002"));
	}

	@Test
	void XSRF_헤더_값이_쿠키와_다르면_403_A002다() throws Exception {
		MvcResult login = sessionLogin();

		mockMvc.perform(enroll()
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, cookieValue(login, AuthCookies.ACCESS_TOKEN)),
								new Cookie(XSRF, cookieValue(login, XSRF)))
						.header("X-XSRF-TOKEN", "other-value"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("A002"));
	}

	@Test
	void Bearer_헤더만으로는_CSRF_없이_신청이_성공한다() throws Exception {
		String token = cookieValue(sessionLogin(), AuthCookies.ACCESS_TOKEN);

		mockMvc.perform(enroll().header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isCreated());
	}

	@Test
	void 쿠키만으로_GET은_CSRF_없이_200이다() throws Exception {
		String token = cookieValue(sessionLogin(), AuthCookies.ACCESS_TOKEN);

		mockMvc.perform(get("/api/v1/me/enrollments").cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token)))
				.andExpect(status().isOk());
	}

	@Test
	void 쿠키와_Bearer가_함께_있으면_CSRF_없이_POST가_성공한다() throws Exception {
		String token = cookieValue(sessionLogin(), AuthCookies.ACCESS_TOKEN);

		mockMvc.perform(enroll()
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token))
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isCreated());
	}

	@Test
	void 내_정보_응답도_XSRF_쿠키를_내린다() throws Exception {
		String token = cookieValue(sessionLogin(), AuthCookies.ACCESS_TOKEN);

		MvcResult result = mockMvc.perform(get("/api/v1/auth/me").cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token)))
				.andExpect(status().isOk())
				.andReturn();

		assertThat(cookieValue(result, XSRF)).isNotEmpty();
	}

	@Test
	void 로그아웃은_토큰_쿠키만_있고_XSRF가_없어도_204다() throws Exception {
		String token = cookieValue(sessionLogin(), AuthCookies.ACCESS_TOKEN);

		mockMvc.perform(post("/api/v1/auth/logout").cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token)))
				.andExpect(status().isNoContent());
		mockMvc.perform(post("/api/v1/auth/logout"))
				.andExpect(status().isNoContent());
	}

	private String expiredToken() {
		Instant past = Instant.now().minus(Duration.ofHours(2));
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.issuer("eduhub")
				.subject(String.valueOf(userRepository.findByEmail(employeeEmail).orElseThrow().getId()))
				.issuedAt(past)
				.expiresAt(past.plus(Duration.ofHours(1)))
				.claim(JwtTokenProvider.ROLE_CLAIM, "EMPLOYEE")
				.build();
		return jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue();
	}

	@Test
	void 위조_쿠키로_XSRF_없이_POST하면_CsrfFilter가_먼저_403_A002다() throws Exception {
		mockMvc.perform(enroll().cookie(new Cookie(AuthCookies.ACCESS_TOKEN, "forged.token.value")))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("A002"))
				.andExpect(jsonPath("$.message").value(ErrorCode.CSRF_INVALID.getMessage()))
				.andExpect(jsonPath("$.timestamp").exists());
	}

	@Test
	void 만료_쿠키로_XSRF_없이_POST하면_CsrfFilter가_먼저_403_A002다() throws Exception {
		mockMvc.perform(enroll().cookie(new Cookie(AuthCookies.ACCESS_TOKEN, expiredToken())))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("A002"));
	}

	@Test
	void 위조_쿠키라도_XSRF가_맞으면_401_G002다() throws Exception {
		String xsrf = cookieValue(sessionLogin(), XSRF);

		mockMvc.perform(enroll()
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, "forged.token.value"), new Cookie(XSRF, xsrf))
						.header("X-XSRF-TOKEN", xsrf))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Test
	void 쿠키_없는_익명_POST는_401_G002다() throws Exception {
		mockMvc.perform(enroll())
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
	}

	@Value("${eduhub.admin.email}")
	String adminEmail;
	@Value("${eduhub.admin.password}")
	String adminPassword;

	@Test
	void 쿠키와_Basic_헤더만으로_XSRF_없이_POST하면_403_A002다() throws Exception {
		String token = cookieValue(sessionLogin(), AuthCookies.ACCESS_TOKEN);

		mockMvc.perform(enroll()
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token))
						.header(HttpHeaders.AUTHORIZATION, "Basic xxx"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("A002"));
	}

	@Test
	void 쿠키와_빈_Authorization_헤더만으로_XSRF_없이_POST하면_403_A002다() throws Exception {
		String token = cookieValue(sessionLogin(), AuthCookies.ACCESS_TOKEN);

		mockMvc.perform(enroll()
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token))
						.header(HttpHeaders.AUTHORIZATION, ""))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("A002"));
	}

	@Test
	void 쿠키와_Basic_헤더라도_XSRF가_맞으면_쿠키로_인증돼_성공한다() throws Exception {
		MvcResult login = sessionLogin();

		mockMvc.perform(enroll()
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, cookieValue(login, AuthCookies.ACCESS_TOKEN)),
								new Cookie(XSRF, cookieValue(login, XSRF)))
						.header("X-XSRF-TOKEN", cookieValue(login, XSRF))
						.header(HttpHeaders.AUTHORIZATION, "Basic xxx"))
				.andExpect(status().isCreated());
	}

	@Test
	void 관리자_쿠키로_XSRF_없이_과정을_수정하면_403_A002다() throws Exception {
		String body = mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"" + adminEmail + "\", \"password\": \"" + adminPassword + "\"}"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getCookie(AuthCookies.ACCESS_TOKEN).getValue();

		mockMvc.perform(put("/api/v1/courses/1")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, body))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("A002"));
	}

	@Test
	void 로그아웃은_XSRF_쿠키도_지운다() throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/logout")).andExpect(status().isNoContent()).andReturn();

		assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
				.anyMatch(h -> h.startsWith(XSRF + "=;") && h.contains("Max-Age=0") && h.contains("Path=/")
						&& !h.contains("Path=/api"));
		Cookie cleared = result.getResponse().getCookie(AuthCookies.ACCESS_TOKEN);
		assertThat(cleared).isNotNull();
	}
}
