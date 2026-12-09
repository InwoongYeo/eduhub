package com.eduhub.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.eduhub.global.error.LoginRateLimitedException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class LoginAttemptLimiterTest {

	private static final String EMAIL = "admin@eduhub.local";
	private static final String IP = "10.0.0.1";

	/** 테스트에서 시각을 움직이는 Clock. */
	static class MovableClock extends Clock {
		private volatile Instant now = Instant.parse("2026-12-09T00:00:00Z");

		void advance(Duration d) {
			now = now.plus(d);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}

	@Configuration
	@EnableConfigurationProperties(LoginLimitProperties.class)
	static class PropertiesConfig {
	}

	private final MovableClock clock = new MovableClock();

	private LoginAttemptLimiter limiter(int emailMax, int ipMax, int maxKeys) {
		return new LoginAttemptLimiter(new LoginLimitProperties(emailMax, ipMax, Duration.ofMinutes(15), maxKeys),
				clock);
	}

	/** 사용자를 못 찾은 입력 이메일로 센다(정규화한 이메일 키). */
	private LoginAttemptLimiter.Attempt acq(LoginAttemptLimiter limiter, String email, String ip) {
		return limiter.acquire(LoginAttemptLimiter.accountKey(null, email), ip);
	}

	/** 여러 번 시도하고 마지막 토큰을 돌려준다. */
	private LoginAttemptLimiter.Attempt acquire(LoginAttemptLimiter limiter, String email, String ip, int times) {
		LoginAttemptLimiter.Attempt last = null;
		for (int i = 0; i < times; i++) {
			last = acq(limiter, email, ip);
		}
		return last;
	}

	private long retryAfter(LoginAttemptLimiter limiter, String email, String ip) {
		long[] result = new long[1];
		assertThatThrownBy(() -> acq(limiter, email, ip)).isInstanceOfSatisfying(LoginRateLimitedException.class,
				e -> result[0] = e.getRetryAfterSeconds());
		return result[0];
	}

	@Test
	void 이메일_5회_시도_뒤_6번째는_거부되고_남은_초는_시간에_따라_줄어_15분_뒤_허용된다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 100);
		acquire(limiter, EMAIL, IP, 5);

		assertThat(retryAfter(limiter, EMAIL, IP)).isEqualTo(900);

		clock.advance(Duration.ofMinutes(10));
		assertThat(retryAfter(limiter, EMAIL, IP)).isEqualTo(300);

		clock.advance(Duration.ofMinutes(5));
		assertThatCode(() -> acq(limiter, EMAIL, IP)).doesNotThrowAnyException();
	}

	@Test
	void 거부된_시도는_세지_않아_남은_시간이_늘지_않는다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 100);
		acquire(limiter, EMAIL, IP, 5);
		clock.advance(Duration.ofMinutes(1));

		for (int i = 0; i < 3; i++) {
			assertThat(retryAfter(limiter, EMAIL, IP)).isEqualTo(840);
		}
		assertThat(limiter.emailFailures(EMAIL)).isEqualTo(5);
		assertThat(limiter.ipFailures(IP)).isEqualTo(5);
	}

	@Test
	void 남은_시간이_0_5초면_1초로_올린다() {
		LoginAttemptLimiter limiter = limiter(1, 1000, 100);
		acq(limiter, EMAIL, IP);

		clock.advance(Duration.ofMinutes(15).minusMillis(500));

		assertThat(retryAfter(limiter, EMAIL, IP)).isEqualTo(1);
	}

	@Test
	void 남은_시간이_1_2초면_2초로_올린다() {
		LoginAttemptLimiter limiter = limiter(1, 1000, 100);
		acq(limiter, EMAIL, IP);

		clock.advance(Duration.ofMinutes(15).minusMillis(1200));

		assertThat(retryAfter(limiter, EMAIL, IP)).isEqualTo(2);
	}

	@Test
	void 잠금이_끝난_뒤_첫_시도는_1회부터_센다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 100);
		acquire(limiter, EMAIL, IP, 5);
		clock.advance(Duration.ofMinutes(15));

		acq(limiter, EMAIL, IP);

		assertThat(limiter.emailFailures(EMAIL)).isEqualTo(1);
	}

	@Test
	void 잠금_중에는_창_경계가_지나도_리셋되지_않는다() {
		LoginAttemptLimiter limiter = limiter(3, 1000, 100);
		acq(limiter, EMAIL, IP);
		clock.advance(Duration.ofMinutes(14));
		acquire(limiter, EMAIL, IP, 2); // 3회, 마지막 시도 t0+14m
		clock.advance(Duration.ofMinutes(1)); // 창 시작으로부터 15분 지남

		assertThat(retryAfter(limiter, EMAIL, IP)).isEqualTo(840);
		assertThat(limiter.emailFailures(EMAIL)).isEqualTo(3);
	}

	@Test
	void 창이_지난_뒤의_시도는_1회부터_센다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 100);
		acquire(limiter, EMAIL, IP, 3);
		clock.advance(Duration.ofMinutes(15));

		acq(limiter, EMAIL, IP);

		assertThat(limiter.emailFailures(EMAIL)).isEqualTo(1);
	}

	@Test
	void 성공하면_이메일_기록이_지워지고_주소_횟수는_1_줄어든다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 100);
		LoginAttemptLimiter.Attempt attempt = acquire(limiter, EMAIL, IP, 3);

		limiter.recordSuccess(attempt);

		assertThat(limiter.hasEmailKey(EMAIL)).isFalse();
		assertThat(limiter.ipFailures(IP)).isEqualTo(2);
		limiter.recordSuccess(attempt);
		limiter.recordSuccess(attempt);
		assertThat(limiter.hasIpKey(IP)).isFalse();
	}

	@Test
	void 성공한_뒤에는_이메일을_다시_5회까지_시도할_수_있다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 100);
		limiter.recordSuccess(acquire(limiter, EMAIL, IP, 4));

		acquire(limiter, EMAIL, IP, 5);

		assertThat(retryAfter(limiter, EMAIL, IP)).isEqualTo(900);
	}

	@Test
	void 창이_바뀐_뒤_도착한_성공은_새_창의_주소_횟수를_깎지_않는다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 100);
		LoginAttemptLimiter.Attempt old = acq(limiter, "a@eduhub.local", IP);
		clock.advance(Duration.ofMinutes(15)); // 주소 창이 바뀐다
		acq(limiter, "b@eduhub.local", IP);
		acq(limiter, "c@eduhub.local", IP);
		assertThat(limiter.ipFailures(IP)).isEqualTo(2);

		limiter.recordSuccess(old);

		assertThat(limiter.ipFailures(IP)).isEqualTo(2);
		assertThat(limiter.hasEmailKey("a@eduhub.local")).isFalse();
	}

	@Test
	void 대소문자와_앞뒤_공백이_달라도_같은_이메일_키다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 100);
		acq(limiter, " Admin@EduHub.local ", IP);
		acq(limiter, "admin@eduhub.local", IP);

		assertThat(limiter.emailFailures("ADMIN@eduhub.local")).isEqualTo(2);
	}

	@Test
	void 사용자_키는_id로_만들고_없으면_정규화한_이메일로_만든다() {
		assertThat(LoginAttemptLimiter.accountKey(7L, "ADMIN@x.local")).isEqualTo("u:7");
		assertThat(LoginAttemptLimiter.accountKey(null, " Admin@X.local ")).isEqualTo("e:admin@x.local");
	}

	@Test
	void 사용자_키로_세면_이메일_표기와_상관없이_한도가_적용된다() {
		LoginAttemptLimiter limiter = limiter(2, 1000, 100);
		limiter.acquire(LoginAttemptLimiter.accountKey(7L, "admin@eduhub.local"), "1.1.1.1");
		limiter.acquire(LoginAttemptLimiter.accountKey(7L, "ádmin@eduhub.local"), "1.1.1.2");

		assertThat(limiter.failures("u:7")).isEqualTo(2);
		assertThatThrownBy(
				() -> limiter.acquire(LoginAttemptLimiter.accountKey(7L, "ａdmin@eduhub.local"), "1.1.1.3"))
				.isInstanceOf(LoginRateLimitedException.class);
	}

	@Test
	void 한_주소에서_서로_다른_이메일_30개를_시도하면_그_주소만_거부된다() {
		LoginAttemptLimiter limiter = limiter(5, 30, 1000);
		for (int i = 0; i < 30; i++) {
			acq(limiter, "user" + i + "@eduhub.local", IP);
		}

		assertThat(retryAfter(limiter, "new@eduhub.local", IP)).isEqualTo(900);
		assertThatCode(() -> acq(limiter, "new@eduhub.local", "10.0.0.2")).doesNotThrowAnyException();
	}

	@Test
	void 주소_잠금은_마지막_시도로부터_15분_뒤_풀린다() {
		LoginAttemptLimiter limiter = limiter(5, 2, 100);
		acq(limiter, "a@eduhub.local", IP);
		clock.advance(Duration.ofMinutes(3));
		acq(limiter, "b@eduhub.local", IP);

		clock.advance(Duration.ofMinutes(14));
		assertThat(retryAfter(limiter, "c@eduhub.local", IP)).isEqualTo(60);

		clock.advance(Duration.ofMinutes(1));
		assertThatCode(() -> acq(limiter, "c@eduhub.local", IP)).doesNotThrowAnyException();
	}

	@Test
	void 이메일과_주소가_모두_잠기면_남은_시간이_큰_값을_쓴다() {
		LoginAttemptLimiter limiter = limiter(3, 4, 100);
		acquire(limiter, EMAIL, IP, 3); // 이메일 잠김(t0), 주소 3회
		clock.advance(Duration.ofMinutes(5));
		acq(limiter, "f@eduhub.local", IP); // 주소 4회 잠김(t0+5m)

		assertThat(retryAfter(limiter, EMAIL, IP)).isEqualTo(900); // 이메일 600, 주소 900
	}

	@Test
	void 한쪽만_잠겨_거부되면_다른_쪽_키도_올리지_않는다() {
		LoginAttemptLimiter limiter = limiter(3, 1000, 100);
		acquire(limiter, EMAIL, IP, 3);

		retryAfter(limiter, EMAIL, "10.0.0.9");

		assertThat(limiter.hasIpKey("10.0.0.9")).isFalse();
		assertThat(limiter.ipFailures(IP)).isEqualTo(3);
	}

	@Test
	void 키가_한도를_넘으면_만료된_키부터_지운다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 10);
		for (int i = 0; i < 3; i++) {
			acq(limiter, "old" + i + "@eduhub.local", "1.1.1." + i); // 키 6개
		}
		clock.advance(Duration.ofMinutes(16)); // 위 키는 모두 만료
		acq(limiter, "a@eduhub.local", "2.2.2.2"); // 8개
		acq(limiter, "b@eduhub.local", "3.3.3.3"); // 10개
		assertThat(limiter.keyCount()).isEqualTo(10);

		acq(limiter, "c@eduhub.local", "4.4.4.4"); // 12개 -> 만료 6개 정리 -> 6개

		assertThat(limiter.keyCount()).isEqualTo(6);
		assertThat(limiter.hasEmailKey("old0@eduhub.local")).isFalse();
		assertThat(limiter.hasEmailKey("a@eduhub.local")).isTrue();
		assertThat(limiter.hasEmailKey("c@eduhub.local")).isTrue();
	}

	@Test
	void 만료_키가_없으면_잠기지_않은_가장_오래된_키부터_지워_한도의_90퍼센트까지_줄인다() {
		LoginAttemptLimiter limiter = limiter(5, 1000, 10);
		for (int i = 0; i < 5; i++) {
			acq(limiter, "u" + i + "@eduhub.local", "1.1.1." + i); // 키 10개
			clock.advance(Duration.ofSeconds(1));
		}
		assertThat(limiter.keyCount()).isEqualTo(10);

		acq(limiter, "new@eduhub.local", "9.9.9.9"); // 12개 -> 오래된 것부터 지워 9개

		assertThat(limiter.keyCount()).isEqualTo(9);
		assertThat(limiter.hasEmailKey("u0@eduhub.local")).isFalse();
		assertThat(limiter.hasEmailKey("new@eduhub.local")).isTrue();
		assertThat(limiter.hasIpKey("9.9.9.9")).isTrue();
	}

	@Test
	void 잠긴_키는_다른_키로_한도를_채워도_지워지지_않는다() {
		LoginAttemptLimiter limiter = limiter(3, 1000, 10);
		acquire(limiter, EMAIL, IP, 3);
		for (int i = 0; i < 30; i++) {
			clock.advance(Duration.ofSeconds(1));
			acq(limiter, "other" + i + "@eduhub.local", "7.7.7." + i);
		}

		assertThat(retryAfter(limiter, EMAIL, "8.8.8.8")).isGreaterThan(0);
		assertThat(limiter.hasEmailKey(EMAIL)).isTrue();
	}

	@Test
	void 잠긴_키만으로_한도를_넘으면_새_키도_기록한다() {
		LoginAttemptLimiter limiter = limiter(1, 1000, 4);
		for (int i = 0; i < 6; i++) {
			acq(limiter, "u" + i + "@eduhub.local", IP); // 이메일 키는 모두 잠김
		}

		assertThat(limiter.keyCount()).isGreaterThan(4);
		for (int i = 0; i < 6; i++) {
			assertThat(limiter.hasEmailKey("u" + i + "@eduhub.local")).isTrue();
			int n = i;
			assertThatThrownBy(() -> acq(limiter, "u" + n + "@eduhub.local", IP))
					.isInstanceOf(LoginRateLimitedException.class);
		}
	}

	@Test
	void 잠긴_키만으로_넘친_상태에서는_연속_시도마다_정리를_반복하지_않는다() {
		LoginAttemptLimiter limiter = limiter(1, 100000, 20);
		int attempts = 1000;
		for (int i = 0; i < attempts; i++) {
			acq(limiter, "u" + i + "@eduhub.local", IP); // 이메일 키는 모두 잠김
		}

		assertThat(limiter.evictionRuns()).isLessThan(100);
		int runs = limiter.evictionRuns();

		clock.advance(Duration.ofSeconds(11));
		acq(limiter, "later@eduhub.local", IP);

		assertThat(limiter.evictionRuns()).isEqualTo(runs + 1);
	}

	@Test
	void 동시에_시도해도_통과하는_수는_한도와_정확히_같다() throws Exception {
		int threads = 16;
		int rounds = 300;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		try {
			for (int round = 0; round < rounds; round++) {
				LoginAttemptLimiter limiter = limiter(5, 100000, 100);
				CountDownLatch ready = new CountDownLatch(threads);
				CountDownLatch start = new CountDownLatch(1);
				CountDownLatch done = new CountDownLatch(threads);
				AtomicInteger passed = new AtomicInteger();
				for (int t = 0; t < threads; t++) {
					pool.submit(() -> {
						ready.countDown();
						try {
							start.await();
							for (int i = 0; i < 5; i++) {
								try {
									acq(limiter, EMAIL, IP);
									passed.incrementAndGet();
								} catch (LoginRateLimitedException e) {
									// 거부
								}
							}
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
						} finally {
							done.countDown();
						}
					});
				}
				ready.await();
				start.countDown();
				done.await();

				assertThat(passed.get()).as("round %d", round).isEqualTo(5);
				assertThat(limiter.emailFailures(EMAIL)).as("round %d", round).isEqualTo(5);
			}
		} finally {
			pool.shutdown();
		}
	}

	@Test
	void 로그용_이메일은_앞_두_글자만_남기고_가린다() {
		assertThat(LoginAttemptLimiter.maskEmail("admin@eduhub.local")).isEqualTo("ad***@eduhub.local");
		assertThat(LoginAttemptLimiter.maskEmail(null)).isEqualTo("***");
		String emoji = new String(Character.toChars(0x1F600));
		assertThat(LoginAttemptLimiter.maskEmail(emoji + emoji + "x@a.b")).isEqualTo(emoji + emoji + "***@a.b");
	}

	@Test
	void 설정을_지정하지_않으면_기본값으로_바인딩된다() {
		new ApplicationContextRunner().withUserConfiguration(PropertiesConfig.class).run(context -> {
			LoginLimitProperties p = context.getBean(LoginLimitProperties.class);
			assertThat(p.emailMaxFailures()).isEqualTo(5);
			assertThat(p.ipMaxFailures()).isEqualTo(30);
			assertThat(p.window()).isEqualTo(Duration.ofMinutes(15));
			assertThat(p.maxKeys()).isEqualTo(10000);
		});
	}

	@Test
	void 설정_값을_지정하면_그_값으로_바인딩된다() {
		new ApplicationContextRunner().withUserConfiguration(PropertiesConfig.class)
				.withPropertyValues("eduhub.auth.login-limit.email-max-failures=3",
						"eduhub.auth.login-limit.window=1m", "eduhub.auth.login-limit.max-keys=50")
				.run(context -> {
					LoginLimitProperties p = context.getBean(LoginLimitProperties.class);
					assertThat(p.emailMaxFailures()).isEqualTo(3);
					assertThat(p.ipMaxFailures()).isEqualTo(30);
					assertThat(p.window()).isEqualTo(Duration.ofMinutes(1));
					assertThat(p.maxKeys()).isEqualTo(50);
				});
	}

	@Test
	void 잘못된_설정_값은_시작을_거부한다() {
		for (String bad : new String[] { "eduhub.auth.login-limit.email-max-failures=0",
				"eduhub.auth.login-limit.ip-max-failures=-1", "eduhub.auth.login-limit.window=0s",
				"eduhub.auth.login-limit.max-keys=0" }) {
			new ApplicationContextRunner().withUserConfiguration(PropertiesConfig.class).withPropertyValues(bad)
					.run(context -> assertThat(context).hasFailed());
		}
		assertThatThrownBy(() -> new LoginLimitProperties(5, 30, Duration.ofSeconds(-1), 10))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
