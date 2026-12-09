package com.eduhub.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class ActiveUserJwtAuthenticationConverterTest {

	UserRepository userRepository = mock(UserRepository.class);
	ActiveUserJwtAuthenticationConverter converter = new ActiveUserJwtAuthenticationConverter(userRepository);

	private static Jwt jwt(String subject, String roleClaim) {
		return Jwt.withTokenValue("t").header("alg", "HS256").subject(subject)
				.claim(JwtTokenProvider.ROLE_CLAIM, roleClaim).build();
	}

	@Test
	void 활성_사용자는_토큰의_role이_아니라_DB_역할로_권한을_만든다() {
		User user = User.create("a@b.c", "pw", "이름", Role.EMPLOYEE);
		when(userRepository.findById(7L)).thenReturn(Optional.of(user));

		var auth = (JwtAuthenticationToken) converter.convert(jwt("7", "ADMIN"));

		assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_EMPLOYEE");
		assertThat(auth.getName()).isEqualTo("7");
		assertThat(CurrentUser.from(auth.getToken()).employeeId()).isEqualTo(7L);
	}

	@Test
	void 없는_사용자는_InvalidBearerTokenException이다() {
		when(userRepository.findById(7L)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> converter.convert(jwt("7", "EMPLOYEE")))
				.isInstanceOf(InvalidBearerTokenException.class);
	}

	@Test
	void 비활성_사용자는_InvalidBearerTokenException이다() {
		User user = User.create("a@b.c", "pw", "이름", Role.EMPLOYEE);
		user.deactivate();
		when(userRepository.findById(7L)).thenReturn(Optional.of(user));

		assertThatThrownBy(() -> converter.convert(jwt("7", "EMPLOYEE")))
				.isInstanceOf(InvalidBearerTokenException.class);
	}

	@Test
	void subject가_없으면_InvalidBearerTokenException이다() {
		assertThatThrownBy(() -> converter.convert(jwt(null, "EMPLOYEE")))
				.isInstanceOf(InvalidBearerTokenException.class);
	}

	@Test
	void 숫자가_아닌_subject는_InvalidBearerTokenException이다() {
		assertThatThrownBy(() -> converter.convert(jwt("abc", "EMPLOYEE")))
				.isInstanceOf(InvalidBearerTokenException.class);
	}
}
