package com.eduhub.enrollment.controller;

import com.eduhub.enrollment.dto.DeactivationResponse;
import com.eduhub.enrollment.service.EmployeeDeactivationService;
import com.eduhub.global.security.CurrentUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 사용자 비활성화 (D-68). user 패키지가 enrollment를 참조하지 않도록 enrollment에 둔다.
 */
@Tag(name = "AdminUser", description = "관리자 사용자 관리")
@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminDeactivationController {

	private final EmployeeDeactivationService deactivationService;

	public AdminDeactivationController(EmployeeDeactivationService deactivationService) {
		this.deactivationService = deactivationService;
	}

	@Operation(summary = "사용자 비활성화",
			description = "active를 false로 바꾸고 시작 전 회차의 확정·대기 신청을 취소한다(빈자리는 승급). 시작했거나 종료된 회차의 신청은 그대로 둔다. 이미 비활성이어도 정리를 다시 한다. 중간에 실패하면 같은 요청을 다시 보내면 남은 신청을 마저 정리한다")
	@PostMapping("/{userId}/deactivate")
	public DeactivationResponse deactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable Long userId) {
		return deactivationService.deactivate(CurrentUser.from(jwt).employeeId(), userId);
	}
}
