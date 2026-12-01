package com.eduhub.course.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.domain.CourseStatus;
import com.eduhub.course.domain.SessionStatus;
import com.eduhub.course.domain.SessionUpdatedEvent;
import com.eduhub.course.dto.CourseRequest;
import com.eduhub.course.dto.SessionRequest;
import com.eduhub.course.dto.SessionResponse;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.global.error.BusinessException;
import com.eduhub.global.error.ErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class CourseAdminServiceTest {

	@Mock
	CourseRepository courseRepository;

	@Mock
	CourseSessionRepository courseSessionRepository;

	@Mock
	ApplicationEventPublisher events;

	CourseAdminService courseAdminService;

	private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
	private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 16, 10, 0);

	private final LocalDateTime start = LocalDateTime.of(2099, 12, 1, 9, 0);

	@BeforeEach
	void setUp() {
		Clock clock = Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL);
		courseAdminService = new CourseAdminService(courseRepository, courseSessionRepository, clock, events);
	}

	@Test
	void 회차_번호는_현재_최대_번호_다음으로_정해진다() {
		Course course = Course.create("자바 기초", "입문", "개발");
		given(courseRepository.findByIdForUpdate(1L)).willReturn(Optional.of(course));
		given(courseSessionRepository.findMaxSessionNo(1L)).willReturn(2);
		given(courseSessionRepository.save(any(CourseSession.class))).willAnswer(inv -> inv.getArgument(0));

		SessionResponse result = courseAdminService.addSession(1L,
				new SessionRequest(start, start.plusHours(8), "본사", 30));

		assertThat(result.sessionNo()).isEqualTo(3);
		assertThat(result.remainingSeats()).isEqualTo(30);
		assertThat(result.status()).isEqualTo(SessionStatus.OPEN);
	}

	@Test
	void 과정을_종료하면_회차도_모두_종료된다() {
		Course course = Course.create("자바 기초", "입문", "개발");
		CourseSession s1 = CourseSession.create(course, 1, start, start.plusHours(8), "본사", 30);
		CourseSession s2 = CourseSession.create(course, 2, start.plusDays(7), start.plusDays(7).plusHours(8), "본사", 30);
		given(courseRepository.findByIdForUpdate(1L)).willReturn(Optional.of(course));
		given(courseSessionRepository.findByCourseIdForUpdate(1L)).willReturn(List.of(s1, s2));

		courseAdminService.closeCourse(1L);

		assertThat(course.getStatus()).isEqualTo(CourseStatus.CLOSED);
		assertThat(List.of(s1, s2)).extracting(CourseSession::getStatus).containsOnly(SessionStatus.CLOSED);
	}

	@Test
	void 종료된_과정은_수정하거나_회차를_추가할_수_없다() {
		Course course = Course.create("자바 기초", "입문", "개발");
		course.close();
		given(courseRepository.findByIdForUpdate(1L)).willReturn(Optional.of(course));

		assertErrorCode(() -> courseAdminService.updateCourse(1L, new CourseRequest("새 제목", null, "개발")),
				ErrorCode.COURSE_CLOSED);
		assertErrorCode(() -> courseAdminService.addSession(1L, new SessionRequest(start, start.plusHours(8), "본사", 30)),
				ErrorCode.COURSE_CLOSED);
	}

	@Test
	void 종료된_회차는_수정할_수_없다() {
		CourseSession session = CourseSession.create(Course.create("자바 기초", "입문", "개발"),
				1, start, start.plusHours(8), "본사", 30);
		session.close();
		given(courseSessionRepository.findByIdForUpdate(1L)).willReturn(Optional.of(session));

		assertErrorCode(() -> courseAdminService.updateSession(1L, new SessionRequest(start, start.plusHours(8), "본사", 40)),
				ErrorCode.SESSION_CLOSED);
	}

	@Test
	void 종료_시각이_시작_시각보다_앞서면_회차를_만들_수_없다() {
		Course course = Course.create("자바 기초", "입문", "개발");
		given(courseRepository.findByIdForUpdate(1L)).willReturn(Optional.of(course));

		assertErrorCode(() -> courseAdminService.addSession(1L, new SessionRequest(start, start.minusHours(1), "본사", 30)),
				ErrorCode.INVALID_SESSION_TIME);
	}

	@Test
	void 없는_회차를_수정하면_SESSION_NOT_FOUND_예외가_난다() {
		given(courseSessionRepository.findByIdForUpdate(9L)).willReturn(Optional.empty());

		assertErrorCode(() -> courseAdminService.updateSession(9L, new SessionRequest(start, start.plusHours(8), "본사", 30)),
				ErrorCode.SESSION_NOT_FOUND);
	}

	@Test
	void 시작한_회차를_수정하면_SESSION_ALREADY_STARTED_예외가_난다() {
		LocalDateTime started = NOW.minusMinutes(1);
		CourseSession session = CourseSession.create(Course.create("자바 기초", "입문", "개발"),
				1, started, started.plusHours(8), "본사", 30);
		given(courseSessionRepository.findByIdForUpdate(1L)).willReturn(Optional.of(session));

		assertErrorCode(() -> courseAdminService.updateSession(1L, new SessionRequest(start, start.plusHours(8), "본사", 40)),
				ErrorCode.SESSION_ALREADY_STARTED);
		assertThat(session.getCapacity()).isEqualTo(30);
	}

	@Test
	void 고정_Clock_기준으로_시작_전인_회차는_수정할_수_있다() {
		LocalDateTime startsSoon = NOW.plusMinutes(1);
		CourseSession session = CourseSession.create(Course.create("자바 기초", "입문", "개발"),
				1, startsSoon, startsSoon.plusHours(8), "본사", 30);
		given(courseSessionRepository.findByIdForUpdate(1L)).willReturn(Optional.of(session));

		SessionResponse result = courseAdminService.updateSession(1L,
				new SessionRequest(start, start.plusHours(8), "별관", 40));

		assertThat(result.location()).isEqualTo("별관");
		assertThat(session.getCapacity()).isEqualTo(40);
	}

	@Test
	void 시작_시각이_정각_현재인_회차는_수정할_수_없다() {
		CourseSession session = CourseSession.create(Course.create("자바 기초", "입문", "개발"),
				1, NOW, NOW.plusHours(8), "본사", 30);
		given(courseSessionRepository.findByIdForUpdate(1L)).willReturn(Optional.of(session));

		assertErrorCode(() -> courseAdminService.updateSession(1L, new SessionRequest(start, start.plusHours(8), "본사", 40)),
				ErrorCode.SESSION_ALREADY_STARTED);
	}

	@Test
	void 과거_시각으로_회차를_추가하면_SESSION_START_IN_PAST_예외가_나고_저장하지_않는다() {
		Course course = Course.create("자바 기초", "입문", "개발");
		given(courseRepository.findByIdForUpdate(1L)).willReturn(Optional.of(course));
		LocalDateTime past = NOW.minusDays(1);

		assertErrorCode(() -> courseAdminService.addSession(1L, new SessionRequest(past, past.plusHours(8), "본사", 30)),
				ErrorCode.SESSION_START_IN_PAST);
		verify(courseSessionRepository, never()).save(any(CourseSession.class));
	}

	@Test
	void 과정이_없으면_과거_시각이어도_COURSE_NOT_FOUND가_먼저다() {
		given(courseRepository.findByIdForUpdate(9L)).willReturn(Optional.empty());
		LocalDateTime past = NOW.minusDays(1);

		assertErrorCode(() -> courseAdminService.addSession(9L, new SessionRequest(past, past.plusHours(8), "본사", 30)),
				ErrorCode.COURSE_NOT_FOUND);
		verify(courseSessionRepository, never()).save(any(CourseSession.class));
	}

	@Test
	void 종료된_과정에_과거_시각으로_회차를_추가하면_COURSE_CLOSED가_아니라_SESSION_START_IN_PAST가_나온다() {
		Course course = Course.create("자바 기초", "입문", "개발");
		course.close();
		given(courseRepository.findByIdForUpdate(1L)).willReturn(Optional.of(course));
		LocalDateTime past = NOW.minusDays(1);

		assertErrorCode(() -> courseAdminService.addSession(1L, new SessionRequest(past, past.plusHours(8), "본사", 30)),
				ErrorCode.SESSION_START_IN_PAST);
		verify(courseSessionRepository, never()).save(any(CourseSession.class));
	}

	@Test
	void 과거_시각이면서_종료가_시작보다_앞서면_INVALID_SESSION_TIME이_아니라_SESSION_START_IN_PAST가_나온다() {
		// 회차 추가는 C008이 C006보다 먼저다. 수정은 C006이 먼저라서 다르다 (D-45 ③).
		Course course = Course.create("자바 기초", "입문", "개발");
		given(courseRepository.findByIdForUpdate(1L)).willReturn(Optional.of(course));
		LocalDateTime past = NOW.minusDays(1);

		assertErrorCode(() -> courseAdminService.addSession(1L, new SessionRequest(past, past.minusHours(1), "본사", 30)),
				ErrorCode.SESSION_START_IN_PAST);
		verify(courseSessionRepository, never()).save(any(CourseSession.class));
	}

	@Test
	void 회차_수정에_성공하면_그_회차로_이벤트를_한_번_발행한다() {
		CourseSession session = CourseSession.create(Course.create("자바 기초", "입문", "개발"),
				1, start, start.plusHours(8), "본사", 30);
		given(courseSessionRepository.findByIdForUpdate(1L)).willReturn(Optional.of(session));

		courseAdminService.updateSession(1L, new SessionRequest(start, start.plusHours(8), "별관", 40));

		ArgumentCaptor<SessionUpdatedEvent> captor = ArgumentCaptor.forClass(SessionUpdatedEvent.class);
		verify(events, times(1)).publishEvent(captor.capture());
		assertThat(captor.getValue().session()).isSameAs(session);
	}

	@Test
	void 수정에_실패하면_이벤트를_발행하지_않는다() {
		Course course = Course.create("자바 기초", "입문", "개발");
		// C005 정원 < 확정 인원
		CourseSession full = CourseSession.create(course, 1, start, start.plusHours(8), "본사", 5);
		full.reserveSeat();
		full.reserveSeat();
		given(courseSessionRepository.findByIdForUpdate(1L)).willReturn(Optional.of(full));
		assertErrorCode(() -> courseAdminService.updateSession(1L, new SessionRequest(start, start.plusHours(8), "본사", 1)),
				ErrorCode.CAPACITY_BELOW_CONFIRMED);
		// C004 종료된 회차
		CourseSession closed = CourseSession.create(course, 2, start, start.plusHours(8), "본사", 5);
		closed.close();
		given(courseSessionRepository.findByIdForUpdate(2L)).willReturn(Optional.of(closed));
		assertErrorCode(() -> courseAdminService.updateSession(2L, new SessionRequest(start, start.plusHours(8), "본사", 9)),
				ErrorCode.SESSION_CLOSED);
		// C002 없는 회차
		given(courseSessionRepository.findByIdForUpdate(9L)).willReturn(Optional.empty());
		assertErrorCode(() -> courseAdminService.updateSession(9L, new SessionRequest(start, start.plusHours(8), "본사", 9)),
				ErrorCode.SESSION_NOT_FOUND);
		// C007 시작한 회차
		LocalDateTime started = NOW.minusMinutes(1);
		CourseSession startedSession = CourseSession.create(course, 3, started, started.plusHours(8), "본사", 5);
		given(courseSessionRepository.findByIdForUpdate(3L)).willReturn(Optional.of(startedSession));
		assertErrorCode(() -> courseAdminService.updateSession(3L, new SessionRequest(start, start.plusHours(8), "본사", 9)),
				ErrorCode.SESSION_ALREADY_STARTED);
		// C008 과거 시각으로 수정
		CourseSession open = CourseSession.create(course, 4, start, start.plusHours(8), "본사", 5);
		given(courseSessionRepository.findByIdForUpdate(4L)).willReturn(Optional.of(open));
		LocalDateTime past = NOW.minusDays(1);
		assertErrorCode(() -> courseAdminService.updateSession(4L, new SessionRequest(past, past.plusHours(8), "본사", 9)),
				ErrorCode.SESSION_START_IN_PAST);

		verify(events, never()).publishEvent(any());
	}

	@Test
	void 회차_추가와_종료는_이벤트를_발행하지_않는다() {
		Course course = Course.create("자바 기초", "입문", "개발");
		given(courseRepository.findByIdForUpdate(1L)).willReturn(Optional.of(course));
		given(courseSessionRepository.findMaxSessionNo(1L)).willReturn(0);
		given(courseSessionRepository.save(any(CourseSession.class))).willAnswer(inv -> inv.getArgument(0));
		CourseSession session = CourseSession.create(course, 1, start, start.plusHours(8), "본사", 30);
		given(courseSessionRepository.findByIdForUpdate(1L)).willReturn(Optional.of(session));

		courseAdminService.addSession(1L, new SessionRequest(start, start.plusHours(8), "본사", 30));
		courseAdminService.closeSession(1L);

		verify(events, never()).publishEvent(any());
	}

	private static void assertErrorCode(ThrowingCallable call, ErrorCode expected) {
		assertThatThrownBy(call)
				.isInstanceOf(BusinessException.class)
				.extracting(e -> ((BusinessException) e).getErrorCode())
				.isEqualTo(expected);
	}
}
