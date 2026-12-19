package com.duskafka.studybot.github.inbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 수신함 워커 설정 ({@code studybot.github.inbox.*}, S18). 주기({@code cron}, {@code metrics-cron})는 {@link InboxSchedule}의
 * {@code @Scheduled}가 읽는다.
 *
 * @param backoffBase 첫 실패 뒤 다시 시도할 때까지의 간격. n번째 실패 뒤에는 이 값 × 2^(n−1)을 기다린다 ({@link InboxRetryPolicy}). 운영은
 * 기본값(30초)이다. 측정 실험만 줄인다 (docs/experiments/S18-inbox-worker.md)
 */
@ConfigurationProperties("studybot.github.inbox")
public record InboxProperties(@DefaultValue("30s") Duration backoffBase) {

	public InboxProperties {
		if (backoffBase.isNegative() || backoffBase.isZero()) {
			throw new IllegalArgumentException("다시 시도 간격은 0보다 커야 해요: " + backoffBase);
		}
	}

}
