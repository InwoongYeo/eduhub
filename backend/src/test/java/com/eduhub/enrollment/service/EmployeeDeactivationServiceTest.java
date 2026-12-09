package com.eduhub.enrollment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;

import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.dto.DeactivationResponse;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class EmployeeDeactivationServiceTest {

	private static final Long ADMIN_ID = 1L;
	private static final Long USER_ID = 10L;
	private static final List<EnrollmentStatus> OPEN = List.of(EnrollmentStatus.CONFIRMED, EnrollmentStatus.WAITING);

	@Mock
	DeactivationSteps steps;
	@Mock
	EnrollmentRepository enrollmentRepository;
	@InjectMocks
	EmployeeDeactivationService service;

	@Test
	void 회차마다_정리를_부르고_결과를_합산한다() {
		given(enrollmentRepository.findSessionIdsByEmployeeIdAndStatusIn(USER_ID, OPEN))
				.willReturn(List.of(1L, 2L, 3L, 4L, 5L));
		given(steps.cleanUpSession(1L, USER_ID)).willReturn(SessionCleanup.CANCELLED_CONFIRMED);
		given(steps.cleanUpSession(2L, USER_ID)).willReturn(SessionCleanup.CANCELLED_WAITING);
		given(steps.cleanUpSession(3L, USER_ID)).willReturn(SessionCleanup.KEPT);
		given(steps.cleanUpSession(4L, USER_ID)).willReturn(SessionCleanup.KEPT);
		given(steps.cleanUpSession(5L, USER_ID)).willReturn(SessionCleanup.NONE);

		DeactivationResponse response = service.deactivate(ADMIN_ID, USER_ID);

		assertThat(response).isEqualTo(new DeactivationResponse(USER_ID, false, 1, 1, 2));
		InOrder order = inOrder(steps);
		order.verify(steps).markInactive(ADMIN_ID, USER_ID);
		order.verify(steps).cleanUpSession(1L, USER_ID);
	}

	@Test
	void 이미_비활성이어도_남은_신청을_정리한다() {
		given(enrollmentRepository.findSessionIdsByEmployeeIdAndStatusIn(USER_ID, OPEN)).willReturn(List.of(7L));
		given(steps.cleanUpSession(7L, USER_ID)).willReturn(SessionCleanup.CANCELLED_CONFIRMED);

		assertThat(service.deactivate(ADMIN_ID, USER_ID).cancelledConfirmed()).isEqualTo(1);
	}

	@Test
	void 자기_자신이면_U002이고_정리하지_않는다() {
		doThrow(new BusinessException(ErrorCode.SELF_DEACTIVATION)).when(steps).markInactive(ADMIN_ID, ADMIN_ID);

		assertThatThrownBy(() -> service.deactivate(ADMIN_ID, ADMIN_ID)).isInstanceOfSatisfying(
				BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SELF_DEACTIVATION));
		verify(steps, never()).cleanUpSession(anyLong(), anyLong());
	}

	@Test
	void 조정자에는_트랜잭션_애노테이션이_없다() throws Exception {
		assertThat(EmployeeDeactivationService.class.isAnnotationPresent(Transactional.class)).isFalse();
		assertThat(EmployeeDeactivationService.class.getMethod("deactivate", Long.class, Long.class)
				.isAnnotationPresent(Transactional.class)).isFalse();
	}

	@Test
	void 바깥_트랜잭션_안에서_부르면_아무것도_하지_않고_거절한다() {
		TransactionSynchronizationManager.setActualTransactionActive(true);
		try {
			assertThatThrownBy(() -> service.deactivate(ADMIN_ID, 10L)).isInstanceOf(IllegalStateException.class);
			verifyNoInteractions(steps, enrollmentRepository);
		} finally {
			TransactionSynchronizationManager.setActualTransactionActive(false);
		}
	}
}
