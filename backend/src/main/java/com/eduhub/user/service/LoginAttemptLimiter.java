package com.eduhub.user.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.eduhub.global.error.LoginRateLimitedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 로그인 시도를 이메일별·주소별로 세어 한도를 넘으면 거부한다. 기록은 메모리에 두며(서버 1대 전제),
 * 재시작하면 사라진다.
 *
 * <p>시도는 비밀번호를 비교하기 전에 acquire로 미리 센다. 동시 요청이 확인과 기록 사이를 빠져나가
 * 한도를 넘겨 추측하는 일을 막기 위해서다. 성공하면 recordSuccess가 센 것을 돌려준다.
 * 이메일 키·주소 키를 함께 바꾸는 갱신은 하나의 락 안에서 원자적으로 한다(BCrypt 비교는 락 밖이다).
 * 잠금은 저장하지 않고 계산한다: failures가 한도 이상이고 마지막 시도로부터 window가 지나지 않았으면 잠김.
 * 한계: 잠긴 키만으로 maxKeys를 넘어도 새 키를 계속 기록하고 상한을 두지 않는다(잠긴 키는 window 뒤 만료되고,
 * 새 키를 거부하면 그 이메일이 제한 없이 추측되기 때문).
 */
@Component
public class LoginAttemptLimiter {

	private static final Logger log = LoggerFactory.getLogger(LoginAttemptLimiter.class);

	private static final String EMAIL_PREFIX = "e:";
	private static final String USER_PREFIX = "u:";
	private static final String IP_PREFIX = "ip:";
	private static final Duration EVICTION_COOLDOWN = Duration.ofSeconds(10);

	/** 시도 기록. */
	record Entry(int failures, Instant windowStart, Instant lastFailureAt) {
	}

	private final LoginLimitProperties properties;
	private final Clock clock;
	private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
	private final Object lock = new Object();
	private boolean overflowWarned;
	/** 마지막 정리가 목표(90%)까지 줄이지 못했는지, 그 시각과 크기. 못 줄였으면 잠시 정리를 다시 하지 않는다. */
	private boolean shortfall;
	private Instant lastEvictionAt = Instant.MIN;
	private int lastEvictionSize;
	private int evictionRuns;

	public LoginAttemptLimiter(LoginLimitProperties properties, Clock clock) {
		this.properties = properties;
		this.clock = clock;
	}

	/** acquire가 돌려주는 토큰. recordSuccess가 센 시도를 돌려받을 때 쓴다(주소 기록의 창 시작 시각을 담는다). */
	public record Attempt(String accountKey, String ip, Instant ipWindowStart) {
	}

	/**
	 * 계정 키를 만든다. 사용자를 찾았으면 사용자 id 키(u:id), 없으면 정규화한 입력 이메일 키(e:...)다.
	 * DB 콜레이션(utf8mb4_0900_ai_ci)은 악센트·전각·대소문자가 다른 표기를 같은 사용자로 해석하므로,
	 * 이메일 문자열만 키로 쓰면 표기를 바꿔 한도를 우회할 수 있다.
	 */
	public static String accountKey(Long userId, String email) {
		if (userId != null) {
			return USER_PREFIX + userId;
		}
		return EMAIL_PREFIX + (email == null ? "" : email.trim().toLowerCase(Locale.ROOT));
	}

	/**
	 * 시도를 미리 센다. 계정·주소 키 중 하나라도 잠겨 있으면 아무 키도 올리지 않고 남은 초(올림, 둘 중 큰 값)를
	 * 담아 LoginRateLimitedException을 던진다(거부는 세지 않는다). 통과하면 recordSuccess용 토큰을 돌려준다.
	 */
	public Attempt acquire(String accountKey, String ip) {
		String ipKey = ipKey(ip);
		boolean accountReachedMax;
		boolean ipReachedMax;
		boolean overflow = false;
		Instant ipWindowStart;
		synchronized (lock) {
			Instant now = clock.instant();
			Entry accountEntry = entries.get(accountKey);
			Entry ipEntry = entries.get(ipKey);
			int accountMax = properties.emailMaxFailures();
			int ipMax = properties.ipMaxFailures();
			long remaining = Math.max(remainingSeconds(accountEntry, accountMax, now),
					remainingSeconds(ipEntry, ipMax, now));
			if (remaining > 0) {
				throw new LoginRateLimitedException(remaining);
			}
			Entry accountNext = next(accountEntry, accountMax, now);
			Entry ipNext = next(ipEntry, ipMax, now);
			entries.put(accountKey, accountNext);
			entries.put(ipKey, ipNext);
			accountReachedMax = accountNext.failures() == accountMax;
			ipReachedMax = ipNext.failures() == ipMax;
			ipWindowStart = ipNext.windowStart();
			overflow = evictIfNeeded(now, accountKey, ipKey);
		}
		if (accountReachedMax) {
			log.warn("로그인 시도 한도 도달: 계정 {} ({}회째 시도, 이 시도가 성공하면 돌려받는다, 실패면 {} 동안 거부)",
					describe(accountKey), properties.emailMaxFailures(), properties.window());
		}
		if (ipReachedMax) {
			log.warn("로그인 시도 한도 도달: 주소 {} ({}회째 시도, 이 시도가 성공하면 돌려받는다, 실패면 {} 동안 거부)", ip,
					properties.ipMaxFailures(), properties.window());
		}
		if (overflow) {
			log.warn("로그인 시도 기록 키가 최대 {}개를 넘었습니다. 잠긴 키는 지우지 않아 잠시 한도를 넘깁니다.", properties.maxKeys());
		}
		return new Attempt(accountKey, ip, ipWindowStart);
	}

	/**
	 * 로그인 성공: 계정 키를 지우고, 주소 키는 이번 시도만큼(1) 돌려준다. 주소 기록의 창이 그 사이 바뀌었으면
	 * (토큰의 창 시작 시각과 다르면) 새 창의 횟수를 깎지 않는다.
	 * acquire를 통과한 시도가 성공했을 때만 그 토큰으로 부른다.
	 */
	public void recordSuccess(Attempt attempt) {
		synchronized (lock) {
			entries.remove(attempt.accountKey());
			String ipKey = ipKey(attempt.ip());
			Entry ipEntry = entries.get(ipKey);
			if (ipEntry != null && ipEntry.windowStart().equals(attempt.ipWindowStart())) {
				if (ipEntry.failures() <= 1) {
					entries.remove(ipKey);
				} else {
					entries.put(ipKey, new Entry(ipEntry.failures() - 1, ipEntry.windowStart(), ipEntry.lastFailureAt()));
				}
			}
		}
	}

	/**
	 * 모든 기록을 지운다. 테스트에서 상태를 초기화하는 용도이며 운영 코드에서 부르지 않는다.
	 */
	public void clear() {
		synchronized (lock) {
			entries.clear();
			overflowWarned = false;
			shortfall = false;
			evictionRuns = 0;
		}
	}

	/** 테스트용: 정리를 실제로 수행한 횟수. */
	int evictionRuns() {
		synchronized (lock) {
			return evictionRuns;
		}
	}

	/** 테스트용: 이메일 키의 현재 횟수. 기록이 없으면 0. */
	int emailFailures(String email) {
		return failures(accountKey(null, email));
	}

	/** 테스트용: 계정 키의 현재 횟수. */
	int failures(String accountKey) {
		Entry entry = entries.get(accountKey);
		return entry == null ? 0 : entry.failures();
	}

	/** 테스트용: 주소 키의 현재 횟수. 기록이 없으면 0. */
	int ipFailures(String ip) {
		Entry entry = entries.get(ipKey(ip));
		return entry == null ? 0 : entry.failures();
	}

	/** 테스트용: 이메일 키 기록이 있는지. */
	boolean hasEmailKey(String email) {
		return entries.containsKey(accountKey(null, email));
	}

	/** 테스트용: 주소 키 기록이 있는지. */
	boolean hasIpKey(String ip) {
		return entries.containsKey(ipKey(ip));
	}

	/** 테스트용: 기록 키 총 개수. */
	int keyCount() {
		return entries.size();
	}

	/** 이번 시도를 센 다음 기록. 기록이 없거나 창이 끝났고 잠기지 않았으면 새로 시작한다(잠금 중에는 리셋하지 않는다). */
	private Entry next(Entry old, int max, Instant now) {
		if (old == null || (windowOver(old, now) && !isLocked(old, max, now))) {
			return new Entry(1, now, now);
		}
		return new Entry(old.failures() + 1, old.windowStart(), now);
	}

	private boolean windowOver(Entry entry, Instant now) {
		return !now.isBefore(entry.windowStart().plus(properties.window()));
	}

	private boolean isLocked(Entry entry, int max, Instant now) {
		return entry != null && entry.failures() >= max && now.isBefore(entry.lastFailureAt().plus(properties.window()));
	}

	/** 잠겨 있으면 남은 시간을 나노초까지 반영해 초 단위로 올림, 아니면 0. */
	private long remainingSeconds(Entry entry, int max, Instant now) {
		if (!isLocked(entry, max, now)) {
			return 0;
		}
		long nanos = Duration.between(now, entry.lastFailureAt().plus(properties.window())).toNanos();
		return (nanos + 999_999_999L) / 1_000_000_000L;
	}

	private boolean isLockedKey(String key, Entry entry, Instant now) {
		int max = key.startsWith(IP_PREFIX) ? properties.ipMaxFailures() : properties.emailMaxFailures();
		return isLocked(entry, max, now);
	}

	/**
	 * 키 수가 maxKeys를 넘으면 90%까지 줄인다. 1단계 만료 키, 2단계 잠기지 않은 키를 windowStart 오래된 순으로.
	 * 잠긴 키와 이번에 기록한 키는 지우지 않는다. 그래도 넘으면 true(잠시 한도를 넘김, 경고는 한 번만).
	 * lock을 잡고 부른다.
	 */
	private boolean evictIfNeeded(Instant now, String... protectedKeys) {
		int max = properties.maxKeys();
		if (entries.size() <= max) {
			overflowWarned = false;
			return false;
		}
		int target = (int) (max * 9L / 10);
		int sizeBefore = entries.size();
		if (shortfall && now.isBefore(lastEvictionAt.plus(EVICTION_COOLDOWN))
				&& sizeBefore < lastEvictionSize * 11L / 10) {
			return warnOverflowOnce();
		}
		evictionRuns++;
		entries.entrySet().removeIf(e -> !e.getKey().equals(protectedKeys[0]) && !e.getKey().equals(protectedKeys[1])
				&& windowOver(e.getValue(), now) && !isLockedKey(e.getKey(), e.getValue(), now));
		if (entries.size() > target) {
			List<Map.Entry<String, Entry>> candidates = new ArrayList<>();
			for (Map.Entry<String, Entry> e : entries.entrySet()) {
				if (!e.getKey().equals(protectedKeys[0]) && !e.getKey().equals(protectedKeys[1])
						&& !isLockedKey(e.getKey(), e.getValue(), now)) {
					candidates.add(e);
				}
			}
			candidates.sort(Comparator.comparing(e -> e.getValue().windowStart()));
			for (Map.Entry<String, Entry> e : candidates) {
				if (entries.size() <= target) {
					break;
				}
				entries.remove(e.getKey(), e.getValue());
			}
		}
		shortfall = entries.size() > target;
		lastEvictionAt = now;
		lastEvictionSize = entries.size();
		if (entries.size() > max) {
			return warnOverflowOnce();
		}
		overflowWarned = false;
		return false;
	}

	private boolean warnOverflowOnce() {
		boolean first = !overflowWarned;
		overflowWarned = true;
		return first;
	}

	private static String ipKey(String ip) {
		return IP_PREFIX + ip;
	}

	/** 로그용: 사용자 키는 userId=id, 이메일 키는 마스킹한 이메일. */
	private static String describe(String accountKey) {
		if (accountKey.startsWith(USER_PREFIX)) {
			return "userId=" + accountKey.substring(USER_PREFIX.length());
		}
		return maskEmail(accountKey.substring(EMAIL_PREFIX.length()));
	}

	/** 로그용: 앞 두 글자(코드포인트 기준)만 남기고 가린다(ad***@eduhub.local). */
	static String maskEmail(String email) {
		String normalized = email == null ? "" : email.trim();
		int at = normalized.indexOf('@');
		String local = at < 0 ? normalized : normalized.substring(0, at);
		String domain = at < 0 ? "" : normalized.substring(at);
		int keep = local.offsetByCodePoints(0, Math.min(2, local.codePointCount(0, local.length())));
		return local.substring(0, keep) + "***" + domain;
	}
}
