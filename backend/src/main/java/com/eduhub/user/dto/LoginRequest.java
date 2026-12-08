package com.eduhub.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 로그인 요청. 비밀번호 72자 제한은 BCrypt 입력 한도에 맞춘다 (NFR-03, D-66). */
public record LoginRequest(
		@NotBlank @Email @Size(max = 100) String email,
		@NotBlank @Size(max = 72) String password) {
}
