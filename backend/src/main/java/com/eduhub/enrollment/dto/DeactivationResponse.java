package com.eduhub.enrollment.dto;

public record DeactivationResponse(Long userId, boolean active, int cancelledConfirmed, int cancelledWaiting,
		int keptStarted) {
}
