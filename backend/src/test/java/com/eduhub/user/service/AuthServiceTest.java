package com.eduhub.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.time.Duration;
import java.util.Optional;

import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.global.security.JwtTokenProvider;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.dto.LoginRequest;
import com.eduhub.user.dto.SessionUserResponse;
import com.eduhub.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

	private static final String EMAIL = "kim@test.local";

	@Mock
	UserRepository userRepository;
	@Mock
	PasswordEncoder passwordEncoder;
	@Mock
	JwtTokenProvider jwtTokenProvider;
	@InjectMocks
	AuthService authService;

	private User user(Role role) {
		User user = User.create(EMAIL, "encoded", "김사원", role);
		ReflectionTestUtils.setField(user, "id", 7L);
		return user;
	}

	private static LoginRequest request() {
		return new LoginRequest(EMAIL, "pw");
	}

	private static void assertCode(Throwable thrown, ErrorCode expected) {
		assertThat(thrown).isInstanceOfSatisfying(BusinessException.class,
				e -> assertThat(e.getErrorCode()).isEqualTo(expected));
	}

	@Test
	void 세션_로그인에_성공하면_사용자_정보와_토큰과_만료를_돌려준다() {
		User user = user(Role.EMPLOYEE);
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user));
		given(passwordEncoder.matches("pw", "encoded")).willReturn(true);
		given(jwtTokenProvider.issue(user)).willReturn("jwt-value");
		given(jwtTokenProvider.expiresInSeconds()).willReturn(3600L);

		AuthService.SessionLogin result = authService.loginSession(request());

		assertThat(result.user()).isEqualTo(new SessionUserResponse(7L, "김사원", "EMPLOYEE"));
		assertThat(result.accessToken()).isEqualTo("jwt-value");
		assertThat(result.expiresIn()).isEqualTo(Duration.ofHours(1));
	}

	@Test
	void 세션_로그인은_없는_이메일이면_A001이다() {
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.empty());

		assertThatThrownBy(() -> authService.loginSession(request()))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
	}

	@Test
	void 없는_이메일이어도_비밀번호_비교를_한_번_해서_응답_시간을_맞춘다() {
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.empty());

		assertThatThrownBy(() -> authService.loginSession(request()))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
		then(passwordEncoder).should().matches(eq("pw"), any());
	}

	@Test
	void 비활성_계정이어도_비밀번호_비교를_한_번_한다() {
		User user = user(Role.EMPLOYEE);
		user.deactivate();
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user));
		given(passwordEncoder.matches("pw", "encoded")).willReturn(true);

		assertThatThrownBy(() -> authService.loginSession(request()))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
		then(passwordEncoder).should().matches("pw", "encoded");
	}

	@Test
	void 세션_로그인은_비밀번호가_틀리면_A001이다() {
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user(Role.EMPLOYEE)));
		given(passwordEncoder.matches("pw", "encoded")).willReturn(false);

		assertThatThrownBy(() -> authService.loginSession(request()))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
	}

	@Test
	void 세션_로그인은_비활성_계정이면_A001이다() {
		User user = user(Role.EMPLOYEE);
		user.deactivate();
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user));

		assertThatThrownBy(() -> authService.loginSession(request()))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
	}

	@Test
	void 내_정보는_활성_사용자면_돌려준다() {
		given(userRepository.findById(7L)).willReturn(Optional.of(user(Role.ADMIN)));

		assertThat(authService.me(7L)).isEqualTo(new SessionUserResponse(7L, "김사원", "ADMIN"));
	}

	@Test
	void 내_정보는_사용자가_없으면_G002다() {
		given(userRepository.findById(7L)).willReturn(Optional.empty());

		assertThatThrownBy(() -> authService.me(7L))
				.satisfies(e -> assertCode(e, ErrorCode.UNAUTHORIZED));
	}

	@Test
	void 내_정보는_비활성_사용자면_G002다() {
		User user = user(Role.EMPLOYEE);
		user.deactivate();
		given(userRepository.findById(7L)).willReturn(Optional.of(user));

		assertThatThrownBy(() -> authService.me(7L))
				.satisfies(e -> assertCode(e, ErrorCode.UNAUTHORIZED));
	}
}
