package com.eduhub.course.domain;

/**
 * 회차 수정이 성공한 뒤 같은 트랜잭션·같은 스레드에서 발행하는 이벤트 (D-41).
 * {@code session}은 회차 행 잠금을 쥔 영속 엔티티이므로 리스너는 그 트랜잭션 안에서만 쓴다.
 * {@code course}는 {@code enrollment}를 모른다(계층 규칙). 구독은 {@code enrollment} 쪽 리스너가 한다.
 */
public record SessionUpdatedEvent(CourseSession session) {
}
