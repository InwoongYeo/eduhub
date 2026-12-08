package com.eduhub.global.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.eduhub.global.error.ErrorCode;
import com.eduhub.global.error.ErrorResponse;
import com.eduhub.global.security.AuthCookieProperties;
import com.eduhub.global.security.AuthCookies;
import com.eduhub.global.security.CookieAuthCsrfMatcher;
import com.eduhub.global.security.HeaderOrCookieBearerTokenResolver;
import com.eduhub.global.security.JwtProperties;
import com.eduhub.global.security.JwtTokenProvider;
import com.eduhub.global.security.NonApiReadMatcher;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * 무상태 JWT 인증 (D-06, NFR-03). 토큰은 POST /api/v1/auth/login에서 발급하고
 * Authorization: Bearer 헤더로 받는다. role 클레임이 ROLE_ 권한이 된다.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

	private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();

	/**
	 * 토큰을 새로 받거나 지우는 경로는 CSRF 검사에서 제외한다 (로그인 전에는 XSRF 쿠키가 없을 수 있다).
	 * 반드시 공개 경로여야 한다: 공개 경로는 쿠키로 인증하지 않으므로 CSRF 제외가 우회로가 되지 않는다.
	 * 그래서 PUBLIC_PATHS가 이 배열을 그대로 포함하도록 만든다 (최종 검토 Q1).
	 */
	private static final RequestMatcher[] CSRF_EXEMPT_PATHS = {
			PATHS.matcher(HttpMethod.POST, "/api/v1/auth/login"),
			PATHS.matcher(HttpMethod.POST, "/api/v1/auth/session"),
			PATHS.matcher(HttpMethod.POST, "/api/v1/auth/logout")
	};

	/**
	 * 로그인 없이 접근하는 경로 (D-22, D-33). permitAll과 쿠키 토큰 읽기 제외가 같이 쓴다.
	 * 만료·위조된 쿠키가 공개 경로를 401로 막지 않게 하기 위함이다 (D-49). CSRF_EXEMPT_PATHS를 모두 포함한다.
	 */
	private static final RequestMatcher[] PUBLIC_PATHS = Stream.concat(Stream.of(CSRF_EXEMPT_PATHS), Stream.of(
			PATHS.matcher("/error"),
			PATHS.matcher("/swagger-ui.html"),
			PATHS.matcher("/swagger-ui/**"),
			PATHS.matcher("/v3/api-docs/**"),
			PATHS.matcher(HttpMethod.GET, "/api/v1/health"),
			// FR-01·02: 과정 조회
			PATHS.matcher(HttpMethod.GET, "/api/v1/courses"),
			PATHS.matcher(HttpMethod.GET, "/api/v1/courses/**"),
			// D-56: /api 밖의 GET·HEAD는 정적 파일이라 공개
			new NonApiReadMatcher()))
			.toArray(RequestMatcher[]::new);

	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http, AuthCookieProperties cookieProperties) throws Exception {
		AuthenticationEntryPoint unauthorized = (request, response, e) ->
				writeError(response, ErrorCode.UNAUTHORIZED);
		http
				// D-49: 쿠키로만 인증하는 쓰기 요청에만 더블 서브밋 CSRF 검사
				.csrf(csrf -> csrf
						.csrfTokenRepository(csrfTokenRepository(cookieProperties))
						.csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
						// 인증 시 CSRF 토큰 교체를 끈다. 무상태라 SessionManagementFilter가 인증된 요청마다
						// 세션 전략을 호출하고, 기본 CsrfAuthenticationStrategy가 XSRF 쿠키를 지운다.
						// 로그인(/auth/session)은 공개 경로라 익명 → 원래 이 전략이 돌지 않았고,
						// 매 요청 교체는 SPA의 이중 제출(쿠키 값을 헤더로)을 깨뜨린다.
						.sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy())
						// 리소스 서버 설정이 "토큰이 읽히는 요청은 CSRF 제외"를 자동 등록하는데, 쿠키도 토큰으로
						// 읽히므로 쿠키 요청이 통째로 제외된다. 필터 생성 직후 매처를 우리 것으로 덮어쓴다.
						// Spring Security를 올릴 때 CsrfProtectionTest의 A002 시나리오가 이 덮어쓰기의 회귀를 잡는다.
						// 매처를 덮어쓰므로 csrf.ignoringRequestMatchers는 무시된다. 제외 경로는 CSRF_EXEMPT_PATHS에만 추가한다.
						.withObjectPostProcessor(new ObjectPostProcessor<CsrfFilter>() {
							@Override
							public <O extends CsrfFilter> O postProcess(O filter) {
								filter.setRequireCsrfProtectionMatcher(new AndRequestMatcher(
										new CookieAuthCsrfMatcher(),
										new NegatedRequestMatcher(new OrRequestMatcher(CSRF_EXEMPT_PATHS))));
								return filter;
							}
						}))
				.httpBasic(basic -> basic.disable())
				.formLogin(form -> form.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(auth -> auth
						// 공개 경로는 한 목록(PUBLIC_PATHS)으로 permitAll과 토큰 쿠키 읽기 제외에 함께 쓴다
						.requestMatchers(PUBLIC_PATHS).permitAll()
						// FR-04: 회차 수강 신청은 임직원만 (D-28, D-29)
						.requestMatchers(HttpMethod.POST, "/api/v1/sessions/*/enrollments").hasRole("EMPLOYEE")
						// FR-05: 내 신청 상태 조회는 임직원만 (D-36)
						.requestMatchers(HttpMethod.GET, "/api/v1/sessions/*/enrollments/me").hasRole("EMPLOYEE")
						// FR-06: 내 신청 취소는 임직원만 (D-37)
						.requestMatchers(HttpMethod.POST, "/api/v1/sessions/*/enrollments/me/cancel").hasRole("EMPLOYEE")
						// FR-07: 내 신청 내역은 임직원만 (D-43)
						.requestMatchers(HttpMethod.GET, "/api/v1/me/enrollments").hasRole("EMPLOYEE")
						// FR-08: 관리자 API는 /api/v1/admin 아래, ADMIN만 (D-44)
						.requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
						// FR-03: 과정·회차 등록·수정·종료는 관리자만
						.requestMatchers("/api/v1/courses", "/api/v1/courses/**", "/api/v1/sessions/**").hasRole("ADMIN")
						.anyRequest().authenticated())
				.oauth2ResourceServer(resource -> resource
						.bearerTokenResolver(new HeaderOrCookieBearerTokenResolver(new OrRequestMatcher(PUBLIC_PATHS)))
						.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
						.authenticationEntryPoint(unauthorized))
				.exceptionHandling(ex -> ex
						.authenticationEntryPoint(unauthorized)
						.accessDeniedHandler((request, response, e) ->
								writeError(response, e instanceof CsrfException
										? ErrorCode.CSRF_INVALID : ErrorCode.FORBIDDEN)));
		return http.build();
	}

	private static CookieCsrfTokenRepository csrfTokenRepository(AuthCookieProperties cookieProperties) {
		CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
		// 로그아웃 삭제 쿠키(AuthCookies.clearXsrfToken)와 같은 이름·경로여야 지워진다
		repository.setCookieName(AuthCookies.XSRF_TOKEN);
		repository.setCookiePath("/");
		repository.setCookieCustomizer(cookie -> cookie
				.sameSite("Strict")
				.secure(cookieProperties.cookieSecure()));
		return repository;
	}

	@Bean
	public PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	public JwtEncoder jwtEncoder(JwtProperties properties) {
		return new NimbusJwtEncoder(new ImmutableSecret<>(secretKey(properties)));
	}

	@Bean
	public JwtDecoder jwtDecoder(JwtProperties properties) {
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(secretKey(properties))
				.macAlgorithm(MacAlgorithm.HS256)
				.build();
		// 만료에 더해 발급자도 검증한다: 같은 키를 쓰는 다른 시스템의 토큰을 받지 않는다 (NFR-03, D-66)
		decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(JwtTokenProvider.ISSUER));
		return decoder;
	}

	private static JwtAuthenticationConverter jwtAuthenticationConverter() {
		JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
		authorities.setAuthoritiesClaimName(JwtTokenProvider.ROLE_CLAIM);
		authorities.setAuthorityPrefix("ROLE_");
		JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
		converter.setJwtGrantedAuthoritiesConverter(authorities);
		return converter;
	}

	private static SecretKey secretKey(JwtProperties properties) {
		return new SecretKeySpec(properties.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
	}

	private static void writeError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
		response.setStatus(errorCode.getStatus().value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.getWriter().write(ErrorResponse.of(errorCode).toJson());
	}
}
