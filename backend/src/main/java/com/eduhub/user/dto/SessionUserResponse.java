package com.eduhub.user.dto;

import com.eduhub.user.domain.User;

/**
 * 쿠키 세션의 로그인·내 정보 응답 (D-49). 토큰은 본문에 담지 않는다.
 */
public record SessionUserResponse(Long employeeId, String name, String role) {

	public static SessionUserResponse from(User user) {
		return new SessionUserResponse(user.getId(), user.getName(), user.getRole().name());
	}
}
