package com.duskafka.studybot.github.ops;

import com.duskafka.studybot.github.recovery.WebhookRecoveryJob;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * 알림이 없는 {@code DEAD}·{@code GAVE_UP}을 찾아 알린다 (S24 만들 것 3). 알림은 상태를 바꿀 때 함께 남기니, 여기서 새로 남기는 것은 S24를
 * 배포하기 전에 생긴 건이다.
 *
 * <p>아직 손쓸 수 있는 것만 알린다 (사람이 정함 2026-12-23 S24 세션 "손쓸 수 있는 것만"): 원본이 남아 다시 처리할 수 있는 {@code DEAD}(받은 지 14일,
 * R16)와 원래 전달이 3일 안이라 GitHub에서 다시 보낼 수 있는 {@code GAVE_UP}[S35]이다. 이미 알린 것은 키가 같아 넘어간다.
 */
@Component
@RequiredArgsConstructor
public class WebhookAlertReconciler {

	private final JdbcClient jdbc;

	private final WebhookAlerts alerts;

	private final Clock clock;

	public void run() {
		List<Dead> dead = this.jdbc.sql("""
				select id, delivery_id, event_type from studybot.webhook_inbox
				where status = 'DEAD' and payload is not null order by id
				""").query(Dead.class).list();
		dead.forEach(row -> this.alerts.dead(row.id(), row.deliveryId(), row.eventType()));
		List<GaveUp> gaveUp = this.jdbc.sql("""
				select delivery_guid, event_type, original_delivered_at from studybot.webhook_redeliveries
				where status = 'GAVE_UP' and original_delivered_at > :after order by id
				""")
			.param("after",
					OffsetDateTime.ofInstant(this.clock.instant().minus(WebhookRecoveryJob.REDELIVERY_WINDOW), ZoneOffset.UTC))
			.query(GaveUp.class)
			.list();
		gaveUp.forEach(row -> this.alerts.gaveUp(row.deliveryGuid(), row.eventType(), row.originalDeliveredAt().toInstant()));
	}

	private record Dead(long id, String deliveryId, String eventType) {
	}

	private record GaveUp(String deliveryGuid, String eventType, OffsetDateTime originalDeliveredAt) {
	}

}
