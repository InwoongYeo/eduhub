# 설계명세: 아키텍처 테스트 (NFR-07)

- 상태: **승인** (2026-12-10, Q1~Q6 제안대로. 결정 D-75)
- 구현계획: `docs/plans/architecture-rules.md`
- 구현 상태: **완료** (2026-12-10). 구현 중 바뀐 점은 계획 문서 끝 "구현 결과"에 있다
- 브랜치: `test/architecture-rules` (main a01d796에서 분기)
- 관련: NFR-07(도메인별 패키지, 계층 규칙, 화면은 MFE로 분리. 검증 방법 "리뷰, 아키텍처 테스트"), D-41(course→enrollment는 동기 이벤트로만), D-42(알림 의존 방향), D-56(`/api` 밖 엔드포인트 금지), D-68(비활성화 조정자에 트랜잭션 없음)

## 1. 목표와 현재 상태

NFR-07의 규칙은 `backend/CLAUDE.md`·`frontend/CLAUDE.md`에 글로만 있고, 지키는지는 사람·AI 리뷰에 달려 있다. **규칙을 테스트로 바꿔 CI(`./gradlew test`, `npm run lint`)가 위반을 막게 한다.**

현재 코드의 실제 의존(2026-12-10, `import` 기준)을 조사했다. **아래 규칙에 어긋나는 곳은 없고**, 규칙에 예외로 적어야 할 곳이 세 군데 있다(2-3).

| 패키지 | 다른 최상위 패키지 의존 |
|---|---|
| `user` | `global.error`, `global.security`, `global.common` |
| `course` | `global.error`, `global.common` |
| `notification` | `user.domain`, `course.domain` |
| `enrollment` | `course.domain`·`course.repository`, `user.domain`·`user.repository`, `notification.service`·`notification.domain`, `global.error`·`global.security` |
| `global` | `global.init`(초기 데이터: user·course·enrollment의 domain·repository), `global.security`(`user.domain`·`user.repository`) |

## 2. 백엔드 규칙 (ArchUnit, `test`에 포함)

도구는 **ArchUnit**(`com.tngtech.archunit:archunit-junit5`, 테스트 의존성 하나). 클래스 파일을 읽어 검사하므로 Spring 컨텍스트·Docker가 필요 없고 수 초 안에 끝난다. 테스트 클래스 하나 `com.eduhub.ArchitectureTest`에 규칙을 모은다. 실패 메시지는 ArchUnit 기본(위반한 클래스·메서드와 의존 대상)이고, 규칙마다 `because("...")`로 근거 D-번호를 붙인다.

### 2-1. 도메인 의존 방향 (A 규칙)

| ID | 규칙 | 근거 |
|---|---|---|
| A1 | 도메인 패키지(`user`, `course`, `enrollment`, `notification`) 사이에 순환이 없다 | NFR-07 |
| A2 | `course`는 `enrollment`·`notification`을 참조하지 않는다 | D-41 |
| A3 | `user`는 `course`·`enrollment`·`notification`을 참조하지 않는다 | 현재 구조 고정 |
| A4 | `notification`은 `enrollment`를 참조하지 않는다. `user`·`course`는 `domain`만 읽는다 | D-42 |
| A5 | 다른 도메인의 `controller`·`dto`는 참조하지 않는다. 다른 도메인의 `service`는 `enrollment` → `notification.service`만 허용 | D-42, 계층 규칙 |
| A6 | `global`은 도메인을 참조하지 않는다. 예외: `global.init`(초기 데이터), `global.security`(사용자 조회, D-68) | 공통 계층 |

### 2-2. 계층 규칙 (L 규칙)

| ID | 규칙 | 근거 |
|---|---|---|
| L1 | 호출 방향은 controller → service → repository. `controller`는 `repository`를 참조하지 않고, `service`는 `controller`를, `repository`는 `service`·`controller`를 참조하지 않는다 | backend/CLAUDE.md |
| L2 | `domain`은 `controller`·`service`·`dto`를 참조하지 않는다 | 엔티티 독립 |
| L3 | `controller`는 `@Entity` 클래스에 의존하지 않는다(엔티티 대신 dto 반환). enum 같은 domain의 비엔티티 타입은 허용 | backend/CLAUDE.md "컨트롤러는 엔티티 대신 dto" |
| L4 | `@RestController`의 요청 경로는 모두 `/api/v1`로 시작한다 | D-56: `/api` 밖 GET·HEAD는 자동 공개 |
| L5 | `@Async`, `@TransactionalEventListener`, `@EnableAsync`를 쓰지 않는다 | D-41: 잠금 밖 실행 금지 |
| L6 | `EmployeeDeactivationService`에는 클래스·메서드 `@Transactional`이 없다 | D-68 |

L4는 클래스와 메서드의 `@RequestMapping`·`@GetMapping` 등 매핑 애너테이션 값을 이어 붙여 검사한다(클래스에 `/api/v1`이 있으면 통과). L5·L6은 Q3에서 범위를 정한다.

### 2-2a. 최종 검토 뒤 추가 (2026-12-10 개발자 승인 "규칙 추가")

critical-reviewer가 L4·L5가 놓치는 경로(W1·W2)와 D-41·D-68을 실제로 지키는 지점(S1·S2)을 짚어 아래를 더한다. 지금 코드에는 해당하는 곳이 없다(grep 확인, `JpaSpecificationExecutor`는 무관).

| ID | 규칙 | 근거 |
|---|---|---|
| L4 확장 | 대상이 `@RestController`뿐 아니라 `@Controller`가 붙은(메타 포함) 모든 클래스. L1·L3의 컨트롤러 범위도 같다. Spring 서버 쪽 `@HttpExchange` 계열 매핑도 경로 검사에 넣는다 | D-56: 일반 `@Controller`도 `/api` 밖이면 자동 공개 |
| L7 | `RouterFunction`·`RouterFunctions`(함수형 엔드포인트)에 의존하지 않는다 | D-56: L4가 볼 수 없는 엔드포인트 |
| L8 | 잠금 밖 실행 수단에 의존하지 않는다: `java.util.concurrent.Executor`·`ExecutorService`·`CompletableFuture`, Spring `TaskExecutor`·`ApplicationEventMulticaster`, `TransactionSynchronization`(구현 포함)·`TransactionalApplicationListener`, 그리고 `TransactionSynchronizationManager.registerSynchronization` 호출. 패키지가 아니라 클래스 단위로 막는다(`ConcurrentHashMap` 등은 허용). `TransactionSynchronizationManager`의 상태 조회(`isActualTransactionActive` 등)는 허용한다: D-68의 `EmployeeDeactivationService.deactivate`가 트랜잭션 안 호출을 거부하는 방어 검사에 쓴다(구현 중 발견) | D-41 |
| L9 | 컨트롤러(L4 확장 범위)에는 클래스·메서드 `@Transactional`이 없다 | D-68: 컨트롤러 트랜잭션이 비활성화 조정자를 감싸면 같은 문제 |
| L10 | `@EventListener` 메서드는 `@Transactional(propagation = MANDATORY)`이다 | D-41: 리스너가 호출자 트랜잭션(잠금) 안에서만 돈다 |
| L5·L6 보강 | 애너테이션 검사를 메타 애너테이션 포함(`beMetaAnnotatedWith` 계열)으로 | 합성 애너테이션 우회 |
| A6 좁힘 | `global.security`의 user 의존 예외를 `ActiveUserJwtAuthenticationConverter`·`JwtTokenProvider` 두 클래스로 | 2-3 표와 일치 |

남는 한계(문서에 적는다): `new Thread`·`parallelStream`, `WebMvcConfigurer#addViewControllers`·서블릿 등록, 상속 매핑. 프론트 F1은 `pages/`·`components/`만, F2는 `apps/*`만 검사(`packages/`는 범위 밖), 동적 `import()`·`require()` 미검사.

### 2-3. 알려진 예외 (규칙에 명시)

| 위치 | 의존 | 처리 |
|---|---|---|
| `enrollment.dto`(`MyEnrollmentResponse`, `RosterEntry`, `RosterResponse`) | `enrollment.repository`의 조회 결과 record(`MyEnrollmentRow`, `RosterRow`) | **허용**(Q2). dto가 같은 도메인 repository의 `*Row` 투영 타입(인터페이스 또는 record)만 참조할 수 있게 규칙에 적는다 |
| `global.init.LocalDataInitializer` | user·course·enrollment의 domain·repository | A6 예외 |
| `global.security`(`ActiveUserJwtAuthenticationConverter`, `JwtTokenProvider`) | `user.domain`·`user.repository` | A6 예외 |

예외는 `ArchitectureTest` 한 곳에 이유와 함께 적고, 새 예외는 이 설계(또는 D-번호)를 고쳐야 추가할 수 있게 한다.

## 3. 프론트 규칙 (ESLint `no-restricted-imports`, `npm run lint`에 포함, Q4)

| ID | 규칙 | 근거 |
|---|---|---|
| F1 | 앱의 `pages/`·`components/`는 `api/`(생성 클라이언트 인스턴스)를 직접 가져오지 않는다. 데이터는 `hooks/`로만 | frontend/CLAUDE.md, FR 화면 공통 |
| F2 | 원격 앱(`course-mfe`, `enrollment-mfe`)과 `shell`은 서로의 소스를 import하지 않는다(MF 원격 모듈 이름 `courseMfe/*`·`enrollmentMfe/*`만) | NFR-07 "화면은 MFE로 분리" |
| F3 | 세션·오류 해석(`SessionProvider`, `useSession`, `messageOf` 등)은 `@eduhub/common`에서만 가져온다. 앱 안에 같은 이름의 모듈을 두지 않는 것은 리뷰로 본다(린트는 다른 앱 경로 import만 막는다) | D-50 |

현재 위반이 있으면 구현 계획에서 목록으로 보고하고, 고칠지는 그때 정한다(설계 시점에 조사한 범위는 백엔드다).

## 4. 질문 (제안)

| ID | 질문 | 제안 |
|---|---|---|
| Q1 | 도구 | **ArchUnit**(백엔드). Spring Modulith는 모듈 구조(패키지 최상위 = 모듈, 내부 패키지 비공개)를 전제해 지금 구조(`*.domain`을 다른 도메인이 직접 씀)와 맞지 않는다. jMolecules 등은 과하다 |
| Q2 | `enrollment.dto` → `enrollment.repository.*Row` | **허용하고 규칙에 예외로 적는다.** Row는 JPQL 생성자 투영 record라 repository에 두는 것이 자연스럽고, 옮기면 코드만 바뀌고 얻는 것이 없다 |
| Q3 | L5·L6(트랜잭션·비동기) | **넣는다.** 동시성 정합성(D-41, D-68)을 깨는 실수는 테스트가 늦게 잡거나 못 잡는다. 규칙이 짧고 오탐이 없다 |
| Q4 | 프론트 규칙(3장) | **넣는다(F1·F2).** NFR-07에 "화면은 MFE로 분리"가 있고 ESLint 설정만 바꾸면 된다. F3은 린트로 완전히 막을 수 없어 리뷰로 둔다 |
| Q5 | 기존 위반이 나오면 | 백엔드는 조사상 없음. 프론트에서 나오면 구현 계획에 목록을 적고 개발자에게 묻는다(이번 범위에서 고치거나 예외로 적기) |
| Q6 | 결정 기록 | 새 결정 **D-75**(D-74는 배포 전 DB 확인 작업이 쓴다). `backend/CLAUDE.md`·`frontend/CLAUDE.md`에 "규칙은 `ArchitectureTest`·ESLint가 검사한다"를 적는다 |

## 5. 검증

| ID | 방법 | 기준 |
|---|---|---|
| V1 | `./gradlew test --tests "com.eduhub.ArchitectureTest"` | 통과, 실행 시간 수 초 |
| V2 | 규칙마다 일부러 위반하는 변경을 임시로 넣어 실패 확인(예: `CourseService`에서 `EnrollmentRepository` import, 컨트롤러에 `/health` 매핑, 서비스에 `@Async`) | 해당 규칙만 실패하고 메시지에 위치가 보인다. 확인 뒤 되돌리고 커밋하지 않는다 |
| V3 | `npm run lint` | 통과. 임시 위반(페이지에서 `../api` import)으로 실패 확인 후 되돌림 |
| V4 | 전체 `./gradlew spotlessCheck test jacocoTestCoverageVerification`, PR CI | 통과 |

## 6. 변경 파일 (예상)

| 파일 | 내용 |
|---|---|
| `backend/build.gradle.kts` | `testImplementation("com.tngtech.archunit:archunit-junit5:<최신 1.x>")` |
| `backend/src/test/java/com/eduhub/ArchitectureTest.java` (신규) | A1~A6, L1~L6, 예외 |
| `frontend/eslint.config.mjs` | F1·F2 `no-restricted-imports` |
| `docs/requirements.md` | D-75 |
| `backend/CLAUDE.md`, `frontend/CLAUDE.md` | 규칙 검사 위치 한 줄씩 |

제품 코드는 바꾸지 않는다(Q5에서 위반이 나오지 않는 한). diff 약 200~300줄로 예상한다.

## 7. 위험

| 위험 | 대응 |
|---|---|
| 규칙이 너무 엄격해 정상적인 새 기능을 막는다 | 규칙은 현재 결정(D-번호)이 이미 정한 것만 넣는다. 예외는 한 곳에 이유와 함께 적어 설계를 고치는 절차로만 늘린다 |
| 규칙이 느슨해 의미가 없다 | V2에서 규칙마다 실제 위반을 넣어 실패하는 것을 확인한다 |
| ArchUnit이 Java 21·Spring Boot 4 클래스 파일을 못 읽는다 | 최신 1.x는 Java 21 클래스 파일을 지원한다. 구현 첫 단계에서 V1으로 확인하고, 안 되면 보고한다 |
| L4가 매핑 애너테이션 변형(`@RequestMapping(path=…)`, 상수)을 놓친다 | `value`·`path` 둘 다 읽고, 컨트롤러가 늘면 테스트가 함께 검사하는지 V2로 확인 |
