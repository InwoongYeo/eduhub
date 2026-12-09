package com.eduhub.user.service;

import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import com.eduhub.user.domain.User;
import com.eduhub.user.dto.AdminUserResponse;
import com.eduhub.user.repository.UserRepository;
import com.eduhub.user.repository.UserSpecifications;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 관리자 사용자 관리: 목록 검색과 재활성화 (D-68). 비활성화는 신청 정리가 있어 enrollment의
 * EmployeeDeactivationService가 맡는다.
 */
@Service
@Transactional(readOnly = true)
public class UserAdminService {

	private final UserRepository userRepository;

	public UserAdminService(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	public Page<AdminUserResponse> search(String keyword, Boolean active, Pageable pageable) {
		return userRepository.findAll(UserSpecifications.search(keyword, active), pageable)
				.map(AdminUserResponse::from);
	}

	/** 이미 활성이어도 200이다. 취소된 신청은 복구하지 않는다. */
	@Transactional
	public AdminUserResponse activate(Long userId) {
		User user = userRepository.findByIdForUpdate(userId)
				.orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
		user.activate();
		return AdminUserResponse.from(user);
	}
}
