package com.eduhub.enrollment.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** 일괄 수료 처리 요청 (FR-08). */
public record CompletionRequest(
		@Schema(description = "수료 처리할 사원 ID 목록. 1~200개, 같은 ID는 한 번만 처리한다",
				example = "[12, 15, 21]", requiredMode = Schema.RequiredMode.REQUIRED)
		@NotEmpty @Size(min = 1, max = 200) List<@NotNull @Positive Long> employeeIds) {
}
