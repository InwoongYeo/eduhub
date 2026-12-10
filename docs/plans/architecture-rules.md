# 구현계획: 아키텍처 테스트 (NFR-07)

- 설계명세: `docs/design/architecture-rules.md` (2026-12-10 승인, Q1~Q6 제안대로). **계획과 설계가 다르면 설계를 따르고 보고한다**
- 브랜치: `test/architecture-rules` (main `a01d796`에서 시작)
- 상태: **완료** (2026-12-10, 승인 후 진행)
- 공통: 루트·`backend/CLAUDE.md`·`frontend/CLAUDE.md`를 따른다. 백엔드 명령은 `backend/`, 프론트 명령은 `frontend/`에서. 커밋 전에 `spotlessApply`(D-34)
- **Gradle 충돌 주의**: Gradle은 한 번에 하나만. 서브에이전트는 자기 작업의 완료 명령만 돌리고 전체 `test`는 메인이 돌린다
- 제품 코드(`src/main`, 앱 소스)는 바꾸지 않는다. 위반이 나오면 고치지 말고 보고한다(설계 Q5)

| 작업 | 담당 | 완료 명령 |
|---|---|---|
| T1 백엔드 `ArchitectureTest` (A1~A6, L1~L6, 예외) | implementer → reviewer | `gradlew test --tests "com.eduhub.ArchitectureTest"`, `spotlessCheck` |
| T2 프론트 ESLint F1·F2 | implementer → reviewer | `npm run lint` |
| T3 위반 주입 확인(V2·V3)·문서·전체 검사 | 메인 | 규칙별 임시 위반(커밋 안 함), `gradlew spotlessCheck test jacocoTestCoverageVerification`, `npm run lint`, 그다음 `critical-reviewer` |

T1·T2는 서로 다른 파일이라 순서 상관없다(메인은 차례로 맡긴다). T3은 둘 다 끝난 뒤.

## T1. 백엔드 `ArchitectureTest`

**의존성** `backend/build.gradle.kts`: `testImplementation("com.tngtech.archunit:archunit-junit5:<버전>")`. 버전은 Maven Central의 최신 1.x 안정판을 확인해 고정한다(구현 보고에 버전과 확인 방법을 적는다). Java 21 클래스 파일을 읽는지 첫 실행으로 확인한다.

**파일** `backend/src/test/java/com/eduhub/ArchitectureTest.java`
- `@AnalyzeClasses(packages = "com.eduhub", importOptions = ImportOption.DoNotIncludeTests.class)`, 규칙은 `@ArchTest static final ArchRule ...` 필드
- 테스트 메서드·필드 이름은 한글 문장(`도메인_패키지_사이에_순환이_없다` 등, backend/CLAUDE.md)
- 규칙마다 `.because("D-41: ...")`로 근거
- `performanceTest`에서 빠지도록 `@Tag`를 붙이지 않는다(`test`에 포함, jacoco 영향 없음)

**규칙** (설계 2장 그대로)
- A1 `slices().matching("com.eduhub.(user|course|enrollment|notification)..").should().beFreeOfCycles()`
- A2 `course..` → `enrollment..`, `notification..` 금지
- A3 `user..` → `course..`, `enrollment..`, `notification..` 금지
- A4 `notification..` → `enrollment..` 금지, `notification..` → `user..`·`course..`는 `..domain..`만
- A5 도메인 X의 클래스가 다른 도메인 Y의 `..controller..`·`..dto..`에 의존 금지. Y의 `..service..` 의존 금지, 단 `enrollment..` → `notification.service..` 허용. 네 도메인을 반복하는 헬퍼로 만든다(규칙 수만큼 복붙하지 않는다)
- A6 `global..`(단 `global.init..`, `global.security..` 제외) → 네 도메인 금지. `global.security..`는 `user.domain..`·`user.repository..`만 허용
- L1 `..controller..` → `..repository..` 금지, `..service..` → `..controller..` 금지, `..repository..` → `..service..`·`..controller..` 금지
- L2 `..domain..` → `..controller..`·`..service..`·`..dto..` 금지
- L3 `..controller..` 클래스는 `@jakarta.persistence.Entity`가 붙은 클래스에 의존 금지
- L4 `@RestController` 클래스의 매핑 경로: 클래스 `@RequestMapping`의 `value`/`path`가 `/api/v1`로 시작하거나, 없으면 모든 메서드 매핑(`@GetMapping`·`@PostMapping`·`@PutMapping`·`@PatchMapping`·`@DeleteMapping`·`@RequestMapping`)의 경로가 `/api/v1`로 시작. 커스텀 `ArchCondition`으로 구현
- L5 `@org.springframework.scheduling.annotation.Async`, `@EnableAsync`, `@org.springframework.transaction.event.TransactionalEventListener`를 쓰는 클래스·메서드 없음
- L6 `EmployeeDeactivationService` 클래스와 그 메서드에 `@org.springframework.transaction.annotation.Transactional`(그리고 `jakarta.transaction.Transactional`) 없음

**예외**(설계 2-3): `enrollment.dto` → `enrollment.repository`는 이름이 `Row`로 끝나는 타입만 허용(L1·A 규칙과 충돌하지 않게 dto 규칙을 따로 둔다: `..dto..` → `..repository..`는 같은 도메인의 `*Row`만). 예외는 파일 위쪽 주석에 표로 모으고 "새 예외는 설계 `docs/design/architecture-rules.md`를 고친 뒤 추가"라고 적는다.

**하지 않는 것**: 제품 코드 수정, 규칙 추가(설계 밖), 프론트 변경

## T2. 프론트 ESLint

**파일** `frontend/eslint.config.mjs`에 설정 블록 추가(기존 블록은 그대로)
- F1: `files: ['apps/*/src/pages/**/*.{ts,tsx}', 'apps/*/src/components/**/*.{ts,tsx}']`(테스트 파일 제외), `@typescript-eslint/no-restricted-imports`로
  - 상대 경로 `**/api`, `**/api/*` import 금지(메시지: "화면은 hooks로만 데이터를 받는다(frontend/CLAUDE.md)")
  - `@eduhub/api-client`는 **타입 import만 허용**(`allowTypeImports: true`). 지금 화면 7개 파일이 `import type`으로 요청·응답 타입을 쓴다(조사 2026-12-10, 위반 아님)
- F2: `files: ['apps/<앱>/src/**']`마다 다른 두 앱 경로(`**/apps/<다른 앱>/**`, `../../<다른 앱>/**` 형태 상대 경로) import 금지. MF 원격 모듈 이름(실제 이름 `courseMfe/*`, `enrollmentMfe/*`)은 shell에서 허용
- 조사(2026-12-10)에서 F1·F2 위반은 찾지 못했다. lint에서 나오면 고치지 말고 목록을 보고한다

**하지 않는 것**: 기존 규칙 변경, 앱 소스 수정

## T3. 검증, 문서

**V2(백엔드)**: 아래 임시 변경을 하나씩 넣고 `ArchitectureTest`가 해당 규칙으로 실패하는지 확인한 뒤 `git checkout`으로 되돌린다. 커밋하지 않는다
- A2: `CourseService`에 `import com.eduhub.enrollment.repository.EnrollmentRepository;` + 필드
- L1: 컨트롤러 하나에 repository 필드
- L3: 컨트롤러 메서드가 엔티티 반환
- L4: 컨트롤러 하나의 매핑을 `/health`로
- L5: 서비스 메서드에 `@Async`
- L6: `EmployeeDeactivationService`에 `@Transactional`

**V3(프론트)**: 페이지 하나에 `import { courseApi } from '../api/...'`(값 import) → lint 실패 확인 후 되돌림

**문서**
| 파일 | 변경 |
|---|---|
| `docs/requirements.md` | D-75 추가(설계 2·3장 요약, 예외, V2 결과) |
| `backend/CLAUDE.md` | 계층 규칙 절에 "A·L 규칙은 `ArchitectureTest`(ArchUnit, `test`에 포함)가 검사한다. 예외 추가는 설계 문서를 먼저 고친다" |
| `frontend/CLAUDE.md` | "화면은 hooks로만, 앱끼리 소스 import 금지는 ESLint(`npm run lint`)가 검사한다" |
| `CLAUDE.md` | 진행 상태 줄에 NFR-07 아키텍처 테스트(D-75) |
| 설계·계획 | 상태 **완료**, 구현 중 바뀐 점 |

그다음 전체 검사 → `critical-reviewer`(설계 + 전체 diff + 1차 검토 결과) → PR

## 구현 결과 (2026-12-10)

- T1·T2는 파일이 겹치지 않아 동시에 진행했다(Gradle은 T1만 사용). 각 1차 검토 경고를 1회 수정해 재검토 통과
- ArchUnit 1.5.1(Maven Central 최신), `@ArchTest` 17개(처음 13개, 최종 검토 뒤 4개 추가)
- 계획과 다른 점
  - `global.init`은 A6에서 통째로 빼지 않고 전용 규칙(user·course·enrollment의 domain·repository만)으로 검사(검토 W1)
  - L1·L3의 컨트롤러 범위에 `@RestController` 클래스 포함(`global.health.HealthController`, 검토 W2)
  - L4는 `/api/v1` 또는 `/api/v1/…`만 통과(`/api/v10` 차단, 검토 W3)
  - dto 예외의 `*Row`는 인터페이스 또는 record. 실제 `MyEnrollmentRow`·`RosterRow`가 JPQL 생성자 투영 record라 설계 문구를 고쳤다
  - dto 규칙은 `notification`을 반복에서 뺐다(dto 패키지가 없어 빈 규칙은 실패). 생기면 추가
  - 프론트 MF 원격 이름은 `courseMfe/*`·`enrollmentMfe/*`. F1 패턴은 상대 경로(`./api`, `../**/api`…)만, F2는 `**/apps/<앱>`, `../**/<앱>`, `@eduhub/<앱>`만(넓은 패턴의 오탐 제거, 검토 W1·W2). 같은 이름의 상위 폴더(`../shell/…`)는 오탐할 수 있어 주석에 적었다
- V1: `ArchitectureTest` 13/13 통과. 전체 `./gradlew test` 통과(1분 52초)
- V2: 임시 위반 17건(A1~A6, `global.init`→service, L1~L6, L4 클래스 매핑·메서드 매핑·`/api/v10`, dto→다른 repository 타입) 모두 해당 규칙으로 실패. 순환을 만드는 A1·A2·A4 위반은 A1도 함께 실패. 클래스 매핑 없이 메서드가 `/api/v1/tmp`인 컨트롤러는 통과. 확인 뒤 모두 되돌림
- V3: implementer·reviewer가 `eslint --stdin`과 임시 파일로 F1(`../api/x`, `../../api/x`, `@eduhub/api-client` 값 import)·F2(여러 깊이의 다른 앱 경로) 차단과 `import type`·`@opentelemetry/api`·`./shell/a`·`courseMfe/*` 통과를 확인

### 최종 검토 뒤 추가 (2026-12-10, 개발자 승인 "규칙 추가")

- critical-reviewer 1차: 심각 0, 경고 2(W1 L4가 `@RestController`만 봄 → 일반 `@Controller`·`RouterFunction` 구멍, W2 L5가 애너테이션만 봄 → Executor·`CompletableFuture`·프로그래밍 방식 커밋 뒤 리스너 구멍), 제안 5
- 반영(설계 2-2a): L4·컨트롤러 범위를 `@Controller`(메타)로, `@HttpExchange` 계열 매핑 포함, L7 `RouterFunction` 금지, L8 잠금 밖 실행 수단 의존 금지, L9 컨트롤러 `@Transactional` 금지, L10 `@EventListener`는 `MANDATORY`, L5·L6 메타 애너테이션 포함, `global.security` 예외를 두 클래스로 좁힘
- 구현 중 발견: `EmployeeDeactivationService.deactivate`가 `TransactionSynchronizationManager.isActualTransactionActive()`로 트랜잭션 안 호출을 거부한다(D-68 방어 검사). L8은 이 클래스 전체가 아니라 `registerSynchronization` 호출만 막도록 설계를 고쳤다
- V2 추가: 위반 15건(일반 `@Controller` `/debug`, `@GetExchange("/x")` 혼합, 일반 `@Controller`의 repository 필드, `RouterFunction`, `CompletableFuture.runAsync`, `ThreadPoolTaskExecutor`, `registerSynchronization`, `TransactionalApplicationListener.forPayload`, 컨트롤러 `@Transactional`, 트랜잭션 없는·`REQUIRED` `@EventListener`, 합성 `@Async`, 합성 `@Transactional`을 조정자에, `global.security` 다른 클래스의 `UserRepository`) 모두 해당 규칙으로 실패, `isActualTransactionActive` 조회는 통과. 기존 17건도 17개 규칙에서 다시 확인
- critical-reviewer 2차: 심각·경고 없음, PR 가능. 제안 중 한계 문구(합성 매핑 애너테이션, `ApplicationListener` 구현 리스너, `Timer`)를 D-75·javadoc에 맞추고, L10에 `allowEmptyShould(true)`(리스너가 0개가 돼도 이 규칙으로는 실패하지 않게)를 넣었다. `ApplicationListener` 구현까지 L10을 넓히는 것과 A6 예외의 중첩 클래스 허용은 하지 않았다(지금 해당 코드 없음, 보수적 방향)
