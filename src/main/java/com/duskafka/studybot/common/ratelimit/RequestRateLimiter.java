package com.duskafka.studybot.common.ratelimit;

import com.duskafka.studybot.common.error.TooManyRequestsException;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 로그인한 사용자가 같은 요청을 몰아 보내지 못하게 한다 (S25, security.md 9.7 '남용 방지'). 요청 종류와 사용자마다 토큰 버킷 하나로 세고,
 * 넘으면 429다 ({@link TooManyRequestsException}). 컨트롤러 메서드에 들어온 요청은 400·404·409로 끝나도 센다 (예: 이의 신청의 대상이
 * 빠지거나 겹친 400). 그 전에 끝난 요청(로그인 안 함 401, CSRF 403, {@code @Valid} 본문 검증 400)은 세지 않는다.
 *
 * <p>디스코드의 {@code /연결}(S30)만 로그인한 사용자가 아니라 디스코드 사용자마다 센다 ({@link RateLimitedRequest#DISCORD_LINK}).
 *
 * <p>버킷은 이 서버의 메모리에 둔다. 앱은 한 대이고 Redis는 쓰지 않는다 (OD-03). 재시작하면 처음부터 다시 센다. 버킷은 로그인한 사용자 수에
 * 요청 종류 수를 곱한 만큼과 {@code /연결}을 친 디스코드 사용자 수만큼만 생기므로 비우지 않는다.
 */
@Component
public class RequestRateLimiter {

	/**
	 * 한 사용자가 한꺼번에 보낼 수 있는 수이자 {@link #PERIOD} 동안 다시 차는 수. 요청 종류마다 같다 (사람이 정함, 2026-12-23 S25 세션 "셋 다
	 * 1분에 20번". 만들기와 GitHub·디스코드를 부르는 요청도 같은 값으로 정함, 2026-12-26). 한꺼번에 다 쓴 뒤 차는 대로 계속 보내면 처음 1분 안에는 39번까지 받는다.
	 */
	static final int LIMIT = 20;

	/** 다 쓴 버킷이 다시 차는 시간. 조금씩 차서 3초마다 한 번씩 돌아온다. */
	static final Duration PERIOD = Duration.ofMinutes(1);

	private final Map<Key, Bucket> buckets = new ConcurrentHashMap<>();

	private final TimeMeter timeMeter;

	public RequestRateLimiter(Clock clock) {
		this.timeMeter = new ClockTimeMeter(clock);
	}

	/**
	 * 요청 하나를 센다. 처리를 시작하기 전에 부른다.
	 *
	 * @param userId 보낸 사용자. 무엇의 ID인지는 {@link RateLimitedRequest}에 적혀 있다
	 * @throws TooManyRequestsException 이 사용자가 이 요청을 너무 자주 보냈을 때. 거절한 요청은 세지 않는다
	 */
	public void check(RateLimitedRequest request, long userId) {
		Bucket bucket = this.buckets.computeIfAbsent(new Key(request, userId), key -> newBucket());
		ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
		if (!probe.isConsumed()) {
			throw new TooManyRequestsException(Duration.ofNanos(probe.getNanosToWaitForRefill()));
		}
	}

	private Bucket newBucket() {
		return Bucket.builder()
			.addLimit(limit -> limit.capacity(LIMIT).refillGreedy(LIMIT, PERIOD))
			.withCustomTimePrecision(this.timeMeter)
			.build();
	}

	private record Key(RateLimitedRequest request, long userId) {
	}

	/**
	 * 버킷이 시스템 시계 대신 주입된 {@link Clock}으로 시간을 읽게 한다. 시각이 아니라 {@code Clock}이 앞으로 간 만큼만 더한 시간을 준다.
	 * Bucket4j는 시간이 뒤로 가면 마지막으로 채운 시각을 다시 지날 때까지 채우지 않아서, 서버 시계를 뒤로 맞추면 한도를 다 쓴 사용자가 그만큼 더
	 * 막히기 때문이다 (PR #133 CodeRabbit 리뷰).
	 */
	private static final class ClockTimeMeter implements TimeMeter {

		private final Clock clock;

		private Instant lastRead;

		private long elapsedNanos;

		private ClockTimeMeter(Clock clock) {
			this.clock = clock;
			this.lastRead = clock.instant();
		}

		@Override
		public synchronized long currentTimeNanos() {
			Instant now = this.clock.instant();
			if (now.isAfter(this.lastRead)) {
				this.elapsedNanos += Duration.between(this.lastRead, now).toNanos();
			}
			this.lastRead = now;
			return this.elapsedNanos;
		}

		@Override
		public boolean isWallClockBased() {
			return false;
		}

	}

}
