package com.duskafka.studybot.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.common.error.TooManyRequestsException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

/** 요청 수 제한 (S25, security.md 9.7). 셋 다 1분에 20번이다 (사람이 정함 2026-12-23 S25 세션 "셋 다 1분에 20번"). */
class RequestRateLimiterTest {

	private static final long ALICE = 1;

	private static final long BOB = 2;

	private final MutableClock clock = new MutableClock();

	private final RequestRateLimiter limiter = new RequestRateLimiter(clock);

	/** 지금 시각에 이어서 보내 받은 수. 100번 안에 거절되지 않으면 100이다. */
	private int accepted(RateLimitedRequest request, long userId) {
		for (int count = 0; count < 100; count++) {
			if (!accepts(request, userId)) {
				return count;
			}
		}
		return 100;
	}

	private boolean accepts(RateLimitedRequest request, long userId) {
		try {
			limiter.check(request, userId);
			return true;
		}
		catch (TooManyRequestsException ex) {
			return false;
		}
	}

	@Test
	@DisplayName("S25: 한꺼번에 20번까지 받고, 다 쓰면 3초에 1번씩 돌아온다. 1분이 지나면 다시 20번이고 더 쌓이지 않는다")
	void refillsAsTimePasses() {
		assertThat(accepted(RateLimitedRequest.SELF_REPORT, ALICE)).isEqualTo(20);

		clock.advance(Duration.ofMillis(2999));
		assertThat(accepted(RateLimitedRequest.SELF_REPORT, ALICE)).as("3초 전").isZero();
		clock.advance(Duration.ofMillis(1));
		assertThat(accepted(RateLimitedRequest.SELF_REPORT, ALICE)).as("3초").isEqualTo(1);
		clock.advance(Duration.ofMinutes(1));
		assertThat(accepted(RateLimitedRequest.SELF_REPORT, ALICE)).as("1분 더").isEqualTo(20);
		clock.advance(Duration.ofDays(30));
		assertThat(accepted(RateLimitedRequest.SELF_REPORT, ALICE)).as("한 달 뒤").isEqualTo(20);
	}

	@Test
	@DisplayName("S25: 거절하면 다시 보낼 수 있을 때까지 남은 초를 올림해 Retry-After로 알린다. 거절된 요청은 기다리는 시간을 늘리지 않는다")
	void tellsWhenToRetry() {
		accepted(RateLimitedRequest.APPEAL, ALICE);

		assertThat(retryAfter()).isEqualTo("3");
		clock.advance(Duration.ofMillis(1500));
		assertThat(retryAfter()).as("1.5초 남음").isEqualTo("2");
		clock.advance(Duration.ofMillis(500));
		assertThat(retryAfter()).as("1초 남음").isEqualTo("1");
		clock.advance(Duration.ofSeconds(1));
		limiter.check(RateLimitedRequest.APPEAL, ALICE);
	}

	private String retryAfter() {
		List<String> values = new ArrayList<>();
		assertThatExceptionOfType(TooManyRequestsException.class)
			.isThrownBy(() -> limiter.check(RateLimitedRequest.APPEAL, ALICE))
			.satisfies(ex -> values.add(ex.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)));
		return values.getFirst();
	}

	@Test
	@DisplayName("S25: 서버 시계가 뒤로 가도 알려 준 시간 뒤에는 다시 받고, 한도보다 더 받지는 않는다")
	void clockMovingBackwardsDoesNotExtendTheWait() {
		accepted(RateLimitedRequest.APPEAL, ALICE);

		clock.advance(Duration.ofHours(-1));
		assertThat(retryAfter()).isEqualTo("3");
		clock.advance(Duration.ofSeconds(3));
		assertThat(accepted(RateLimitedRequest.APPEAL, ALICE)).as("3초 뒤").isEqualTo(1);
		clock.advance(Duration.ofMinutes(1));
		assertThat(accepted(RateLimitedRequest.APPEAL, ALICE)).as("1분 더").isEqualTo(20);
	}

	@Test
	@DisplayName("S25: 사용자마다, 요청 종류마다 따로 센다")
	void countsPerUserAndRequest() {
		assertThat(accepted(RateLimitedRequest.SELF_REPORT, ALICE)).isEqualTo(20);

		assertThat(accepted(RateLimitedRequest.SELF_REPORT, BOB)).as("다른 사용자").isEqualTo(20);
		assertThat(accepted(RateLimitedRequest.APPEAL, ALICE)).as("이의 신청").isEqualTo(20);
		assertThat(accepted(RateLimitedRequest.INVITATION_ACCEPT, ALICE)).as("초대 수락").isEqualTo(20);
	}

	@Test
	@DisplayName("S25: 한 사용자의 요청이 동시에 몰려도 20번만 받는다")
	void concurrentRequestsShareTheLimit() throws Exception {
		int threads = 8;
		CyclicBarrier start = new CyclicBarrier(threads);
		Callable<Integer> burst = () -> {
			start.await(10, TimeUnit.SECONDS);
			int count = 0;
			for (int i = 0; i < 10; i++) {
				count += accepts(RateLimitedRequest.INVITATION_ACCEPT, ALICE) ? 1 : 0;
			}
			return count;
		};
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		int total = 0;
		try {
			List<Future<Integer>> counts = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				counts.add(executor.submit(burst));
			}
			for (Future<Integer> count : counts) {
				total += count.get(20, TimeUnit.SECONDS);
			}
		}
		finally {
			executor.shutdownNow();
		}

		assertThat(total).isEqualTo(20);
	}

	@Test
	@DisplayName("S25 후속: GitHub 연결 화면의 자동 확인(3초마다 1분까지)은 한도에 걸리지 않는다. 그 앞에 화면을 여러 번 새로 열었어도 그렇다")
	void pollingOfTheConnectionPageIsNeverRejected() {
		for (int opened = 1; opened <= 10; opened++) {
			assertThat(accepts(RateLimitedRequest.GITHUB_REPOSITORIES, ALICE)).as("%d번째 새로 고침", opened).isTrue();
		}
		for (int second = 3; second <= 60; second += 3) {
			clock.advance(Duration.ofSeconds(3));
			assertThat(accepts(RateLimitedRequest.GITHUB_REPOSITORIES, ALICE)).as("%d초 뒤 자동 확인", second).isTrue();
		}
	}

}
