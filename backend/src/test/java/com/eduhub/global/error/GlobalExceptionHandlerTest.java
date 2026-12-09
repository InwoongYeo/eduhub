package com.eduhub.global.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class GlobalExceptionHandlerTest {

	private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

	@Test
	void 로그인_시도_제한은_429와_Retry_After_헤더와_A003_본문으로_응답한다() {
		ResponseEntity<ErrorResponse> response = handler.handleLoginRateLimited(new LoginRateLimitedException(900));

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
		assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("900");
		assertThat(response.getBody().code()).isEqualTo("A003");
	}

	@Test
	void Retry_After는_최소_1초다() {
		assertThat(new LoginRateLimitedException(0).getRetryAfterSeconds()).isEqualTo(1);
	}
}
