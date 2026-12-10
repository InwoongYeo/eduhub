package com.eduhub;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.simpleNameEndingWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaEnumConstant;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.service.annotation.DeleteExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PatchExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.annotation.PutExchange;

/**
 * 아키텍처 규칙 (NFR-07, D-75). 규칙의 근거와 목록은 docs/design/architecture-rules.md.
 *
 * <p>규칙: A1~A6 도메인 의존 방향, L1~L3 계층·엔티티, L4 컨트롤러 경로(@Controller 전체, @HttpExchange 포함),
 * L5 비동기·커밋 뒤 리스너(메타 포함), L6 비활성화 조정자 트랜잭션(메타 포함), L7 함수형 엔드포인트,
 * L8 잠금 밖 실행 수단(TransactionSynchronizationManager는 registerSynchronization 호출만 금지, 상태 조회는 D-68 방어 검사라 허용), L9 컨트롤러 트랜잭션, L10 @EventListener의 MANDATORY 트랜잭션.
 *
 * <p>알려진 예외 (규칙 코드에 반영됨):
 *
 * <pre>
 * | 위치                                              | 의존                                       | 처리                               |
 * |---------------------------------------------------|--------------------------------------------|------------------------------------|
 * | dto                                               | 같은 도메인 repository의 *Row(record 등)   | 허용 (Q2)                          |
 * | global.init                                       | user·course·enrollment의 domain·repository | 전용 규칙으로 이것만 허용          |
 * | global.security (두 클래스, 아래 참고)           | user.domain, user.repository               | A6에서 이 두 클래스만 허용 (D-68)  |
 *   두 클래스: ActiveUserJwtAuthenticationConverter, JwtTokenProvider
 * | enrollment -> notification.service                | NotificationService.record 등              | A5에서 허용 (D-42)                 |
 * </pre>
 *
 * <p>검사하지 않는 것(한계): new Thread·parallelStream·java.util.Timer, ApplicationListener 인터페이스 구현 리스너(L10은
 * @EventListener만 본다), WebMvcConfigurer#addViewControllers·서블릿 등록, 상속받은 매핑, 매핑 애너테이션(@RequestMapping·
 * @HttpExchange 계열)의 메타 부착(합성 애너테이션).
 * notification에 dto 패키지가 생기면 dtoRepositoryRule의 도메인 목록에 추가한다.
 *
 * <p>새 예외는 설계 docs/design/architecture-rules.md를 고친 뒤 추가한다.
 */
@AnalyzeClasses(packages = "com.eduhub", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

	private static final String BASE = "com.eduhub.";
	private static final List<String> DOMAINS = List.of("user", "course", "enrollment", "notification");
	private static final String API_PREFIX = "/api/v1";

	/** A6 예외: 사용자 조회(D-68)를 위해 user.domain·user.repository를 읽는 global.security 클래스 */
	private static final List<String> SECURITY_USER_READERS = List.of(
			"com.eduhub.global.security.ActiveUserJwtAuthenticationConverter",
			"com.eduhub.global.security.JwtTokenProvider");

	private static final String SPRING_TX = "org.springframework.transaction.annotation.Transactional";
	private static final String JAKARTA_TX = "jakarta.transaction.Transactional";

	/** @Controller가 (메타로) 붙은 클래스. @RestController도 포함 (global.health 포함) */
	private static final DescribedPredicate<JavaClass> ANNOTATED_CONTROLLER =
			DescribedPredicate.describe(
					"meta-annotated with @Controller", c -> c.isMetaAnnotatedWith(Controller.class));

	/** 컨트롤러: @Controller 클래스 또는 ..controller.. 패키지 클래스 (L1·L3·L9) */
	private static final DescribedPredicate<JavaClass> CONTROLLER =
			ANNOTATED_CONTROLLER.or(resideInAPackage("..controller.."));

	/** L4 경로 검사 대상 매핑 애너테이션 (서버 매핑과 @HttpExchange 계열) */
	private static final List<Class<? extends Annotation>> MAPPINGS = List.of(
			RequestMapping.class,
			GetMapping.class,
			PostMapping.class,
			PutMapping.class,
			PatchMapping.class,
			DeleteMapping.class,
			HttpExchange.class,
			GetExchange.class,
			PostExchange.class,
			PutExchange.class,
			PatchExchange.class,
			DeleteExchange.class);

	// ---------------------------------------------------------------- A 규칙: 도메인 의존 방향

	@ArchTest
	static final ArchRule 도메인_패키지_사이에_순환이_없다 = slices()
			.matching("com.eduhub.(user|course|enrollment|notification)..")
			.should()
			.beFreeOfCycles()
			.because("NFR-07: 도메인 사이 순환 의존을 막는다");

	@ArchTest
	static final ArchRule 과정은_수강신청과_알림을_참조하지_않는다 = noClasses()
			.that()
			.resideInAPackage("com.eduhub.course..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage("com.eduhub.enrollment..", "com.eduhub.notification..")
			.because("D-41: course 변경은 동기 이벤트로만 enrollment에 전달한다");

	@ArchTest
	static final ArchRule 사용자는_다른_도메인을_참조하지_않는다 = noClasses()
			.that()
			.resideInAPackage("com.eduhub.user..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage("com.eduhub.course..", "com.eduhub.enrollment..", "com.eduhub.notification..")
			.because("현재 구조 고정: user는 다른 도메인에 의존하지 않는다");

	@ArchTest
	static final ArchRule 알림은_수강신청을_참조하지_않고_사용자와_과정은_도메인만_읽는다 = CompositeArchRule.of(noClasses()
					.that()
					.resideInAPackage("com.eduhub.notification..")
					.should()
					.dependOnClassesThat()
					.resideInAPackage("com.eduhub.enrollment..")
					.because("D-42: notification은 enrollment를 참조하지 않는다"))
			.and(noClasses()
					.that()
					.resideInAPackage("com.eduhub.notification..")
					.should()
					.dependOnClassesThat(domainOtherThanDomainPackage("user"))
					.because("D-42: notification은 user의 domain만 읽는다"))
			.and(noClasses()
					.that()
					.resideInAPackage("com.eduhub.notification..")
					.should()
					.dependOnClassesThat(domainOtherThanDomainPackage("course"))
					.because("D-42: notification은 course의 domain만 읽는다"));

	@ArchTest
	static final ArchRule 다른_도메인의_컨트롤러_dto_서비스를_참조하지_않는다 = otherDomainSurfaceRule();

	@ArchTest
	static final ArchRule 공통_패키지는_도메인을_참조하지_않는다 = CompositeArchRule.of(noClasses()
					.that()
					.resideInAPackage("com.eduhub.global..")
					.and()
					.resideOutsideOfPackages("com.eduhub.global.init..")
					.and()
					.doNotHaveFullyQualifiedName(SECURITY_USER_READERS.get(0))
					.and()
					.doNotHaveFullyQualifiedName(SECURITY_USER_READERS.get(1))
					.should()
					.dependOnClassesThat()
					.resideInAnyPackage(domainPackages())
					.because("공통 계층은 도메인에 의존하지 않는다 (예외: global.init, global.security의 두 클래스)"))
			.and(noClasses()
					.that()
					.resideInAPackage("com.eduhub.global.init..")
					.should()
					.dependOnClassesThat(resideInAnyPackage(domainPackages())
							.and(not(resideInAnyPackage(
									"com.eduhub.user.domain..", "com.eduhub.user.repository..",
									"com.eduhub.course.domain..", "com.eduhub.course.repository..",
									"com.eduhub.enrollment.domain..", "com.eduhub.enrollment.repository.."))))
					.because("초기 데이터는 user·course·enrollment의 domain·repository만 쓴다 (설계 2-3)"))
			.and(noClasses()
					.that()
					.haveFullyQualifiedName(SECURITY_USER_READERS.get(0))
					.or()
					.haveFullyQualifiedName(SECURITY_USER_READERS.get(1))
					.should()
					.dependOnClassesThat(resideInAnyPackage(domainPackages())
							.and(not(resideInAnyPackage("com.eduhub.user.domain..", "com.eduhub.user.repository.."))))
					.because("D-68: 두 클래스는 사용자 조회를 위해 user.domain·user.repository만 쓴다"));

	// ---------------------------------------------------------------- L 규칙: 계층

	@ArchTest
	static final ArchRule 호출_방향은_컨트롤러_서비스_리포지토리이다 = CompositeArchRule.of(noClasses()
					.that(CONTROLLER)
					.should()
					.dependOnClassesThat()
					.resideInAPackage("..repository..")
					.because("backend/CLAUDE.md: controller는 service를 거쳐 repository를 쓴다"))
			.and(noClasses()
					.that()
					.resideInAPackage("..service..")
					.should()
					.dependOnClassesThat()
					.resideInAPackage("..controller..")
					.because("backend/CLAUDE.md: service는 controller를 참조하지 않는다"))
			.and(noClasses()
					.that()
					.resideInAPackage("..repository..")
					.should()
					.dependOnClassesThat()
					.resideInAnyPackage("..service..", "..controller..")
					.because("backend/CLAUDE.md: repository는 service·controller를 참조하지 않는다"));

	@ArchTest
	static final ArchRule dto는_같은_도메인_리포지토리의_Row_투영_타입만_참조한다 = dtoRepositoryRule();

	@ArchTest
	static final ArchRule 도메인_패키지는_컨트롤러_서비스_dto를_참조하지_않는다 = noClasses()
			.that()
			.resideInAPackage("..domain..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage("..controller..", "..service..", "..dto..")
			.because("backend/CLAUDE.md: 엔티티(domain)는 상위 계층에 의존하지 않는다");

	@ArchTest
	static final ArchRule 컨트롤러는_엔티티에_의존하지_않는다 = noClasses()
			.that(CONTROLLER)
			.should()
			.dependOnClassesThat()
			.areAnnotatedWith(Entity.class)
			.because("backend/CLAUDE.md: 컨트롤러는 엔티티 대신 dto를 반환한다");

	@ArchTest
	static final ArchRule 컨트롤러의_요청_경로는_모두_api_v1로_시작한다 = classes()
			.that(ANNOTATED_CONTROLLER)
			.should(startWithApiPrefix())
			.because("D-56: /api 밖의 GET·HEAD는 자동으로 공개되므로 엔드포인트는 /api/v1 아래에만 둔다");

	@ArchTest
	static final ArchRule 비동기와_커밋_뒤_리스너를_쓰지_않는다 = CompositeArchRule.of(noClasses()
					.should()
					.beMetaAnnotatedWith(Async.class)
					.orShould()
					.beMetaAnnotatedWith(EnableAsync.class)
					.orShould()
					.beMetaAnnotatedWith(TransactionalEventListener.class)
					.because("D-41: 잠금 밖에서 실행되는 처리를 쓰지 않는다 (메타 애너테이션 포함)"))
			.and(noMethods()
					.should()
					.beMetaAnnotatedWith(Async.class)
					.orShould()
					.beMetaAnnotatedWith(TransactionalEventListener.class)
					.because("D-41: 잠금 밖에서 실행되는 처리를 쓰지 않는다 (메타 애너테이션 포함)"));

	@ArchTest
	static final ArchRule 비활성화_조정자에는_트랜잭션이_없다 = CompositeArchRule.of(noClasses()
					.that()
					.haveSimpleName("EmployeeDeactivationService")
					.should()
					.beMetaAnnotatedWith(SPRING_TX)
					.orShould()
					.beMetaAnnotatedWith(JAKARTA_TX)
					.because("D-68: 조정자는 사용자 커밋 뒤 회차마다 REQUIRES_NEW로 정리하므로 트랜잭션을 달지 않는다"))
			.and(noMethods()
					.that()
					.areDeclaredInClassesThat()
					.haveSimpleName("EmployeeDeactivationService")
					.should()
					.beMetaAnnotatedWith(SPRING_TX)
					.orShould()
					.beMetaAnnotatedWith(JAKARTA_TX)
					.because("D-68: 조정자는 사용자 커밋 뒤 회차마다 REQUIRES_NEW로 정리하므로 트랜잭션을 달지 않는다"));

	@ArchTest
	static final ArchRule 함수형_엔드포인트를_쓰지_않는다 = noClasses()
			.should()
			.dependOnClassesThat()
			.haveFullyQualifiedName("org.springframework.web.servlet.function.RouterFunction")
			.orShould()
			.dependOnClassesThat()
			.haveFullyQualifiedName("org.springframework.web.servlet.function.RouterFunctions")
			.because("D-56: 함수형 엔드포인트는 L4(경로 검사)가 볼 수 없어 /api 밖에 공개 엔드포인트가 생길 수 있다");

	@ArchTest
	static final ArchRule 잠금_밖_실행_수단에_의존하지_않는다 = lockEscapeRule();

	@ArchTest
	static final ArchRule 컨트롤러에는_트랜잭션이_없다 = CompositeArchRule.of(noClasses()
					.that(CONTROLLER)
					.should()
					.beMetaAnnotatedWith(SPRING_TX)
					.orShould()
					.beMetaAnnotatedWith(JAKARTA_TX)
					.because("D-68: 컨트롤러 트랜잭션이 비활성화 조정자를 감싸면 같은 문제가 생긴다"))
			.and(noMethods()
					.that()
					.areDeclaredInClassesThat(CONTROLLER)
					.should()
					.beMetaAnnotatedWith(SPRING_TX)
					.orShould()
					.beMetaAnnotatedWith(JAKARTA_TX)
					.because("D-68: 컨트롤러 트랜잭션이 비활성화 조정자를 감싸면 같은 문제가 생긴다"));

	@ArchTest
	static final ArchRule 이벤트_리스너는_MANDATORY_트랜잭션이다 = methods()
			.that()
			.areMetaAnnotatedWith(EventListener.class)
			.should(haveMandatoryTransaction())
			.because("D-41: 리스너는 호출자(회차 잠금) 트랜잭션 안에서만 실행되어야 한다")
			// @EventListener가 하나도 없게 바뀌어도 이 규칙 때문에 실패하지 않게 한다
			.allowEmptyShould(true);

	// ---------------------------------------------------------------- 헬퍼

	private static String[] domainPackages() {
		return DOMAINS.stream().map(d -> BASE + d + "..").toArray(String[]::new);
	}

	/** 도메인 d의 패키지에 속하지만 d.domain 은 아닌 클래스 */
	private static DescribedPredicate<JavaClass> domainOtherThanDomainPackage(String d) {
		return resideInAPackage(BASE + d + "..").and(not(resideInAPackage(BASE + d + ".domain..")));
	}

	/** A5: 네 도메인을 짝지어 반복한다. 허용은 enrollment -> notification.service 하나. */
	private static ArchRule otherDomainSurfaceRule() {
		ArchRule composite = null;
		for (String from : DOMAINS) {
			for (String to : DOMAINS) {
				if (from.equals(to)) {
					continue;
				}
				ArchRule surface = noClasses()
						.that()
						.resideInAPackage(BASE + from + "..")
						.should()
						.dependOnClassesThat()
						.resideInAnyPackage(BASE + to + ".controller..", BASE + to + ".dto..")
						.because("D-42: " + from + "은 " + to + "의 controller·dto를 참조하지 않는다");
				composite = composite == null ? CompositeArchRule.of(surface) : CompositeArchRule.of(composite).and(surface);
				if (from.equals("enrollment") && to.equals("notification")) {
					continue; // 예외: enrollment -> notification.service (D-42)
				}
				ArchRule service = noClasses()
						.that()
						.resideInAPackage(BASE + from + "..")
						.should()
						.dependOnClassesThat()
						.resideInAPackage(BASE + to + ".service..")
						.because("D-42: " + from + "은 " + to + "의 service를 참조하지 않는다");
				composite = CompositeArchRule.of(composite).and(service);
			}
		}
		return composite;
	}

	/** dto 는 repository 를 참조하지 않는다. 단 같은 도메인 repository 의 *Row 투영 타입은 허용한다(Q2). */
	private static ArchRule dtoRepositoryRule() {
		ArchRule composite = null;
		for (String d : List.of("user", "course", "enrollment")) { // notification은 dto 패키지가 없다
			DescribedPredicate<JavaClass> allowed =
					resideInAPackage(BASE + d + ".repository..")
							.and(simpleNameEndingWith("Row"))
							.and(JavaClass.Predicates.INTERFACES.or(JavaClass.Predicates.RECORDS));
			ArchRule rule = noClasses()
					.that()
					.resideInAPackage(BASE + d + ".dto..")
					.should()
					.dependOnClassesThat(resideInAPackage("..repository..").and(not(allowed)))
					.because("backend/CLAUDE.md: dto는 repository를 참조하지 않는다 (예외: 같은 도메인의 *Row 투영 타입)");
			composite = composite == null ? CompositeArchRule.of(rule) : CompositeArchRule.of(composite).and(rule);
		}
		return composite;
	}

	/** L8: 잠금 밖 실행 수단. 클래스 단위로 막고, 하위 타입(assignableTo)도 잡는다. */
	private static ArchRule lockEscapeRule() {
		List<String> targets = List.of(
				"java.util.concurrent.Executor",
				"java.util.concurrent.ExecutorService",
				"java.util.concurrent.CompletableFuture",
				"org.springframework.core.task.TaskExecutor",
				"org.springframework.context.event.ApplicationEventMulticaster",
				"org.springframework.transaction.support.TransactionSynchronization",
				"org.springframework.transaction.event.TransactionalApplicationListener");
		ArchRule composite = null;
		for (String target : targets) {
			ArchRule rule = noClasses()
					.should()
					.dependOnClassesThat()
					.areAssignableTo(target)
					.because("D-41: 잠금 밖에서 실행되는 수단(" + target + ")을 쓰지 않는다");
			composite = composite == null ? CompositeArchRule.of(rule) : CompositeArchRule.of(composite).and(rule);
		}
		// TransactionSynchronizationManager는 상태 조회(isActualTransactionActive 등)를 허용한다
		// (EmployeeDeactivationService의 D-68 방어 검사). 막는 것은 동기화 등록(registerSynchronization)이다.
		ArchRule register = noClasses()
				.should()
				.callMethodWhere(DescribedPredicate.describe(
						"TransactionSynchronizationManager.registerSynchronization",
						(JavaMethodCall call) -> call.getTargetOwner()
										.isEquivalentTo(org.springframework.transaction.support.TransactionSynchronizationManager.class)
								&& call.getName().equals("registerSynchronization")))
				.because("D-41: 커밋 뒤 콜백(TransactionSynchronization) 등록은 잠금 밖에서 실행된다");
		return CompositeArchRule.of(composite).and(register);
	}

	/** L10: @EventListener 메서드(없으면 선언 클래스)에 @Transactional(propagation = MANDATORY)가 있어야 한다. */
	private static ArchCondition<JavaMethod> haveMandatoryTransaction() {
		return new ArchCondition<>("@Transactional(propagation = MANDATORY)이다") {
			@Override
			public void check(JavaMethod method, ConditionEvents events) {
				Optional<? extends JavaAnnotation<?>> tx = method.tryGetAnnotationOfType(SPRING_TX);
				if (tx.isEmpty()) {
					tx = method.getOwner().tryGetAnnotationOfType(SPRING_TX);
				}
				Object propagation = tx.isPresent() ? tx.get().getProperties().get("propagation") : null;
				String name = propagation instanceof JavaEnumConstant c ? c.name() : String.valueOf(propagation);
				if (!"MANDATORY".equals(name)) {
					events.add(SimpleConditionEvent.violated(
							method,
							method.getFullName() + "에 @Transactional(propagation = MANDATORY)가 없다 ("
									+ method.getSourceCodeLocation() + ")"));
				}
			}
		};
	}

	/** L4: 클래스 매핑 경로가 있으면 그것이, 없으면 모든 메서드 매핑 경로가 /api/v1로 시작해야 한다. */
	private static ArchCondition<JavaClass> startWithApiPrefix() {
		return new ArchCondition<>("요청 경로가 모두 " + API_PREFIX + "로 시작한다") {
			@Override
			public void check(JavaClass controller, ConditionEvents events) {
				List<String> classPaths = new ArrayList<>(pathsOf(controller.tryGetAnnotationOfType(RequestMapping.class.getName())));
				classPaths.addAll(pathsOf(controller.tryGetAnnotationOfType(HttpExchange.class.getName())));
				if (!classPaths.isEmpty()) {
					for (String path : classPaths) {
						if (!isApiPath(path)) {
							events.add(SimpleConditionEvent.violated(
									controller,
									controller.getName() + "의 클래스 매핑 '" + path + "'가 " + API_PREFIX + "로 시작하지 않는다"
											+ " (" + controller.getSourceCodeLocation() + ")"));
						}
					}
					return;
				}
				boolean anyMapping = false;
				for (JavaMethod method : controller.getMethods()) {
					for (Class<? extends Annotation> type : MAPPINGS) {
						Optional<? extends JavaAnnotation<JavaMethod>> annotation = method.tryGetAnnotationOfType(type.getName());
						if (annotation.isEmpty()) {
							continue;
						}
						anyMapping = true;
						List<String> paths = pathsOf(annotation);
						if (paths.isEmpty()) {
							events.add(SimpleConditionEvent.violated(
									method, method.getFullName() + "의 경로가 비어 있다 (" + method.getSourceCodeLocation() + ")"));
						}
						for (String path : paths) {
							if (!isApiPath(path)) {
								events.add(SimpleConditionEvent.violated(
										method,
										method.getFullName() + "의 경로 '" + path + "'가 " + API_PREFIX + "로 시작하지 않는다"
												+ " (" + method.getSourceCodeLocation() + ")"));
							}
						}
					}
				}
				if (!anyMapping) {
					events.add(SimpleConditionEvent.violated(
							controller, controller.getName() + "에 요청 매핑이 없어 경로를 검사할 수 없다"));
				}
			}
		};
	}

	private static boolean isApiPath(String path) {
		return path.equals(API_PREFIX) || path.startsWith(API_PREFIX + "/");
	}

	private static List<String> pathsOf(Optional<? extends JavaAnnotation<?>> annotation) {
		List<String> paths = new ArrayList<>();
		if (annotation.isEmpty()) {
			return paths;
		}
		for (String key : List.of("value", "path", "url")) {
			Object value = annotation.get().getProperties().get(key);
			if (value instanceof Object[] array) {
				for (Object item : array) {
					paths.add(String.valueOf(item));
				}
			} else if (value != null) {
				paths.add(String.valueOf(value));
			}
		}
		return paths;
	}
}
