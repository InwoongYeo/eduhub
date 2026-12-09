package com.eduhub.user.controller;

import java.util.Set;

import com.eduhub.global.common.PageResponse;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.user.dto.AdminUserResponse;
import com.eduhub.user.service.UserAdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 사용자 목록·재활성화 (D-68). ADMIN 전용(/api/v1/admin/**, D-44).
 */
@Tag(name = "AdminUser", description = "관리자 사용자 관리")
@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserController {

	/** 정렬할 수 있는 속성. 그 밖의 속성(password 등)은 400 G001이다 (NFR-03, D-66). */
	static final Set<String> SORTABLE = Set.of("id", "name", "email");

	private final UserAdminService userAdminService;

	public AdminUserController(UserAdminService userAdminService) {
		this.userAdminService = userAdminService;
	}

	@Operation(summary = "사용자 목록 조회", description = "이름·이메일(keyword, 부분 일치)과 활성 여부(active, 생략하면 전체)로 검색하고 페이지 단위로 조회한다 (page는 0부터)")
	@GetMapping
	public PageResponse<AdminUserResponse> getUsers(
			@RequestParam(required = false) @Size(max = 100) String keyword,
			@RequestParam(required = false) Boolean active,
			@ParameterObject @PageableDefault(size = 20, sort = "id", direction = Sort.Direction.ASC) Pageable pageable) {
		if (pageable.getSort().stream().anyMatch(order -> !SORTABLE.contains(order.getProperty()))) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		return PageResponse.from(userAdminService.search(keyword, active, pageable));
	}

	@Operation(summary = "사용자 재활성화", description = "active를 true로 되돌린다. 취소된 신청은 복구하지 않는다")
	@PostMapping("/{userId}/activate")
	public AdminUserResponse activate(@PathVariable Long userId) {
		return userAdminService.activate(userId);
	}
}
