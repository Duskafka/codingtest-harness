package com.duskafka.studybot.github.inbox;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import com.duskafka.studybot.github.persistence.WebhookInboxRepository.StatusCount;
import com.duskafka.studybot.github.persistence.WebhookInboxStatus;
import com.duskafka.studybot.github.webhook.HandlingResult;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * 수신함 지표 (S18 만들 것 6, infra.md 9.9, metrics.md 10.2). 외부 노출은 지금처럼 {@code health}만이다.
 *
 * <ul>
 * <li>{@value #DELAY}: 워커가 처리한 행의 처리 지연(처리한 시각 − 받은 시각). p95를 게시한다. 관리자 재처리는 사람이 누른 시각이라 넣지
 * 않는다 (S18 PR 판단 기록).</li>
 * <li>{@value #PROCESSED}{@code {event, result}}: 처리를 마친 수 ({@code result}: PROCESSED·IGNORED).</li>
 * <li>{@value #FAILED}{@code {event}}: 처리에 실패한 시도 수 (실패를 남기지 못한 시도도 센다).</li>
 * <li>{@value #DEAD}{@code {event}}: DEAD가 된 수. DEAD 알림이다 (운영 채널 알림은 S24).</li>
 * <li>{@value #ROWS}{@code {status}}: 대기(RECEIVED)·FAILED·DEAD 행 수. 1분마다 DB에서 센다 ({@link #refreshRowCounts},
 * {@link InboxSchedule}).</li>
 * <li>{@value #RECOVERED}{@code {event}}: 누락 복구가 재전송을 요청해 받아 처리한 전달 수 (S19 만들 것 5, metrics.md 10.2 '웹훅 누락 복구
 * 건수', 5.14 누락률). 재전송 기록을 처음 RECEIVED로 바꾼 처리만 센다. 복구 작업 쪽 지표는 {@code github.recovery.RecoveryMetrics}.</li>
 * </ul>
 */
@Component
public class InboxMetrics {

	static final String DELAY = "studybot.webhook.inbox.delay";

	static final String PROCESSED = "studybot.webhook.inbox.processed";

	static final String FAILED = "studybot.webhook.inbox.failed";

	static final String DEAD = "studybot.webhook.inbox.dead";

	static final String ROWS = "studybot.webhook.inbox.rows";

	static final String RECOVERED = "studybot.webhook.recovery.recovered";

	private static final List<WebhookInboxStatus> COUNTED = List.of(WebhookInboxStatus.RECEIVED,
			WebhookInboxStatus.FAILED, WebhookInboxStatus.DEAD);

	private final MeterRegistry registry;

	private final WebhookInboxRepository inboxRepository;

	private final DailyStats dailyStats;

	private final Timer delay;

	/** 게이지가 읽는 값. 게이지는 값 객체를 약하게 잡으니 여기서 붙잡아 둔다. */
	private final Map<WebhookInboxStatus, AtomicLong> rows = new EnumMap<>(WebhookInboxStatus.class);

	InboxMetrics(MeterRegistry registry, WebhookInboxRepository inboxRepository, DailyStats dailyStats) {
		this.registry = registry;
		this.inboxRepository = inboxRepository;
		this.dailyStats = dailyStats;
		this.delay = Timer.builder(DELAY)
			.description("웹훅 처리 지연: 워커가 처리한 시각 - 받은 시각")
			.publishPercentiles(0.95)
			.register(registry);
		for (WebhookInboxStatus status : COUNTED) {
			AtomicLong value = new AtomicLong();
			this.rows.put(status, value);
			Gauge.builder(ROWS, value, AtomicLong::get)
				.description("수신함의 대기·실패·DEAD 행 수 (1분마다 셈)")
				.tag("status", status.name())
				.register(registry);
		}
	}

	void processed(String event, HandlingResult result, Duration processingDelay) {
		this.delay.record(processingDelay.isNegative() ? Duration.ZERO : processingDelay);
		this.dailyStats.time(DailyStat.WEBHOOK_DELAY, processingDelay);
		Counter.builder(PROCESSED).tag("event", event).tag("result", result.name()).register(this.registry).increment();
	}

	void failed(String event) {
		Counter.builder(FAILED).tag("event", event).register(this.registry).increment();
	}

	void dead(String event) {
		Counter.builder(DEAD).tag("event", event).register(this.registry).increment();
	}

	void recovered(String event) {
		this.dailyStats.count(DailyStat.WEBHOOK_RECOVERED, 1);
		Counter.builder(RECOVERED)
			.description("누락 복구가 재전송을 요청해 받아 처리한 웹훅 전달 수")
			.tag("event", event)
			.register(this.registry)
			.increment();
	}

	/** 대기·FAILED·DEAD 행 수를 DB에서 다시 센다. */
	public void refreshRowCounts() {
		Map<WebhookInboxStatus, Long> counts = new EnumMap<>(WebhookInboxStatus.class);
		for (StatusCount count : this.inboxRepository.countUnfinishedByStatus()) {
			counts.put(WebhookInboxStatus.valueOf(count.getStatus()), count.getCount());
		}
		for (WebhookInboxStatus status : COUNTED) {
			this.rows.get(status).set(counts.getOrDefault(status, 0L));
		}
	}

}
