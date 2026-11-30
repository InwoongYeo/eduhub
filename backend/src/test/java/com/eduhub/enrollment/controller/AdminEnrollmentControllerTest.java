package com.eduhub.enrollment.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * FR-08 회차 명단·수료 처리 API. 시작 이후 회차는 시작 시각이 과거인 회차를 리포지토리로 저장해 만들고,
 * 시작 전 회차는 관리자 API로 만든 2099년 회차를 쓴다. 토큰은 실제 로그인으로 받는다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminEnrollmentControllerTest {

	private static final String PASSWORD = "x-test-password";
	private static final Instant BASE_TIME = Instant.now().minusSeconds(3600);

	@Autowired
	MockMvc mockMvc;

	@Autowired
	UserRepository userRepository;

	@Autowired
	CourseRepository courseRepository;

	@Autowired
	CourseSessionRepository courseSessionRepository;

	@Autowired
	EnrollmentRepository enrollmentRepository;

	@Autowired
	PasswordEncoder passwordEncoder;

	private int appliedSeq;

	@Test
	void 명단은_확정_수료_대기를_나누고_취소는_제외하며_회차_정보를_담는다() throws Exception {
		CourseSession session = startedSession(3);
		User c1 = employee();
		User c2 = employee();
		User done = employee();
		User w1 = employee();
		User w2 = employee();
		User cancelled = employee();
		cancelled(cancelled, session);
		confirmed(c1, session);
		confirmed(c2, session);
		Enrollment doneEnrollment = confirmed(done, session);
		doneEnrollment.complete();
		enrollmentRepository.saveAndFlush(doneEnrollment);
		waiting(w1, session);
		waiting(w2, session);

		mockMvc.perform(roster(session.getId(), adminToken()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.sessionId").value(session.getId()))
				.andExpect(jsonPath("$.courseTitle").value("명단 테스트"))
				.andExpect(jsonPath("$.capacity").value(3))
				.andExpect(jsonPath("$.confirmedCount").value(3))
				.andExpect(jsonPath("$.confirmed.length()").value(3))
				.andExpect(jsonPath("$.confirmed[0].employeeId").value(c1.getId()))
				.andExpect(jsonPath("$.confirmed[0].status").value("CONFIRMED"))
				.andExpect(jsonPath("$.confirmed[0].waitingNo").doesNotExist())
				.andExpect(jsonPath("$.confirmed[1].employeeId").value(c2.getId()))
				.andExpect(jsonPath("$.confirmed[2].employeeId").value(done.getId()))
				.andExpect(jsonPath("$.confirmed[2].status").value("COMPLETED"))
				.andExpect(jsonPath("$.waiting.length()").value(2))
				.andExpect(jsonPath("$.waiting[0].employeeId").value(w1.getId()))
				.andExpect(jsonPath("$.waiting[0].status").value("WAITING"))
				.andExpect(jsonPath("$.waiting[0].waitingNo").value(1))
				.andExpect(jsonPath("$.waiting[1].employeeId").value(w2.getId()))
				.andExpect(jsonPath("$.waiting[1].waitingNo").value(2));
	}

	@Test
	void 명단_조회는_임직원이면_403_G003_토큰이_없으면_401_G002_없는_회차면_404_C002이다() throws Exception {
		CourseSession session = startedSession(2);

		mockMvc.perform(roster(session.getId(), employeeToken()))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("G003"));
		mockMvc.perform(get("/api/v1/admin/sessions/{id}/roster", session.getId()))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
		mockMvc.perform(roster(999999L, adminToken()))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("C002"));
	}

	@Test
	void 경로_sessionId_형식이_틀리면_400_G001이다() throws Exception {
		mockMvc.perform(get("/api/v1/admin/sessions/abc/roster")
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken()))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("G001"));
	}

	@Test
	void 확정_두_명을_수료_처리하면_둘_다_completed이고_명단은_COMPLETED이며_확정_인원은_그대로다() throws Exception {
		CourseSession session = startedSession(2);
		User a = employee();
		User b = employee();
		confirmed(a, session);
		confirmed(b, session);
		String admin = adminToken();

		mockMvc.perform(complete(session.getId(), admin, json(a.getId(), b.getId())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.completed.length()").value(2))
				.andExpect(jsonPath("$.completed[0]").value(a.getId()))
				.andExpect(jsonPath("$.completed[1]").value(b.getId()))
				.andExpect(jsonPath("$.failed.length()").value(0));

		mockMvc.perform(roster(session.getId(), admin))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.confirmedCount").value(2))
				.andExpect(jsonPath("$.confirmed[0].status").value("COMPLETED"))
				.andExpect(jsonPath("$.confirmed[1].status").value("COMPLETED"));
	}

	@Test
	void 대기_신청없음_취소_이미수료는_각각_사유와_함께_failed로_200이다() throws Exception {
		CourseSession session = startedSession(1);
		CourseSession other = startedSession(3);
		User waitingUser = employee();
		User otherOnly = employee();
		User cancelledUser = employee();
		User completedUser = employee();
		confirmed(otherOnly, other);
		cancelled(cancelledUser, session);
		confirmed(completedUser, session);
		waiting(waitingUser, session);
		String admin = adminToken();
		mockMvc.perform(complete(session.getId(), admin, json(completedUser.getId())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.completed[0]").value(completedUser.getId()));

		mockMvc.perform(complete(session.getId(), admin,
						json(waitingUser.getId(), otherOnly.getId(), 987654321L, cancelledUser.getId(),
								completedUser.getId())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.completed.length()").value(0))
				.andExpect(jsonPath("$.failed.length()").value(5))
				.andExpect(jsonPath("$.failed[0].employeeId").value(waitingUser.getId()))
				.andExpect(jsonPath("$.failed[0].reason").value("WAITING"))
				.andExpect(jsonPath("$.failed[1].employeeId").value(otherOnly.getId()))
				.andExpect(jsonPath("$.failed[1].reason").value("NOT_ENROLLED"))
				.andExpect(jsonPath("$.failed[2].employeeId").value(987654321L))
				.andExpect(jsonPath("$.failed[2].reason").value("NOT_ENROLLED"))
				.andExpect(jsonPath("$.failed[3].employeeId").value(cancelledUser.getId()))
				.andExpect(jsonPath("$.failed[3].reason").value("CANCELLED"))
				.andExpect(jsonPath("$.failed[4].employeeId").value(completedUser.getId()))
				.andExpect(jsonPath("$.failed[4].reason").value("ALREADY_COMPLETED"));
	}

	@Test
	void 섞인_요청과_중복_ID는_한_번만_처리하고_요청_순서대로_돌려준다() throws Exception {
		CourseSession session = startedSession(1);
		User a = employee();
		User b = employee();
		confirmed(a, session);
		waiting(b, session);

		mockMvc.perform(complete(session.getId(), adminToken(),
						json(a.getId(), b.getId(), a.getId(), 987654321L)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.completed.length()").value(1))
				.andExpect(jsonPath("$.completed[0]").value(a.getId()))
				.andExpect(jsonPath("$.failed.length()").value(2))
				.andExpect(jsonPath("$.failed[0].employeeId").value(b.getId()))
				.andExpect(jsonPath("$.failed[0].reason").value("WAITING"))
				.andExpect(jsonPath("$.failed[1].employeeId").value(987654321L))
				.andExpect(jsonPath("$.failed[1].reason").value("NOT_ENROLLED"));
	}

	@Test
	void 회차_시작_전에_수료_처리하면_409_E007이다() throws Exception {
		String admin = adminToken();
		long sessionId = createFutureSession(admin);

		mockMvc.perform(complete(sessionId, admin, json(1L)))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("E007"));
	}

	@Test
	void 잘못된_요청_본문은_400_G001이다() throws Exception {
		CourseSession session = startedSession(2);
		String admin = adminToken();
		StringBuilder tooMany = new StringBuilder("{\"employeeIds\": [");
		for (int i = 1; i <= 201; i++) {
			tooMany.append(i == 1 ? "" : ",").append(i);
		}
		tooMany.append("]}");

		for (String body : new String[] {
				"{\"employeeIds\": []}",
				tooMany.toString(),
				"{}",
				"{\"employeeIds\": [1, null]}",
				"{\"employeeIds\": [0]}",
				"",
				"{\"employeeIds\": [1,"
		}) {
			mockMvc.perform(complete(session.getId(), admin, body))
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("G001"));
		}
	}

	@Test
	void 수료_처리는_임직원이면_403_G003_토큰이_없으면_401_G002_없는_회차면_404_C002이다() throws Exception {
		CourseSession session = startedSession(2);

		mockMvc.perform(complete(session.getId(), employeeToken(), json(1L)))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.code").value("G003"));
		mockMvc.perform(post("/api/v1/admin/sessions/{id}/completions", session.getId())
						.contentType(MediaType.APPLICATION_JSON).content(json(1L)))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("G002"));
		mockMvc.perform(complete(999999L, adminToken(), json(1L)))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("C002"));
	}

	@Test
	void 종료된_회차도_시작_후이면_수료_처리할_수_있다() throws Exception {
		CourseSession session = startedSession(1);
		User a = employee();
		confirmed(a, session);
		session.close();
		courseSessionRepository.saveAndFlush(session);

		mockMvc.perform(complete(session.getId(), adminToken(), json(a.getId())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.completed[0]").value(a.getId()))
				.andExpect(jsonPath("$.failed.length()").value(0));
	}

	@Test
	void 수료된_임직원의_내_신청_내역에는_COMPLETED로_보인다() throws Exception {
		CourseSession session = startedSession(1);
		User a = employee();
		confirmed(a, session);
		mockMvc.perform(complete(session.getId(), adminToken(), json(a.getId())))
				.andExpect(status().isOk());

		mockMvc.perform(get("/api/v1/me/enrollments")
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + login(a.getEmail(), PASSWORD)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].sessionId").value(session.getId()))
				.andExpect(jsonPath("$[0].status").value("COMPLETED"));
	}

	@Test
	void 임직원의_기존_수강_신청_경로는_관리자_규칙_추가_뒤에도_201이다() throws Exception {
		String admin = adminToken();
		long sessionId = createFutureSession(admin);

		mockMvc.perform(post("/api/v1/sessions/{id}/enrollments", sessionId)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + employeeToken()))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.status").value("CONFIRMED"));
	}

	/** 시작이 하루 전인 회차를 저장한다. */
	private CourseSession startedSession(int capacity) {
		Course course = courseRepository.saveAndFlush(Course.create("명단 테스트", "FR-08", "개발"));
		LocalDateTime start = LocalDateTime.now().minusDays(1);
		return courseSessionRepository.saveAndFlush(
				CourseSession.create(course, 1, start, start.plusHours(8), "본사 5층", capacity));
	}

	/** 자리를 하나 쓰고(reserveSeat) CONFIRMED 신청을 저장한다. 신청 시각은 호출 순서대로 늘어난다. */
	private Enrollment confirmed(User user, CourseSession session) {
		session.reserveSeat();
		courseSessionRepository.saveAndFlush(session);
		return enrollmentRepository.saveAndFlush(Enrollment.apply(user, session, true, nextAppliedAt()));
	}

	/** 운영의 취소와 같은 상태로 만든다: 자리를 쓰고(reserveSeat), 취소하고(cancel), 자리를 돌려준다(releaseSeat). */
	private Enrollment cancelled(User user, CourseSession session) {
		Enrollment enrollment = confirmed(user, session);
		enrollment.cancel();
		session.releaseSeat();
		courseSessionRepository.saveAndFlush(session);
		return enrollmentRepository.saveAndFlush(enrollment);
	}

	/** 운영에서 WAITING은 정원이 찼을 때만 생기므로 남은 자리가 0인지 확인한다. */
	private Enrollment waiting(User user, CourseSession session) {
		assertThat(session.getRemainingSeats()).as("대기자는 정원이 찬 뒤에만 만든다").isZero();
		return enrollmentRepository.saveAndFlush(Enrollment.apply(user, session, false, nextAppliedAt()));
	}

	private Instant nextAppliedAt() {
		return BASE_TIME.plusSeconds(++appliedSeq);
	}

	private User employee() {
		String email = "x-" + UUID.randomUUID() + "@test.local";
		return userRepository.saveAndFlush(
				User.create(email, passwordEncoder.encode(PASSWORD), "임직원X", Role.EMPLOYEE));
	}

	private static String json(Long... employeeIds) {
		StringBuilder body = new StringBuilder("{\"employeeIds\": [");
		for (int i = 0; i < employeeIds.length; i++) {
			body.append(i == 0 ? "" : ",").append(employeeIds[i]);
		}
		return body.append("]}").toString();
	}

	private MockHttpServletRequestBuilder roster(long sessionId, String token) {
		return get("/api/v1/admin/sessions/{id}/roster", sessionId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
	}

	private MockHttpServletRequestBuilder complete(long sessionId, String token, String body) {
		return post("/api/v1/admin/sessions/{id}/completions", sessionId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private String adminToken() throws Exception {
		return login("admin@eduhub.local", "local-admin-only");
	}

	private String employeeToken() throws Exception {
		return login("employee@eduhub.local", "local-employee-only");
	}

	private String login(String email, String password) throws Exception {
		String body = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(body, "$.accessToken");
	}

	/** 관리자 API로 2099년(시작 전) 회차를 만든다. */
	private long createFutureSession(String adminToken) throws Exception {
		String courseBody = mockMvc.perform(post("/api/v1/courses")
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"title\": \"시작 전\", \"description\": \"FR-08\", \"category\": \"개발\"}"))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		long courseId = JsonPath.<Number>read(courseBody, "$.id").longValue();
		String sessionBody = mockMvc.perform(post("/api/v1/courses/{id}/sessions", courseId)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"startsAt": "2099-01-10T09:00:00", "endsAt": "2099-01-10T18:00:00", "location": "본사 5층", "capacity": 2}
								"""))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.<Number>read(sessionBody, "$.id").longValue();
	}
}
