package com.eduhub.global.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.eduhub.global.error.ErrorCode;
import com.eduhub.global.error.ErrorResponse;
import com.eduhub.global.security.JwtProperties;
import com.eduhub.global.security.JwtTokenProvider;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

/**
 * 무상태 JWT 인증 (D-06, NFR-03). 토큰은 POST /api/v1/auth/login에서 발급하고
 * Authorization: Bearer 헤더로 받는다. role 클레임이 ROLE_ 권한이 된다.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

	private static final String[] SWAGGER_PATHS = {
			"/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**"
	};

	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		AuthenticationEntryPoint unauthorized = (request, response, e) ->
				writeError(response, ErrorCode.UNAUTHORIZED);
		http
				.csrf(csrf -> csrf.disable())
				.httpBasic(basic -> basic.disable())
				.formLogin(form -> form.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(auth -> auth
						.requestMatchers("/error").permitAll()
						.requestMatchers(SWAGGER_PATHS).permitAll()
						.requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
						// 서버 상태 확인은 로그인 없이 (D-33)
						.requestMatchers(HttpMethod.GET, "/api/v1/health").permitAll()
						// FR-01·02: 과정 조회는 로그인 없이 (D-22)
						.requestMatchers(HttpMethod.GET, "/api/v1/courses", "/api/v1/courses/**").permitAll()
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
						.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
						.authenticationEntryPoint(unauthorized))
				.exceptionHandling(ex -> ex
						.authenticationEntryPoint(unauthorized)
						.accessDeniedHandler((request, response, e) ->
								writeError(response, ErrorCode.FORBIDDEN)));
		return http.build();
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
		return NimbusJwtDecoder.withSecretKey(secretKey(properties))
				.macAlgorithm(MacAlgorithm.HS256)
				.build();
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
