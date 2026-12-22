package com.duskafka.studybot.appeal.expiry;

import com.duskafka.studybot.appeal.persistence.AppealRow;
import com.duskafka.studybot.appeal.service.AppealExpiryService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 7일 자동 기각 작업 (S22 만들 것 5, R11, OD-12). 스케줄은 {@link AppealExpirySchedule}이 건다 (10분마다, ShedLock).
 *
 * <ul>
 * <li>이의마다 트랜잭션 하나다. 하나의 오류가 다른 이의를 막지 않는다 (판정 배치와 같은 방식).</li>
 * <li>두 번 돌아도 같다: 이미 닫힌 이의는 고르지 않고, 겹쳐 돌아도 이의 행을 잠근 뒤 다시 본다.</li>
 * </ul>
 *
 * <p>지표: {@code studybot.appeal.expiry.errors}(닫지 못한 이의 수).
 */
@Slf4j
@Component
public class AppealExpiryBatch {

	private static final int CHUNK = 100;

	private final AppealExpiryService expiry;

	private final Counter errorCounter;

	AppealExpiryBatch(AppealExpiryService expiry, MeterRegistry meterRegistry) {
		this.expiry = expiry;
		this.errorCounter = Counter.builder("studybot.appeal.expiry.errors")
			.description("자동 기각하지 못한 이의 수")
			.register(meterRegistry);
	}

	/**
	 * 결정 기한이 지난 열린 이의를 모두 닫는다.
	 *
	 * @return 닫은 이의 수
	 */
	public int run() {
		int expired = 0;
		long afterId = 0;
		List<AppealRow> chunk;
		do {
			chunk = this.expiry.overdueAfter(afterId, CHUNK);
			for (AppealRow appeal : chunk) {
				expired += expire(appeal) ? 1 : 0;
				afterId = appeal.id();
			}
		}
		while (chunk.size() == CHUNK);
		if (expired > 0) {
			log.info("이의 자동 기각: {}건", expired);
		}
		return expired;
	}

	private boolean expire(AppealRow appeal) {
		try {
			return this.expiry.expire(appeal);
		}
		catch (RuntimeException ex) {
			log.error("이의를 자동 기각하지 못했어요: appeal={}", appeal.id(), ex);
			this.errorCounter.increment();
			return false;
		}
	}

}
