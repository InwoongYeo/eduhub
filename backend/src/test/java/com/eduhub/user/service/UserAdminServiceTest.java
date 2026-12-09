package com.eduhub.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.util.Optional;

import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.dto.AdminUserResponse;
import com.eduhub.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class UserAdminServiceTest {

	@Mock
	UserRepository userRepository;

	@InjectMocks
	UserAdminService service;

	@Test
	void 비활성_사용자를_재활성화하면_active가_true가_된다() {
		User user = User.create("a@eduhub.local", "encoded", "김사원", Role.EMPLOYEE);
		user.deactivate();
		given(userRepository.findByIdForUpdate(5L)).willReturn(Optional.of(user));

		AdminUserResponse response = service.activate(5L);

		assertThat(user.isActive()).isTrue();
		assertThat(response.active()).isTrue();
		assertThat(response.role()).isEqualTo("EMPLOYEE");
	}

	@Test
	void 이미_활성인_사용자를_재활성화해도_성공한다() {
		User user = User.create("a@eduhub.local", "encoded", "김사원", Role.EMPLOYEE);
		given(userRepository.findByIdForUpdate(5L)).willReturn(Optional.of(user));

		assertThat(service.activate(5L).active()).isTrue();
	}

	@Test
	void 없는_사용자를_재활성화하면_U001이다() {
		given(userRepository.findByIdForUpdate(99L)).willReturn(Optional.empty());

		assertThatThrownBy(() -> service.activate(99L))
				.isInstanceOfSatisfying(BusinessException.class,
						e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND));
	}
}
