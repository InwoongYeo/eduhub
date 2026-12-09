package com.eduhub.user.dto;

import java.time.Instant;

import com.eduhub.user.domain.User;

/** 관리자 사용자 목록·재활성화 응답. 비밀번호는 담지 않는다 (NFR-03). */
public record AdminUserResponse(Long id, String email, String name, String role, boolean active, Instant createdAt) {

	public static AdminUserResponse from(User user) {
		return new AdminUserResponse(user.getId(), user.getEmail(), user.getName(), user.getRole().name(),
				user.isActive(), user.getCreatedAt());
	}
}
