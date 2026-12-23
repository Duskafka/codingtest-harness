package com.duskafka.studybot.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.common.ops.OpsAlertKind;
import com.duskafka.studybot.common.ops.OpsAlertRows;
import com.duskafka.studybot.common.ops.OpsAlertRows.OpsAlertRow;
import com.duskafka.studybot.github.GithubApiStub.Delivery;
import com.duskafka.studybot.github.inbox.InboxOutcome;
import com.duskafka.studybot.github.ops.WebhookAlertReconciler;
import com.duskafka.studybot.github.recovery.WebhookRecoveryJob;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * S24 만들 것 3: 수신함 {@code DEAD}와 누락 복구 {@code GAVE_UP}을 운영 채널로 알린다 (docs/progress.md 2026-12-20 S18 후속·S19). 상태를 바꾸는
 * 트랜잭션에서 알림도 남기고(사람이 정함 2026-12-23 "새 테이블 ops_alerts"), 알림이 없는 이전 건은 손쓸 수 있는 것만 대조로 알린다
 * ("손쓸 수 있는 것만").
 */
class WebhookOpsAlertIntegrationTest extends WebhookTestSupport {

	private static final byte[] PUSH = payload("push.json");

	private static final Instant T0 = Instant.parse("2026-11-20T03:00:00Z");

	private static final AtomicLong NEXT_GITHUB_DELIVERY_ID = new AtomicLong(70_000_000_000L);

	private static final String RAW_ERROR = "원문에 든 내용";

	@Autowired
	private WebhookRecoveryJob recoveryJob;

	@Autowired
	private WebhookAlertReconciler reconciler;

	private OpsAlertRows alerts;

	private final List<Long> insertedInboxIds = new ArrayList<>();

	@BeforeEach
	void setUp() {
		alerts = new OpsAlertRows(jdbc);
		clean();
		clock.setInstant(T0);
	}

	@AfterEach
	void tearDown() {
		clean();
		insertedInboxIds.forEach(id -> jdbc.sql("delete from studybot.webhook_inbox where id = :id").param("id", id).update());
		insertedInboxIds.clear();
	}

	// --- 수신함 DEAD ---

	@Test
	@DisplayName("S24: 수신함 행이 DEAD가 되면 알림 하나를 남긴다. 행 ID·GUID는 있고 오류 원문은 없다")
	void deadRowRaisesAnAlert() {
		String delivery = newDeliveryId();
		long id = receiveFailing(delivery);
		for (int attempt = 1; attempt <= 5; attempt++) {
			assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.FAILED);
			clock.setInstant(onlyInboxRow(delivery).nextAttemptAt());
		}
		assertThat(alerts.of(OpsAlertKind.INBOX_DEAD)).as("재시도가 남은 실패는 알리지 않는다").isEmpty();

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.DEAD);

		assertThat(alerts.of(OpsAlertKind.INBOX_DEAD)).singleElement().satisfies(alert -> {
			assertThat(alert.dedupeKey()).isEqualTo("INBOX_DEAD:" + id);
			assertThat(alert.message()).contains(String.valueOf(id), delivery, "webhook-replay").doesNotContain(RAW_ERROR);
			assertThat(alert.status()).isEqualTo("PENDING");
		});
	}

	@Test
	@DisplayName("S24: 원본이 지워져 DEAD가 된 행도 알린다")
	void purgedRowRaisesAnAlert() {
		String delivery = newDeliveryId();
		long id = receiveFailing(delivery);
		jdbc.sql("update studybot.webhook_inbox set payload = null where id = :id").param("id", id).update();

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.DEAD);

		assertThat(alerts.of(OpsAlertKind.INBOX_DEAD)).singleElement().satisfies(alert -> {
			assertThat(alert.dedupeKey()).isEqualTo("INBOX_DEAD:" + id);
			assertThat(alert.message()).contains("다시 처리할 수 없어요").doesNotContain("다시 처리하세요");
		});
	}

	@Test
	@DisplayName("S24: 알림을 남기지 못하면 DEAD로 바꾸지도 않는다. 다음 실행이 다시 해서 둘 다 남긴다 (같은 트랜잭션)")
	void deadAndAlertAreAtomic() {
		String delivery = newDeliveryId();
		long id = receiveFailing(delivery);
		jdbc.sql("update studybot.webhook_inbox set status = 'FAILED', attempts = 5, next_attempt_at = :now where id = :id")
			.param("now", Timestamp.from(clock.instant()))
			.param("id", id)
			.update();

		withBrokenAlerts(() -> assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.UNRECORDED));
		assertThat(onlyInboxRow(delivery).status()).isEqualTo("FAILED");

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.DEAD);
		assertThat(alerts.of(OpsAlertKind.INBOX_DEAD)).hasSize(1);
	}

	@Test
	@DisplayName("S24: 관리자가 다시 처리한 DEAD 행이 또 실패해도 다시 알리지 않는다")
	void failedReprocessDoesNotRaiseAgain() {
		long id = insertInboxRow(newDeliveryId(), "DEAD", "{}", clock.instant());
		pushHandler.willDo(event -> {
			throw new IllegalStateException(RAW_ERROR);
		});

		assertThat(inboxProcessor.reprocess(id).status().name()).isEqualTo("DEAD");

		assertThat(alerts.all()).isEmpty();
	}

	// --- 누락 복구 GAVE_UP ---

	@Test
	@DisplayName("S24: 재전송 요청이 3번 실패해 그만두면 GUID를 담은 알림 하나를 남긴다")
	void givingUpAfterFailedRequestsRaisesAnAlert() {
		String guid = newDeliveryId();
		long githubId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		GithubApiStub.stubDeliveries(Delivery.failed(githubId, guid, T0.minusSeconds(60)));
		GithubApiStub.stubRedeliver(githubId, 500);

		for (int run = 0; run < 4; run++) {
			recoveryJob.run();
			clock.advance(Duration.ofMinutes(15));
		}

		assertThat(redeliveryStatus(guid)).isEqualTo("GAVE_UP");
		assertThat(alerts.all()).singleElement().satisfies(alert -> {
			assertThat(alert.kind()).isEqualTo("RECOVERY_GAVE_UP");
			assertThat(alert.dedupeKey()).isEqualTo("RECOVERY_GAVE_UP:" + guid);
			assertThat(alert.message()).contains(guid, "webhook-replay");
		});
	}

	@Test
	@DisplayName("S24: 다시 온 전달까지 실패해 그만두면 알린다")
	void givingUpAfterFailedRedeliveryRaisesAnAlert() {
		String guid = newDeliveryId();
		insertRedelivery(guid, "REQUESTED", 3, T0.minus(Duration.ofHours(1)), T0.minusSeconds(900));
		GithubApiStub.stubDeliveries(
				Delivery.failedRedelivery(NEXT_GITHUB_DELIVERY_ID.incrementAndGet(), guid, T0.minusSeconds(890)));

		recoveryJob.run();

		assertThat(redeliveryStatus(guid)).isEqualTo("GAVE_UP");
		assertThat(alerts.all()).extracting(OpsAlertRow::dedupeKey).containsExactly("RECOVERY_GAVE_UP:" + guid);
	}

	@Test
	@DisplayName("S24: 원래 전달이 3일을 넘겨 그만두면 알린다. 알림을 남기지 못하면 GAVE_UP으로 바꾸지도 않는다 (같은 트랜잭션)")
	void givingUpExpiredDeliveryAndAlertAreAtomic() {
		String guid = newDeliveryId();
		insertRedelivery(guid, "PENDING", 0, T0.minus(Duration.ofDays(3)).minusSeconds(1), null);
		GithubApiStub.stubDeliveries();

		withBrokenAlerts(() -> assertThatThrownBy(recoveryJob::run).isInstanceOf(RuntimeException.class));
		assertThat(redeliveryStatus(guid)).isEqualTo("PENDING");
		assertThat(alerts.all()).isEmpty();

		recoveryJob.run();
		assertThat(redeliveryStatus(guid)).isEqualTo("GAVE_UP");
		assertThat(alerts.all()).extracting(OpsAlertRow::dedupeKey).containsExactly("RECOVERY_GAVE_UP:" + guid);
	}

	// --- 대조 (이전 건, 빠진 알림) ---

	@Test
	@DisplayName("S24: 대조는 알림이 없는 DEAD 가운데 원본이 남은 것만 알리고, 두 번 돌아도 하나다")
	void reconcilesReprocessableDeadRows() {
		String reprocessable = newDeliveryId();
		long id = insertInboxRow(reprocessable, "DEAD", "{}", T0.minus(Duration.ofDays(5)));
		insertInboxRow(newDeliveryId(), "DEAD", null, T0.minus(Duration.ofDays(20)));
		insertInboxRow(newDeliveryId(), "PROCESSED", "{}", T0);

		reconciler.run();
		reconciler.run();

		List<OpsAlertRow> raised = alerts.of(OpsAlertKind.INBOX_DEAD)
			.stream()
			.filter(alert -> insertedInboxIds.stream().anyMatch(row -> alert.dedupeKey().equals("INBOX_DEAD:" + row)))
			.toList();
		assertThat(raised).singleElement().satisfies(alert -> {
			assertThat(alert.dedupeKey()).isEqualTo("INBOX_DEAD:" + id);
			assertThat(alert.message()).contains(reprocessable);
		});
	}

	@Test
	@DisplayName("S24: 대조는 알림이 없는 GAVE_UP 가운데 원래 전달이 3일 안인 것만 알린다 (3일이 지나면 GitHub에서도 다시 보낼 수 없음)")
	void reconcilesRedeliverableGaveUps() {
		String within = newDeliveryId();
		String past = newDeliveryId();
		insertRedelivery(within, "GAVE_UP", 3, T0.minus(Duration.ofDays(3)).plusSeconds(1), T0.minus(Duration.ofDays(2)));
		insertRedelivery(past, "GAVE_UP", 3, T0.minus(Duration.ofDays(3)).minusSeconds(1), T0.minus(Duration.ofDays(2)));

		reconciler.run();
		reconciler.run();

		assertThat(alerts.of(OpsAlertKind.RECOVERY_GAVE_UP)).extracting(OpsAlertRow::dedupeKey)
			.containsExactly("RECOVERY_GAVE_UP:" + within);
	}

	// --- 도우미 ---

	private long receiveFailing(String delivery) {
		pushHandler.willDo(event -> {
			throw new IllegalStateException(RAW_ERROR);
		});
		assertThat(sendSignedWithoutProcessing("push", delivery, PUSH)).hasStatus(202);
		long id = onlyInboxRow(delivery).id();
		insertedInboxIds.add(id);
		return id;
	}

	private long insertInboxRow(String guid, String status, @Nullable String payload, Instant receivedAt) {
		long id = jdbc.sql("""
				insert into studybot.webhook_inbox
					(source, delivery_id, event_type, payload, received_at, status, attempts, processed_at)
				values ('GITHUB', :guid, 'push', cast(:payload as jsonb), :receivedAt, :status, 6, :processedAt) returning id
				""")
			.param("guid", guid)
			.param("payload", payload)
			.param("receivedAt", Timestamp.from(receivedAt))
			.param("status", status)
			.param("processedAt", "PROCESSED".equals(status) ? Timestamp.from(receivedAt) : null)
			.query(Long.class)
			.single();
		insertedInboxIds.add(id);
		return id;
	}

	private void insertRedelivery(String guid, String status, int requests, Instant deliveredAt,
			@Nullable Instant requestedAt) {
		jdbc.sql("""
				insert into studybot.webhook_redeliveries
					(delivery_guid, event_type, github_delivery_id, original_delivered_at, status, request_count,
					first_requested_at, last_requested_at, created_at, updated_at)
				values (:guid, 'push', :githubId, :deliveredAt, :status, :requests, :requestedAt, :requestedAt, :now, :now)
				""")
			.param("guid", guid)
			.param("githubId", NEXT_GITHUB_DELIVERY_ID.incrementAndGet())
			.param("deliveredAt", Timestamp.from(deliveredAt))
			.param("status", status)
			.param("requests", requests)
			.param("requestedAt", requestedAt == null ? null : Timestamp.from(requestedAt))
			.param("now", Timestamp.from(clock.instant()))
			.update();
	}

	private String redeliveryStatus(String guid) {
		return jdbc.sql("select status from studybot.webhook_redeliveries where delivery_guid = :guid")
			.param("guid", guid)
			.query(String.class)
			.single();
	}

	/** 알림을 넣는 쓰기가 실패하는 동안 돌린다. */
	private void withBrokenAlerts(Runnable action) {
		jdbc.sql("""
				create function studybot.s24_fail_alert() returns trigger language plpgsql as $f$
				begin
					raise exception 'S24 테스트가 일부러 낸 오류';
				end $f$
				""").update();
		jdbc.sql("create trigger s24_fail_alert before insert on studybot.ops_alerts for each row "
				+ "execute function studybot.s24_fail_alert()").update();
		try {
			action.run();
		}
		finally {
			jdbc.sql("drop trigger s24_fail_alert on studybot.ops_alerts").update();
			jdbc.sql("drop function studybot.s24_fail_alert()").update();
		}
	}

	private void clean() {
		GithubApiStub.reset();
		jdbc.sql("delete from studybot.webhook_redeliveries").update();
		jdbc.sql("delete from studybot.webhook_recovery_checkpoint").update();
		alerts.clear();
	}

}
