package com.eduhub.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.time.Duration;
import java.util.Optional;

import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.global.error.LoginRateLimitedException;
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
	private static final String IP = "10.0.0.1";

	@Mock
	UserRepository userRepository;
	@Mock
	PasswordEncoder passwordEncoder;
	@Mock
	JwtTokenProvider jwtTokenProvider;
	@Mock
	LoginAttemptLimiter loginAttemptLimiter;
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

		AuthService.SessionLogin result = authService.loginSession(request(), IP);

		assertThat(result.user()).isEqualTo(new SessionUserResponse(7L, "김사원", "EMPLOYEE"));
		assertThat(result.accessToken()).isEqualTo("jwt-value");
		assertThat(result.expiresIn()).isEqualTo(Duration.ofHours(1));
	}

	@Test
	void 세션_로그인은_없는_이메일이면_A001이다() {
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.empty());

		assertThatThrownBy(() -> authService.loginSession(request(), IP))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
	}

	@Test
	void 없는_이메일이어도_비밀번호_비교를_한_번_해서_응답_시간을_맞춘다() {
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.empty());

		assertThatThrownBy(() -> authService.loginSession(request(), IP))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
		then(passwordEncoder).should().matches(eq("pw"), any());
	}

	@Test
	void 비활성_계정이어도_비밀번호_비교를_한_번_한다() {
		User user = user(Role.EMPLOYEE);
		user.deactivate();
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user));
		given(passwordEncoder.matches("pw", "encoded")).willReturn(true);

		assertThatThrownBy(() -> authService.loginSession(request(), IP))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
		then(passwordEncoder).should().matches("pw", "encoded");
	}

	@Test
	void 세션_로그인은_비밀번호가_틀리면_A001이다() {
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user(Role.EMPLOYEE)));
		given(passwordEncoder.matches("pw", "encoded")).willReturn(false);

		assertThatThrownBy(() -> authService.loginSession(request(), IP))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
	}

	@Test
	void 세션_로그인은_비활성_계정이면_A001이다() {
		User user = user(Role.EMPLOYEE);
		user.deactivate();
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user));

		assertThatThrownBy(() -> authService.loginSession(request(), IP))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
	}

	private static final LoginAttemptLimiter.Attempt ATTEMPT = new LoginAttemptLimiter.Attempt("u:7", IP, null);

	@Test
	void 거부_중이면_비밀번호_비교를_하지_않고_A003이다() {
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user(Role.EMPLOYEE)));
		willThrow(new LoginRateLimitedException(900)).given(loginAttemptLimiter).acquire("u:7", IP);

		assertThatThrownBy(() -> authService.loginSession(request(), IP))
				.satisfies(e -> assertCode(e, ErrorCode.TOO_MANY_LOGIN_ATTEMPTS));
		then(passwordEncoder).should(never()).matches(any(), any());
		then(loginAttemptLimiter).should(never()).recordSuccess(any());
	}

	@Test
	void 베어러_로그인도_사용자_id_키로_시도를_세고_성공하면_돌려준다() {
		User user = user(Role.EMPLOYEE);
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user));
		given(loginAttemptLimiter.acquire("u:7", IP)).willReturn(ATTEMPT);
		given(passwordEncoder.matches("pw", "encoded")).willReturn(true);
		given(jwtTokenProvider.issue(user)).willReturn("jwt-value");

		authService.login(request(), IP);

		then(loginAttemptLimiter).should().recordSuccess(ATTEMPT);
	}

	@Test
	void 세션_로그인_성공은_센_시도를_돌려준다() {
		User user = user(Role.EMPLOYEE);
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.of(user));
		given(loginAttemptLimiter.acquire("u:7", IP)).willReturn(ATTEMPT);
		given(passwordEncoder.matches("pw", "encoded")).willReturn(true);
		given(jwtTokenProvider.issue(user)).willReturn("jwt-value");

		authService.loginSession(request(), IP);

		then(loginAttemptLimiter).should().recordSuccess(ATTEMPT);
	}

	@Test
	void 같은_사용자로_해석되는_다른_표기_이메일은_같은_키로_센다() {
		// DB 콜레이션(utf8mb4_0900_ai_ci)이 악센트·전각·대소문자가 다른 표기를 같은 사용자로 해석하는 경우를 저장소 목으로 재현한다.
		// H2 통합 테스트로는 이 콜레이션을 재현할 수 없어 이 단위 테스트가 덮는다.
		User user = user(Role.EMPLOYEE);
		given(userRepository.findByEmail(any())).willReturn(Optional.of(user));
		given(passwordEncoder.matches(any(), any())).willReturn(false);

		for (String variant : new String[] { EMAIL, "KIM@test.local", "kïm@test.local", "ｋim@test.local" }) {
			assertThatThrownBy(() -> authService.loginSession(new LoginRequest(variant, "pw"), IP))
					.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
		}

		then(loginAttemptLimiter).should(times(4)).acquire("u:7", IP);
	}

	@Test
	void 없는_이메일은_정규화한_입력_이메일_키로_센다() {
		given(userRepository.findByEmail(any())).willReturn(Optional.empty());

		assertThatThrownBy(() -> authService.loginSession(new LoginRequest(" Nobody@Test.local ", "pw"), IP))
				.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));

		then(loginAttemptLimiter).should().acquire("e:nobody@test.local", IP);
	}

	@Test
	void 없는_이메일_틀린_비밀번호_비활성_계정_실패에서는_센_시도를_돌려주지_않는다() {
		User inactive = user(Role.EMPLOYEE);
		inactive.deactivate();
		given(userRepository.findByEmail(EMAIL)).willReturn(Optional.empty(), Optional.of(user(Role.EMPLOYEE)),
				Optional.of(inactive));
		given(passwordEncoder.matches(any(), any())).willReturn(false, false, true);

		for (int i = 0; i < 3; i++) {
			assertThatThrownBy(() -> authService.loginSession(request(), IP))
					.satisfies(e -> assertCode(e, ErrorCode.LOGIN_FAILED));
		}

		then(loginAttemptLimiter).should(times(3)).acquire(any(), eq(IP));
		then(loginAttemptLimiter).should(never()).recordSuccess(any());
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
