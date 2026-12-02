package com.eduhub.global.init;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

import com.eduhub.course.domain.Course;
import com.eduhub.course.domain.CourseSession;
import com.eduhub.course.repository.CourseRepository;
import com.eduhub.course.repository.CourseSessionRepository;
import com.eduhub.enrollment.domain.Enrollment;
import com.eduhub.enrollment.domain.EnrollmentStatus;
import com.eduhub.enrollment.repository.EnrollmentRepository;
import com.eduhub.user.domain.Role;
import com.eduhub.user.domain.User;
import com.eduhub.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * local 프로필에서만 관리자·임직원 계정과 샘플 과정·회차를 만든다 (D-04).
 * 리더십 2회차는 이미 시작한 회차로, 로그인할 수 없는 임직원 4명의 확정 3·대기 1 명단을 함께 만든다 (D-48).
 * 컨트롤러 테스트가 이 데이터(과정 3개: 개발 2, 리더십 1)에 의존한다.
 */
@Component
@Profile("local")
public class LocalDataInitializer implements ApplicationRunner {

	private static final int ROSTER_CAPACITY = 3;
	private static final int ROSTER_CONFIRMED = ROSTER_CAPACITY;

	private final UserRepository userRepository;
	private final CourseRepository courseRepository;
	private final CourseSessionRepository courseSessionRepository;
	private final EnrollmentRepository enrollmentRepository;
	private final PasswordEncoder passwordEncoder;
	private final Clock clock;
	private final String adminEmail;
	private final String adminPassword;
	private final String employeeEmail;
	private final String employeePassword;
	private final String employee2Email;
	private final String employee2Password;

	public LocalDataInitializer(UserRepository userRepository,
			CourseRepository courseRepository,
			CourseSessionRepository courseSessionRepository,
			EnrollmentRepository enrollmentRepository,
			PasswordEncoder passwordEncoder,
			Clock clock,
			@Value("${eduhub.admin.email}") String adminEmail,
			@Value("${eduhub.admin.password}") String adminPassword,
			@Value("${eduhub.employee.email}") String employeeEmail,
			@Value("${eduhub.employee.password}") String employeePassword,
			@Value("${eduhub.employee2.email}") String employee2Email,
			@Value("${eduhub.employee2.password}") String employee2Password) {
		this.userRepository = userRepository;
		this.courseRepository = courseRepository;
		this.courseSessionRepository = courseSessionRepository;
		this.enrollmentRepository = enrollmentRepository;
		this.passwordEncoder = passwordEncoder;
		this.clock = clock;
		this.adminEmail = adminEmail;
		this.adminPassword = adminPassword;
		this.employeeEmail = employeeEmail;
		this.employeePassword = employeePassword;
		this.employee2Email = employee2Email;
		this.employee2Password = employee2Password;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) {
		if (userRepository.existsByEmail(adminEmail)) {
			return;
		}
		userRepository.save(User.create(adminEmail, passwordEncoder.encode(adminPassword), "교육담당자", Role.ADMIN));
		userRepository.save(User.create(employeeEmail, passwordEncoder.encode(employeePassword), "김사원", Role.EMPLOYEE));
		userRepository.save(User.create(employee2Email, passwordEncoder.encode(employee2Password), "이사원", Role.EMPLOYEE));

		LocalDate base = LocalDate.now(clock).plusWeeks(2);

		Course java = courseRepository.save(Course.create("자바 기초", "Java 문법과 객체지향 입문", "개발"));
		addSession(java, 1, base, "본사 3층 교육장", 30);
		addSession(java, 2, base.plusWeeks(1), "본사 3층 교육장", 30);

		Course spring = courseRepository.save(Course.create("스프링 부트 입문", "REST API 만들기", "개발"));
		addSession(spring, 1, base.plusDays(2), "온라인", 20);

		Course leadership = courseRepository.save(Course.create("신임 팀장 리더십", "팀 운영과 피드백", "리더십"));
		addSession(leadership, 1, base.plusDays(3), "연수원 A동", 15);

		addStartedSessionWithRoster(leadership);
	}

	/** 어제 시작한 2회차(정원 3)에 확정 3명·대기 1명을 만든다. 명단 화면 확인용이며 이 계정들은 로그인할 수 없다. */
	private void addStartedSessionWithRoster(Course leadership) {
		LocalDate yesterday = LocalDate.now(clock).minusDays(1);
		CourseSession session = courseSessionRepository.save(CourseSession.create(leadership, 2,
				LocalDateTime.of(yesterday, LocalTime.of(9, 0)),
				LocalDateTime.of(yesterday, LocalTime.of(18, 0)),
				"연수원 B동", ROSTER_CAPACITY));
		String[] names = {"박명단", "최명단", "정명단", "한명단"};
		for (int i = 0; i < names.length; i++) {
			User user = userRepository.save(User.create("roster" + (i + 1) + "@eduhub.local",
					passwordEncoder.encode(UUID.randomUUID().toString()), names[i], Role.EMPLOYEE));
			EnrollmentStatus status = EnrollmentStatus.WAITING;
			if (i < ROSTER_CONFIRMED) {
				if (!session.reserveSeat()) {
					throw new IllegalStateException("초기 데이터: 정원이 부족합니다");
				}
				status = EnrollmentStatus.CONFIRMED;
			}
			enrollmentRepository.save(Enrollment.create(user, session, status));
		}
	}

	private void addSession(Course course, int sessionNo, LocalDate date, String location, int capacity) {
		courseSessionRepository.save(CourseSession.create(course, sessionNo,
				LocalDateTime.of(date, LocalTime.of(9, 0)),
				LocalDateTime.of(date, LocalTime.of(18, 0)),
				location, capacity));
	}
}
