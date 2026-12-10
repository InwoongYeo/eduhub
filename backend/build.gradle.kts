plugins {
	java
	jacoco
	id("org.springframework.boot") version "4.1.2"
	id("io.spring.dependency-management") version "1.1.7"
	id("com.diffplug.spotless") version "8.11.0"
}

group = "com.eduhub"
version = "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

repositories {
	mavenCentral()
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-security")
	implementation("org.springframework.boot:spring-boot-starter-security-oauth2-resource-server")
	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.0")
	implementation("org.flywaydb:flyway-mysql")

	runtimeOnly("com.mysql:mysql-connector-j")
	runtimeOnly("com.h2database:h2")

	testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
	testImplementation("org.springframework.boot:spring-boot-starter-security-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter")
	testImplementation("org.testcontainers:testcontainers-mysql")
	testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
	useJUnitPlatform()
}

// 코드 포맷 검사 (2회차 1주차 범위, D-34). 기존 스타일(탭 들여쓰기)을 바꾸지 않는 최소 규칙만 둔다.
// 고치기: ./gradlew spotlessApply, 검사: ./gradlew spotlessCheck (./gradlew build의 check에 포함)
spotless {
	java {
		target("src/*/java/**/*.java")
		removeUnusedImports()
		trimTrailingWhitespace()
		endWithNewline()
	}
	kotlinGradle {
		target("*.gradle.kts")
		trimTrailingWhitespace()
		endWithNewline()
	}
}

// 서비스 계층 커버리지 (NFR-05, D-51). 도메인별 service 패키지 전체의 줄 커버리지 합계가 70% 미만이면 실패한다.
// 리포트: build/reports/jacoco/test/html/index.html, 검사: ./gradlew jacocoTestCoverageVerification (check에 포함)
val serviceClasses = sourceSets.main.get().output.classesDirs.asFileTree.matching {
	include("com/eduhub/*/service/**")
}

tasks.test {
	useJUnitPlatform { excludeTags("performance") }
	finalizedBy(tasks.jacocoTestReport)
}

// 과정 목록 1만 건 성능 검증 (NFR-02, D-65). Testcontainers MySQL이라 Docker가 필요하다. check에는 넣지 않고 CI가 따로 부른다
tasks.register<Test>("performanceTest") {
	description = "NFR-02 성능 테스트 (@Tag(\"performance\"))"
	group = "verification"
	testClassesDirs = sourceSets.test.get().output.classesDirs
	classpath = sourceSets.test.get().runtimeClasspath
	useJUnitPlatform { includeTags("performance") }
	shouldRunAfter(tasks.test)
	// jacoco 계측이 측정에 오버헤드를 주지 않게 끈다
	extensions.configure<JacocoTaskExtension> { isEnabled = false }
	// 측정은 DB·PC 상태처럼 Gradle 입력이 아닌 조건에 좌우되므로 UP-TO-DATE로 건너뛰지 않고 매번 잰다
	outputs.upToDateWhen { false }
	// 실패하면 어느 시나리오가 몇 ms였는지(판정 실패 목록)가 CI 로그에 바로 보이게 전체 메시지를 출력한다
	testLogging {
		events("failed")
		exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
	}
}

tasks.jacocoTestReport {
	dependsOn(tasks.test)
	classDirectories.setFrom(serviceClasses)
	reports {
		xml.required = true
		html.required = true
	}
}

tasks.jacocoTestCoverageVerification {
	dependsOn(tasks.test)
	classDirectories.setFrom(serviceClasses)
	violationRules {
		rule {
			limit {
				counter = "LINE"
				value = "COVEREDRATIO"
				minimum = "0.70".toBigDecimal()
			}
		}
	}
}

tasks.check {
	dependsOn(tasks.jacocoTestCoverageVerification)
}
