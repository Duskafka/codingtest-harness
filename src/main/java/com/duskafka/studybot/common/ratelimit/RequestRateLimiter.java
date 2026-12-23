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
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * 로그인한 사용자가 같은 요청을 몰아 보내지 못하게 한다 (S25, security.md 9.7 '남용 방지'). 요청 종류와 사용자마다 토큰 버킷 하나로 세고,
 * 넘으면 429다 ({@link TooManyRequestsException}). 받아들인 요청뿐 아니라 404·409로 끝날 요청도 센다. 컨트롤러 메서드에 오기 전에 끝난 요청
 * (로그인 안 함 401, CSRF 403, 본문 검증 400)은 세지 않는다.
 *
 * <p>버킷은 이 서버의 메모리에 둔다. 앱은 한 대이고 Redis는 쓰지 않는다 (OD-03). 재시작하면 처음부터 다시 센다. 버킷은 로그인한 사용자 수에
 * 요청 종류 수를 곱한 만큼만 생기므로 비우지 않는다.
 */
@Component
public class RequestRateLimiter {

	/**
	 * 한 사용자가 한꺼번에 보낼 수 있는 수이자 {@link #PERIOD} 동안 다시 차는 수. 요청 종류마다 같다 (사람이 정함, 2026-12-23 S25 세션 "셋 다
	 * 1분에 20번"). 한꺼번에 다 쓴 뒤 차는 대로 계속 보내면 처음 1분 안에는 39번까지 받는다.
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
	 * 버킷이 시스템 시계 대신 주입된 {@link Clock}으로 시간을 읽게 한다. 시계가 뒤로 가면 마지막으로 채운 시각을 다시 지날 때까지 차지 않는다.
	 * 한도보다 더 받는 일은 없다.
	 */
	private record ClockTimeMeter(Clock clock) implements TimeMeter {

		@Override
		public long currentTimeNanos() {
			Instant now = this.clock.instant();
			return TimeUnit.SECONDS.toNanos(now.getEpochSecond()) + now.getNano();
		}

		@Override
		public boolean isWallClockBased() {
			return true;
		}

	}

}
