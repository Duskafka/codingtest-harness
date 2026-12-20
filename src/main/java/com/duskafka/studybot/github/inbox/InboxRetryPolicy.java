package com.duskafka.studybot.github.inbox;

import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * 처리에 실패한 수신함 행을 언제 다시 시도하고 언제 그만두는지 (S18 만들 것 3, 5.3 상태도 '재시도 5회 초과'). 사람이 정함 (2026-12-18 S18
 * 세션 "30초부터 2배").
 *
 * <ul>
 * <li>n번째 실패 뒤 다음 시도는 기준 간격(기본 30초) × 2^(n−1) 뒤다: 30초, 1분, 2분, 4분, 8분.</li>
 * <li>첫 시도와 재시도 5번, 모두 {@value #MAX_ATTEMPTS}번 해 본다. {@value #MAX_ATTEMPTS}번째 실패에 DEAD가 된다. 첫 실패부터 DEAD까지
 * 15분 30초쯤 걸린다. GitHub가 실패한 전달을 3일 안에 다시 보낼 수 있으니(Recent Deliveries [S35]) 그 안에 사람이 볼 수 있다.</li>
 * </ul>
 */
@Component
class InboxRetryPolicy {

	/** 해 보는 최대 횟수 (첫 시도 + 재시도 5번). */
	static final int MAX_ATTEMPTS = 6;

	private final Duration backoffBase;

	InboxRetryPolicy(InboxProperties properties) {
		this.backoffBase = properties.backoffBase();
	}

	/** 이번 실패로 시도 횟수가 {@code attempts}가 되면 그만두는지. */
	boolean isExhausted(int attempts) {
		return attempts >= MAX_ATTEMPTS;
	}

	/**
	 * @param failedAt 실패한 시각
	 * @param attempts 이번 실패까지 센 시도 횟수 (1 이상)
	 * @return 다음 시도 시각
	 */
	Instant nextAttemptAt(Instant failedAt, int attempts) {
		if (attempts < 1) {
			throw new IllegalArgumentException("시도 횟수는 1 이상이어야 해요: " + attempts);
		}
		return failedAt.plus(this.backoffBase.multipliedBy(1L << Math.min(attempts - 1, MAX_ATTEMPTS)));
	}

}
