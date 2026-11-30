package com.eduhub.course.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;

import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import org.junit.jupiter.api.Test;

class CourseSessionTest {

	private static final LocalDateTime STARTS_AT = LocalDateTime.of(2099, 1, 10, 9, 0);

	private CourseSession session(int capacity) {
		Course course = Course.create("스프링 입문", "설명", "개발");
		return CourseSession.create(course, 1, STARTS_AT, STARTS_AT.plusHours(8), "본사", capacity);
	}

	private void assertErrorCode(Runnable action, ErrorCode expected) {
		assertThatThrownBy(action::run)
				.isInstanceOfSatisfying(BusinessException.class,
						e -> assertThat(e.getErrorCode()).isEqualTo(expected));
	}

	@Test
	void 자리가_있는_동안만_확정_인원이_늘어난다() {
		CourseSession session = session(2);

		assertThat(session.reserveSeat()).isTrue();
		assertThat(session.reserveSeat()).isTrue();
		assertThat(session.reserveSeat()).isFalse();
		assertThat(session.getConfirmedCount()).isEqualTo(2);
	}

	@Test
	void 시작_1분_전까지는_신청할_수_있다() {
		assertThatCode(() -> session(1).checkEnrollable(STARTS_AT.minusMinutes(1))).doesNotThrowAnyException();
	}

	@Test
	void 시작_시각과_같으면_신청_기간_종료_E003이다() {
		assertErrorCode(() -> session(1).checkEnrollable(STARTS_AT), ErrorCode.ENROLLMENT_PERIOD_ENDED);
	}

	@Test
	void 시작_이후이면_신청_기간_종료_E003이다() {
		assertErrorCode(() -> session(1).checkEnrollable(STARTS_AT.plusMinutes(1)), ErrorCode.ENROLLMENT_PERIOD_ENDED);
	}

	@Test
	void 종료된_회차는_E002이다() {
		CourseSession session = session(1);
		session.close();

		assertErrorCode(() -> session.checkEnrollable(STARTS_AT.minusMinutes(1)), ErrorCode.SESSION_NOT_OPEN);
	}

	@Test
	void 시작_1분_전까지는_취소할_수_있다() {
		assertThatCode(() -> session(1).checkCancellable(STARTS_AT.minusMinutes(1))).doesNotThrowAnyException();
	}

	@Test
	void 시작_시각과_같으면_취소_기간_종료_E006이다() {
		assertErrorCode(() -> session(1).checkCancellable(STARTS_AT), ErrorCode.CANCEL_PERIOD_ENDED);
	}

	@Test
	void 시작_이후이면_취소_기간_종료_E006이다() {
		assertErrorCode(() -> session(1).checkCancellable(STARTS_AT.plusMinutes(1)), ErrorCode.CANCEL_PERIOD_ENDED);
	}

	@Test
	void 종료된_회차는_시작_전이어도_취소_기간_종료_E006이다() {
		CourseSession session = session(1);
		session.close();

		assertErrorCode(() -> session.checkCancellable(STARTS_AT.minusMinutes(1)), ErrorCode.CANCEL_PERIOD_ENDED);
	}

	@Test
	void 자리를_반환하면_확정_인원이_1_줄고_0이면_예외이다() {
		CourseSession session = session(2);
		session.reserveSeat();

		session.releaseSeat();

		assertThat(session.getConfirmedCount()).isZero();
		assertThatThrownBy(session::releaseSeat).isInstanceOf(IllegalStateException.class);
		assertThat(session.getConfirmedCount()).isZero();
	}

	@Test
	void 시작_1분_전에는_수료_처리할_수_없어_E007이다() {
		assertErrorCode(() -> session(1).checkCompletable(STARTS_AT.minusMinutes(1)), ErrorCode.COMPLETION_BEFORE_START);
	}

	@Test
	void 시작_시각_정각부터_수료_처리할_수_있다() {
		assertThatCode(() -> session(1).checkCompletable(STARTS_AT)).doesNotThrowAnyException();
	}

	@Test
	void 시작_이후에는_수료_처리할_수_있다() {
		assertThatCode(() -> session(1).checkCompletable(STARTS_AT.plusMinutes(1))).doesNotThrowAnyException();
	}

	@Test
	void 종료된_회차도_시작_이후면_수료_처리할_수_있다() {
		CourseSession session = session(1);
		session.close();

		assertThatCode(() -> session.checkCompletable(STARTS_AT.plusDays(1))).doesNotThrowAnyException();
	}

	private static final LocalDateTime NEW_START = STARTS_AT.plusDays(7);

	private void updateTo(CourseSession session, LocalDateTime startsAt, LocalDateTime endsAt, int capacity,
			LocalDateTime now) {
		session.update(startsAt, endsAt, "별관", capacity, now);
	}

	@Test
	void 시작_1분_전에는_미래_값으로_수정할_수_있다() {
		CourseSession session = session(5);

		session.update(NEW_START, NEW_START.plusHours(4), "별관", 10, STARTS_AT.minusMinutes(1));

		assertThat(session.getStartsAt()).isEqualTo(NEW_START);
		assertThat(session.getEndsAt()).isEqualTo(NEW_START.plusHours(4));
		assertThat(session.getLocation()).isEqualTo("별관");
		assertThat(session.getCapacity()).isEqualTo(10);
	}

	@Test
	void 시작_정각에는_수정할_수_없어_C007이고_필드는_그대로이다() {
		CourseSession session = session(5);

		assertErrorCode(() -> updateTo(session, NEW_START, NEW_START.plusHours(4), 10, STARTS_AT),
				ErrorCode.SESSION_ALREADY_STARTED);

		assertThat(session.getStartsAt()).isEqualTo(STARTS_AT);
		assertThat(session.getLocation()).isEqualTo("본사");
		assertThat(session.getCapacity()).isEqualTo(5);
	}

	@Test
	void 시작_이후에는_수정할_수_없어_C007이다() {
		assertErrorCode(
				() -> updateTo(session(5), NEW_START, NEW_START.plusHours(4), 10, STARTS_AT.plusMinutes(1)),
				ErrorCode.SESSION_ALREADY_STARTED);
	}

	@Test
	void 종료된_회차는_시작_이후여도_C004가_먼저다() {
		CourseSession session = session(5);
		session.close();

		assertErrorCode(
				() -> updateTo(session, NEW_START, NEW_START.plusHours(4), 10, STARTS_AT.plusDays(1)),
				ErrorCode.SESSION_CLOSED);
	}

	@Test
	void 시작_전_회차를_현재_이전_또는_현재_시각으로_옮기면_C008이다() {
		LocalDateTime now = STARTS_AT.minusDays(1);

		assertErrorCode(() -> updateTo(session(5), now.minusMinutes(1), now.plusHours(1), 10, now),
				ErrorCode.SESSION_START_IN_PAST);
		assertErrorCode(() -> updateTo(session(5), now, now.plusHours(1), 10, now),
				ErrorCode.SESSION_START_IN_PAST);
	}

	@Test
	void 종료가_시작보다_앞이면_과거_시작이어도_C006이_먼저다() {
		LocalDateTime now = STARTS_AT.minusDays(1);

		assertErrorCode(() -> updateTo(session(5), now.minusDays(1), now.minusDays(2), 10, now),
				ErrorCode.INVALID_SESSION_TIME);
		assertErrorCode(() -> updateTo(session(5), NEW_START, NEW_START.minusHours(1), 10, now),
				ErrorCode.INVALID_SESSION_TIME);
	}

	@Test
	void 시작_전에도_정원이_확정_인원보다_적으면_C005이다() {
		CourseSession session = session(5);
		session.reserveSeat();
		session.reserveSeat();

		assertErrorCode(() -> updateTo(session, NEW_START, NEW_START.plusHours(4), 1, STARTS_AT.minusDays(1)),
				ErrorCode.CAPACITY_BELOW_CONFIRMED);
		assertThat(session.getCapacity()).isEqualTo(5);
	}

	@Test
	void 시작_시각_검사는_1분_뒤만_통과하고_지금과_과거는_C008이다() {
		LocalDateTime now = STARTS_AT;

		assertThatCode(() -> CourseSession.validateFutureStart(now.plusMinutes(1), now)).doesNotThrowAnyException();
		assertErrorCode(() -> CourseSession.validateFutureStart(now, now), ErrorCode.SESSION_START_IN_PAST);
		assertErrorCode(() -> CourseSession.validateFutureStart(now.minusMinutes(1), now),
				ErrorCode.SESSION_START_IN_PAST);
	}

	@Test
	void 시작한_회차는_다른_규칙도_위반하는_값이어도_C007이_먼저다() {
		LocalDateTime now = STARTS_AT.plusDays(1);

		// 종료가 시작보다 앞인 값: C006이 아니라 C007
		assertErrorCode(() -> updateTo(session(5), NEW_START, NEW_START.minusHours(1), 10, now),
				ErrorCode.SESSION_ALREADY_STARTED);
		// startsAt <= now인 값: C008이 아니라 C007
		assertErrorCode(() -> updateTo(session(5), now, now.plusHours(1), 10, now),
				ErrorCode.SESSION_ALREADY_STARTED);
		assertErrorCode(() -> updateTo(session(5), now.minusDays(2), now.minusDays(1), 10, now),
				ErrorCode.SESSION_ALREADY_STARTED);
		// 정원 < 확정 인원인 값: C005가 아니라 C007
		CourseSession full = session(5);
		full.reserveSeat();
		full.reserveSeat();
		assertErrorCode(() -> updateTo(full, NEW_START, NEW_START.plusHours(4), 1, now),
				ErrorCode.SESSION_ALREADY_STARTED);
	}

	@Test
	void 시작_전_회차에서_과거_시각과_정원_부족을_함께_위반하면_C008이_먼저다() {
		LocalDateTime now = STARTS_AT.minusDays(1);
		CourseSession session = session(5);
		session.reserveSeat();
		session.reserveSeat();

		assertErrorCode(() -> updateTo(session, now.minusMinutes(1), now.plusHours(1), 1, now),
				ErrorCode.SESSION_START_IN_PAST);
	}

	@Test
	void 종료되고_시작도_지났으면_E002가_먼저다() {
		CourseSession session = session(1);
		session.close();

		assertErrorCode(() -> session.checkEnrollable(STARTS_AT.plusDays(1)), ErrorCode.SESSION_NOT_OPEN);
	}
}
