package com.eduhub.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eduhub.user.service.LoginAttemptLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * 로그인 시도 제한 (D-70). 테스트 공통 설정은 한도를 크게 두므로 여기서만 기본값(5, 30)으로 되돌린다.
 * 테스트마다 limiter를 비운다(clear는 테스트 전용).
 * 잠긴 동안 거부된 시도가 Retry-After를 늘리지 않는 성질은 실제 시계라 여기서 못 잡으므로
 * LoginAttemptLimiterTest의 거부된_시도는_세지_않아_남은_시간이_늘지_않는다가 덮는다.
 * 같은 사용자로 해석되는 다른 표기 이메일(악센트·전각, MySQL 콜레이션)은 H2로 재현할 수 없어
 * AuthServiceTest의 같은_사용자로_해석되는_다른_표기_이메일은_같은_키로_센다가 덮는다. 여기서는 대소문자·공백 변형만 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
		"eduhub.auth.login-limit.email-max-failures=5",
		"eduhub.auth.login-limit.ip-max-failures=30"
})
class LoginRateLimitIntegrationTest {

	private static final String IP = "10.1.1.1";

	@Autowired
	MockMvc mockMvc;
	@Autowired
	LoginAttemptLimiter limiter;

	@Value("${eduhub.employee.email}")
	String employeeEmail;
	@Value("${eduhub.employee.password}")
	String employeePassword;

	@BeforeEach
	void clearLimiter() {
		limiter.clear();
	}

	private ResultActions login(String path, String email, String password, String ip) throws Exception {
		return mockMvc.perform(post(path)
				.with(request -> {
					request.setRemoteAddr(ip);
					return request;
				})
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"" + email + "\", \"password\": \"" + password + "\"}"));
	}

	private long retryAfter(ResultActions result) {
		return Long.parseLong(result.andReturn().getResponse().getHeader("Retry-After"));
	}

	@Test
	void 세션_로그인을_5회_틀리면_6번째는_맞는_비밀번호여도_429_A003과_Retry_After다() throws Exception {
		for (int i = 0; i < 5; i++) {
			login("/api/v1/auth/session", employeeEmail, "wrong-password", IP)
					.andExpect(status().isUnauthorized())
					.andExpect(jsonPath("$.code").value("A001"));
		}

		ResultActions blocked = login("/api/v1/auth/session", employeeEmail, employeePassword, IP)
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("A003"));

		assertThat(retryAfter(blocked)).isBetween(890L, 900L);
	}

	@Test
	void 세션_4회와_베어러_1회_실패는_같은_카운터로_잠근다() throws Exception {
		for (int i = 0; i < 4; i++) {
			login("/api/v1/auth/session", employeeEmail, "wrong-password", IP).andExpect(status().isUnauthorized());
		}
		login("/api/v1/auth/login", employeeEmail, "wrong-password", IP).andExpect(status().isUnauthorized());

		login("/api/v1/auth/login", employeeEmail, employeePassword, IP).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("A003"));
	}

	@Test
	void 다른_이메일은_영향_없이_로그인된다() throws Exception {
		for (int i = 0; i < 5; i++) {
			login("/api/v1/auth/session", "nobody@eduhub.local", "wrong-password", IP)
					.andExpect(status().isUnauthorized());
		}

		login("/api/v1/auth/session", employeeEmail, employeePassword, IP).andExpect(status().isOk());
	}

	@Test
	void 한_주소에서_서로_다른_이메일로_30회_실패하면_31번째는_429이고_다른_주소는_정상이다() throws Exception {
		for (int i = 0; i < 30; i++) {
			login("/api/v1/auth/session", "nobody" + i + "@eduhub.local", "wrong-password", IP)
					.andExpect(status().isUnauthorized());
		}

		login("/api/v1/auth/session", "nobody30@eduhub.local", "wrong-password", IP)
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("A003"));
		login("/api/v1/auth/session", employeeEmail, employeePassword, "10.2.2.2").andExpect(status().isOk());
	}

	@Test
	void X_Forwarded_For_헤더를_바꿔도_주소_한도를_우회하지_못한다() throws Exception {
		for (int i = 0; i < 30; i++) {
			mockMvc.perform(post("/api/v1/auth/session")
					.with(request -> {
						request.setRemoteAddr(IP);
						return request;
					})
					.header("X-Forwarded-For", "192.0.2." + i)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"email\": \"nobody" + i + "@eduhub.local\", \"password\": \"wrong-password\"}"))
					.andExpect(status().isUnauthorized());
		}

		mockMvc.perform(post("/api/v1/auth/session")
				.with(request -> {
					request.setRemoteAddr(IP);
					return request;
				})
				.header("X-Forwarded-For", "198.51.100.77")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\": \"nobody30@eduhub.local\", \"password\": \"wrong-password\"}"))
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("A003"));
	}

	@Test
	void 없는_이메일의_대소문자_변형은_같은_카운터로_센다() throws Exception {
		String[] variants = { "ghost@eduhub.local", "GHOST@eduhub.local", "Ghost@EduHub.local", "ghost@eduhub.local",
				"GHOST@EDUHUB.LOCAL" };
		for (String variant : variants) {
			login("/api/v1/auth/session", variant, "wrong-password", IP).andExpect(status().isUnauthorized());
		}

		login("/api/v1/auth/session", "gHost@eduhub.local", "wrong-password", IP)
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("A003"));
	}

	@Test
	void ASCII가_아닌_이메일은_400이고_시도로_세지_않는다() throws Exception {
		String[] variants = { "ádmin@eduhub.local", "ａdmin@eduhub.local" };
		for (String path : new String[] { "/api/v1/auth/session", "/api/v1/auth/login" }) {
			for (String variant : variants) {
				for (int i = 0; i < 6; i++) {
					login(path, variant, "wrong-password", IP).andExpect(status().isBadRequest())
							.andExpect(jsonPath("$.code").value("G001"));
				}
			}
		}

		// 400은 시도로 세지 않으므로 이후 정상 로그인이 막히지 않는다
		login("/api/v1/auth/session", employeeEmail, employeePassword, IP).andExpect(status().isOk());
	}
}
