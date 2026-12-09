package com.eduhub.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 로그인 요청. 비밀번호 72자 제한은 BCrypt 입력 한도에 맞춘다 (NFR-03, D-66).
 * 이메일은 출력 가능한 ASCII만 허용한다: DB 콜레이션이 악센트·전각 표기를 같은 계정으로 해석하면
 * 시도 제한 키가 계정 유무에 따라 갈라져 잠김 여부로 계정 존재가 드러나기 때문이다 (D-70).
 */
public record LoginRequest(
		@NotBlank @Email @Size(max = 100)
		@Pattern(regexp = "^[\\x21-\\x7E]+$", message = "이메일은 영문·숫자·기호(ASCII)만 사용할 수 있습니다.") String email,
		@NotBlank @Size(max = 72) String password) {
}
