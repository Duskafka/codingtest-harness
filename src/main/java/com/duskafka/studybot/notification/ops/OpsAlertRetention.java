package com.duskafka.studybot.notification.ops;

import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 운영 알림 보관 기간: 남긴 지 90일이 지나면 지운다. 사용자 알림 기록과 같은 기간이다 (S24 PR 판단 기록). 개인정보는 없고 수가 적어 나눠 지우지 않는다.
 *
 * <p>지운 뒤 같은 일을 다시 알리지 않는다: 다시 살피는 {@code DEAD}는 원본이 14일, {@code GAVE_UP}은 원래 전달이 3일 안인 것뿐이다.
 */
@Component
@RequiredArgsConstructor
class OpsAlertRetention {

	static final Duration RETENTION = Duration.ofDays(90);

	private final OpsAlertQueue queue;

	private final Clock clock;

	/** @return 지운 행 수 */
	int deleteExpired() {
		return this.queue.deleteCreatedUntil(this.clock.instant().minus(RETENTION));
	}

}
