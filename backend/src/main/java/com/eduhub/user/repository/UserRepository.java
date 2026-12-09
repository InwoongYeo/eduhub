package com.eduhub.user.repository;

import java.util.Optional;

import com.eduhub.user.domain.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long>, JpaSpecificationExecutor<User> {

	Optional<User> findByEmail(String email);

	boolean existsByEmail(String email);

	/** 비활성화가 사용자 행을 쓰기 잠금으로 읽는다 (D-68). 같은 사용자를 두 관리자가 동시에 비활성화해도 직렬화된다. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select u from User u where u.id = :id")
	Optional<User> findByIdForUpdate(@Param("id") Long id);

	/**
	 * 신청(enroll)이 회차 잠금 뒤 사용자 행을 공유 잠금(FOR SHARE)으로 읽는다 (D-68). 비활성화(FOR UPDATE)와
	 * 서로 기다리게 해, 비활성화 뒤에 신청이 커밋되는 틈을 닫는다.
	 */
	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("select u from User u where u.id = :id")
	Optional<User> findByIdForShare(@Param("id") Long id);
}
