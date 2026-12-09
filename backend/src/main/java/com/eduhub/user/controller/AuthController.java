package com.eduhub.user.controller;

import com.eduhub.global.error.ErrorResponse;
import com.eduhub.global.security.AuthCookies;
import com.eduhub.global.security.CurrentUser;
import com.eduhub.user.dto.LoginRequest;
import com.eduhub.user.dto.SessionUserResponse;
import com.eduhub.user.dto.TokenResponse;
import com.eduhub.user.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "인증", description = "로그인과 액세스 토큰 발급, 쿠키 세션")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

	private final AuthService authService;
	private final AuthCookies authCookies;

	public AuthController(AuthService authService, AuthCookies authCookies) {
		this.authService = authService;
		this.authCookies = authCookies;
	}

	@Operation(summary = "로그인", description = "이메일·비밀번호로 로그인하고 액세스 토큰(JWT)을 받는다")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "로그인 성공"),
			@ApiResponse(responseCode = "401", description = "이메일 또는 비밀번호가 올바르지 않음 (A001)",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
			@ApiResponse(responseCode = "429", description = "로그인 시도 제한 (A003), Retry-After 헤더(초)",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	})
	@SecurityRequirements
	@PostMapping("/login")
	public TokenResponse login(@Valid @RequestBody LoginRequest request,
			@Parameter(hidden = true) HttpServletRequest httpRequest) {
		// 프록시가 없으므로 X-Forwarded-For는 읽지 않는다(읽으면 위조로 주소 한도를 우회할 수 있다)
		return authService.login(request, httpRequest.getRemoteAddr());
	}

	@Operation(summary = "세션 로그인",
			description = "로그인하고 액세스 토큰을 HttpOnly 쿠키(EDUHUB_AT)로 받는다. 본문에는 사용자 정보만 있다 (D-49)")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "로그인 성공, 쿠키 설정"),
			@ApiResponse(responseCode = "401", description = "이메일 또는 비밀번호가 올바르지 않음 (A001)",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
			@ApiResponse(responseCode = "429", description = "로그인 시도 제한 (A003), Retry-After 헤더(초)",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	})
	@SecurityRequirements
	@PostMapping("/session")
	public SessionUserResponse loginSession(@Valid @RequestBody LoginRequest request,
			@Parameter(hidden = true) CsrfToken csrfToken, HttpServletRequest httpRequest,
			HttpServletResponse response) {
		AuthService.SessionLogin login = authService.loginSession(request, httpRequest.getRemoteAddr());
		// 지연 로딩되는 CSRF 토큰을 읽어야 XSRF-TOKEN 쿠키가 내려간다
		csrfToken.getToken();
		// ResponseEntity의 헤더는 먼저 추가된 Set-Cookie(XSRF-TOKEN)를 덮어쓰므로 addHeader로 추가한다
		response.addHeader(HttpHeaders.SET_COOKIE,
				authCookies.accessToken(login.accessToken(), login.expiresIn()).toString());
		return login.user();
	}

	@Operation(summary = "내 정보", description = "현재 로그인한 사용자의 정보를 돌려준다. 쿠키 또는 Bearer 토큰으로 인증한다")
	@GetMapping("/me")
	public SessionUserResponse me(@AuthenticationPrincipal Jwt jwt, @Parameter(hidden = true) CsrfToken csrfToken) {
		csrfToken.getToken();
		return authService.me(CurrentUser.from(jwt).employeeId());
	}

	@Operation(summary = "세션 로그아웃", description = "액세스 토큰 쿠키를 지운다. 쿠키가 없어도 204다")
	@SecurityRequirements
	@PostMapping("/logout")
	public ResponseEntity<Void> logout() {
		return ResponseEntity.noContent()
				.header(HttpHeaders.SET_COOKIE, authCookies.clearAccessToken().toString())
				.header(HttpHeaders.SET_COOKIE, authCookies.clearXsrfToken().toString())
				.build();
	}
}
