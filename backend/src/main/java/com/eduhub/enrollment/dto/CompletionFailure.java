package com.eduhub.enrollment.dto;

import com.eduhub.enrollment.domain.CompletionFailureReason;
import io.swagger.v3.oas.annotations.media.Schema;

/** 수료 처리하지 못한 사원과 사유 (FR-08). */
public record CompletionFailure(
		@Schema(description = "사원 ID", example = "21", requiredMode = Schema.RequiredMode.REQUIRED)
		Long employeeId,
		@Schema(description = "실패 사유: NOT_ENROLLED, WAITING, CANCELLED, ALREADY_COMPLETED",
				requiredMode = Schema.RequiredMode.REQUIRED)
		CompletionFailureReason reason) {
}
