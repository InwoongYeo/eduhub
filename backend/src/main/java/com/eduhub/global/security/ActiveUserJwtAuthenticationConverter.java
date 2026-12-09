package com.eduhub.global.security;

import java.util.List;

import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * JWT 검증 뒤 요청마다 사용자를 DB에서 읽어 활성 여부와 역할을 확인한다 (D-68).
 * 비활성화·역할 변경이 토큰 만료를 기다리지 않고 바로 반영된다. 권한은 토큰의 role 클레임이 아니라 DB 역할로 만든다.
 * 없거나 비활성인 사용자는 InvalidBearerTokenException이라 기존 진입점이 401 G002로 응답한다.
 */
@Component
public class ActiveUserJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

	private final UserRepository userRepository;

	public ActiveUserJwtAuthenticationConverter(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	@Override
	public AbstractAuthenticationToken convert(Jwt jwt) {
		long userId;
		try {
			userId = Long.parseLong(jwt.getSubject());
		} catch (NumberFormatException e) {
			throw new InvalidBearerTokenException("invalid subject");
		}
		User user = userRepository.findById(userId)
				.filter(User::isActive)
				.orElseThrow(() -> new InvalidBearerTokenException("inactive"));
		List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()));
		return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
	}
}
