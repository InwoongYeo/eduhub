package com.eduhub.enrollment.controller;

import com.eduhub.enrollment.dto.CompletionRequest;
import com.eduhub.enrollment.dto.CompletionResponse;
import com.eduhub.enrollment.dto.RosterResponse;
import com.eduhub.enrollment.service.CompletionService;
import com.eduhub.enrollment.service.RosterService;
import com.eduhub.global.error.ErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 회차 명단 조회와 수료 처리 (FR-08). ADMIN만 호출할 수 있다 (SecurityConfig, D-44).
 */
@Tag(name = "Admin Enrollment", description = "관리자 회차 명단·수료 처리 (FR-08)")
@RestController
@RequestMapping("/api/v1/admin/sessions/{sessionId}")
public class AdminEnrollmentController {

	private final RosterService rosterService;
	private final CompletionService completionService;

	public AdminEnrollmentController(RosterService rosterService, CompletionService completionService) {
		this.rosterService = rosterService;
		this.completionService = completionService;
	}

	@Operation(summary = "회차 명단 조회",
			description = "회차 정보와 확정·수료자(confirmed), 대기자(waiting)를 신청순으로 돌려준다. 대기자에는 대기 순번(waitingNo)을 담는다. 취소한 신청은 제외하며 페이지 없이 전체를 돌려준다")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "조회 성공"),
			@ApiResponse(responseCode = "401", description = "인증 실패",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = "관리자가 아님",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "회차가 없음",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	})
	@GetMapping("/roster")
	public RosterResponse roster(@PathVariable Long sessionId) {
		return rosterService.getRoster(sessionId);
	}

	@Operation(summary = "수료 일괄 처리",
			description = "확정(CONFIRMED) 신청을 수료(COMPLETED)로 바꾼다. 사원 ID는 1~200개이고 중복은 한 번만 처리한다. "
					+ "일부가 실패해도 성공한 건은 반영하고 200을 돌려주므로, 응답의 failed에서 처리되지 않은 사원과 사유를 반드시 확인한다. "
					+ "회차 시작 시각 이후에만 처리할 수 있다")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "처리 완료 (일부 또는 전부 실패해도 200, failed 확인)"),
			@ApiResponse(responseCode = "400", description = "요청 본문이 올바르지 않음",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
			@ApiResponse(responseCode = "401", description = "인증 실패",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = "관리자가 아님",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "회차가 없음",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class))),
			@ApiResponse(responseCode = "409", description = "회차 시작 전",
					content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
	})
	@PostMapping("/completions")
	public CompletionResponse complete(@PathVariable Long sessionId,
			@Valid @RequestBody CompletionRequest request) {
		return completionService.complete(sessionId, request.employeeIds());
	}
}
