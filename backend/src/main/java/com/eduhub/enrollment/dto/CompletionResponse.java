package com.eduhub.enrollment.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 일괄 수료 처리 결과 (FR-08). 일부가 실패해도 성공한 건은 반영되고 200으로 응답한다(부분 성공).
 * 전부 실패해도 200이므로 클라이언트는 failed를 반드시 확인해야 한다.
 */
public record CompletionResponse(
		@Schema(description = "이번 요청으로 COMPLETED가 된 사원 ID. 요청 순서(중복 제거 후)",
				requiredMode = Schema.RequiredMode.REQUIRED)
		List<Long> completed,
		@Schema(description = "처리하지 않은 사원과 사유. 요청 순서(중복 제거 후). 비어 있지 않으면 일부 실패다",
				requiredMode = Schema.RequiredMode.REQUIRED)
		List<CompletionFailure> failed) {
}
