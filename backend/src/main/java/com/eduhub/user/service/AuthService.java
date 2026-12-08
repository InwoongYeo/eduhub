package com.eduhub.user.service;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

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
	/** 사용자가 없거나 비활성일 때도 같은 비용의 비밀번호 비교를 하기 위한 해시 (NFR-03, D-66). */
	private final String timingEqualizerHash;

	public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder,
			JwtTokenProvider jwtTokenProvider) {
		this.userRepository = userRepository;
		this.passwordEncoder = passwordEncoder;
		this.jwtTokenProvider = jwtTokenProvider;
		this.timingEqualizerHash = passwordEncoder.encode("timing-equalizer-" + UUID.randomUUID());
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

	/**
	 * 이메일이 없거나, 비밀번호가 틀리거나, 비활성 계정이면 같은 오류(LOGIN_FAILED)를 낸다.
	 * 응답 시간으로 계정 존재 여부가 드러나지 않도록 비밀번호 비교는 어느 경우에나 한 번 한다 (NFR-03, D-66).
	 */
	private User authenticate(LoginRequest request) {
		Optional<User> found = userRepository.findByEmail(request.email());
		String hash = found.map(User::getPassword).orElse(timingEqualizerHash);
		boolean passwordMatches = passwordEncoder.matches(request.password(), hash);
		return found.filter(User::isActive)
				.filter(u -> passwordMatches)
				.orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_FAILED));
	}
}
