package com.eduhub.user.service;

import java.time.Duration;

import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.global.security.JwtTokenProvider;
import com.eduhub.user.domain.User;
import com.eduhub.user.dto.LoginRequest;
import com.eduhub.user.dto.SessionUserResponse;
import com.eduhub.user.dto.TokenResponse;
import com.eduhub.user.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 로그인과 토큰 발급 (D-06). 회원가입은 없다: 계정은 관리자가 준비한다.
 */
@Service
@Transactional(readOnly = true)
public class AuthService {

	private final UserRepository userRepository;
	private final PasswordEncoder passwordEncoder;
	private final JwtTokenProvider jwtTokenProvider;

	public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder,
			JwtTokenProvider jwtTokenProvider) {
		this.userRepository = userRepository;
		this.passwordEncoder = passwordEncoder;
		this.jwtTokenProvider = jwtTokenProvider;
	}

	/** 쿠키 세션 로그인의 결과: 본문용 사용자 정보와 쿠키에 담을 토큰·만료 (D-49). */
	public record SessionLogin(SessionUserResponse user, String accessToken, Duration expiresIn) {
	}

	public TokenResponse login(LoginRequest request) {
		User user = authenticate(request);
		return TokenResponse.bearer(jwtTokenProvider.issue(user), jwtTokenProvider.expiresInSeconds());
	}

	public SessionLogin loginSession(LoginRequest request) {
		User user = authenticate(request);
		return new SessionLogin(SessionUserResponse.from(user), jwtTokenProvider.issue(user),
				Duration.ofSeconds(jwtTokenProvider.expiresInSeconds()));
	}

	/** 토큰은 유효하지만 사용자가 없거나 비활성이면 로그인이 필요한 것으로 본다. */
	public SessionUserResponse me(Long userId) {
		return userRepository.findById(userId)
				.filter(User::isActive)
				.map(SessionUserResponse::from)
				.orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
	}

	/** 이메일이 없거나, 비밀번호가 틀리거나, 비활성 계정이면 같은 오류(LOGIN_FAILED)를 낸다. */
	private User authenticate(LoginRequest request) {
		return userRepository.findByEmail(request.email())
				.filter(User::isActive)
				.filter(u -> passwordEncoder.matches(request.password(), u.getPassword()))
				.orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_FAILED));
	}
}
