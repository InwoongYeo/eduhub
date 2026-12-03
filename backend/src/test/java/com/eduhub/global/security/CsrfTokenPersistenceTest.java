package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * 인증된 요청이 XSRF-TOKEN 쿠키를 지우지 않는다 (D-49 핫픽스). 브라우저처럼 각 응답의 Set-Cookie를
 * 쿠키 저장소에 반영(삭제 포함)하며 이어서 요청한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CsrfTokenPersistenceTest {

	private static final String XSRF = "XSRF-TOKEN";

	@Autowired
	MockMvc mockMvc;
	@Autowired
	CourseRepository courseRepository;
	@Autowired
	CourseSessionRepository courseSessionRepository;

	@Value("${eduhub.employee.email}")
	String employeeEmail;
	@Value("${eduhub.employee.password}")
	String employeePassword;
	@Value("${eduhub.admin.email}")
	String adminEmail;
	@Value("${eduhub.admin.password}")
	String adminPassword;

	long courseId;
	long sessionId;

	@BeforeEach
	void 회차를_만든다() {
		Course course = courseRepository.saveAndFlush(Course.create("CSRF 유지", "D-49 핫픽스", "개발"));
		courseId = course.getId();
		LocalDateTime start = LocalDateTime.now().plusDays(30);
		sessionId = courseSessionRepository.saveAndFlush(
				CourseSession.create(course, 1, start, start.plusHours(8), "본사 5층", 10)).getId();
	}

	/** 브라우저 쿠키 저장소 흉내: Set-Cookie를 반영하고 Max-Age=0이면 삭제한다. 이름만으로 저장하며 Path·Domain·Expires는 구분하지 않는다(단일 출처·/api 경로 테스트용). */
	private static class CookieJar {
		private final Map<String, String> cookies = new LinkedHashMap<>();

		void accept(MvcResult result) {
			for (String header : result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)) {
				String pair = header.split(";", 2)[0];
				int eq = pair.indexOf('=');
				String name = pair.substring(0, eq);
				String value = pair.substring(eq + 1);
				if (header.contains("Max-Age=0") || value.isEmpty()) {
					cookies.remove(name);
				} else {
					cookies.put(name, value);
				}
			}
		}

		MockHttpServletRequestBuilder apply(MockHttpServletRequestBuilder builder) {
			cookies.forEach((n, v) -> builder.cookie(new Cookie(n, v)));
			return builder;
		}

		String xsrf() {
			return cookies.get(XSRF);
		}
	}

	private CookieJar login(String email, String password) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"" + email + "\", \"password\": \"" + password + "\"}"))
				.andExpect(status().isOk())
				.andReturn();
		CookieJar jar = new CookieJar();
		jar.accept(result);
		return jar;
	}

	@Test
	void 쿠키로_인증된_GET_응답은_XSRF_쿠키를_지우지_않는다() throws Exception {
		MvcResult login = mockMvc.perform(post("/api/v1/auth/session")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"" + employeeEmail + "\", \"password\": \"" + employeePassword + "\"}"))
				.andExpect(status().isOk())
				.andReturn();
		String token = login.getResponse().getCookie(AuthCookies.ACCESS_TOKEN).getValue();
		String xsrf = login.getResponse().getCookie(XSRF).getValue();

		// 삭제는 요청에 XSRF 쿠키가 실려 있을 때만 일어난다(브라우저는 항상 보낸다)
		MvcResult result = mockMvc.perform(get("/api/v1/me/enrollments")
						.cookie(new Cookie(AuthCookies.ACCESS_TOKEN, token), new Cookie(XSRF, xsrf)))
				.andExpect(status().isOk())
				.andReturn();

		assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
				.noneMatch(h -> h.startsWith(XSRF + "=") && h.contains("Max-Age=0"));
	}

	@Test
	void 임직원은_로그인_조회_뒤에도_저장된_XSRF로_신청할_수_있다() throws Exception {
		CookieJar jar = login(employeeEmail, employeePassword);

		jar.accept(mockMvc.perform(jar.apply(get("/api/v1/me/enrollments")))
				.andExpect(status().isOk()).andReturn());
		assertThat(jar.xsrf()).as("조회 뒤 XSRF 쿠키").isNotEmpty();

		mockMvc.perform(jar.apply(post("/api/v1/sessions/{id}/enrollments", sessionId))
						.header("X-XSRF-TOKEN", jar.xsrf()))
				.andExpect(status().isCreated());
	}

	@Test
	void 관리자는_로그인_조회_뒤에도_저장된_XSRF로_수정할_수_있다() throws Exception {
		CookieJar jar = login(adminEmail, adminPassword);

		jar.accept(mockMvc.perform(jar.apply(get("/api/v1/admin/sessions/{id}/roster", sessionId)))
				.andExpect(status().isOk()).andReturn());
		assertThat(jar.xsrf()).as("조회 뒤 XSRF 쿠키").isNotEmpty();

		mockMvc.perform(jar.apply(put("/api/v1/courses/{id}", courseId))
						.header("X-XSRF-TOKEN", jar.xsrf())
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"title\": \"CSRF 유지 수정\", \"category\": \"개발\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.title").value("CSRF 유지 수정"));
	}
}
