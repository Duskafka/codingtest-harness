package com.duskafka.studybot.github.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * S15 만들 것 4: 웹훅 원본({@code webhook_inbox.payload})을 받은 지 14일 뒤 비운다 (R16, security.md 9.8, data-model 4.3). 행과 다른
 * 컬럼은 남긴다.
 *
 * <p>공유 DB의 다른 테스트 행을 건드리지 않게 받은 시각을 2020년으로 두고 시계도 그때로 맞춘다 (다른 테스트의 행은 2025년 이후).
 */
@IntegrationTest
class WebhookPayloadRetentionIntegrationTest {

	private static final Instant NOW = Instant.parse("2020-03-15T03:00:00Z");

	private static final Duration FOURTEEN_DAYS = Duration.ofDays(14);

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private WebhookPayloadRetention retention;

	@BeforeEach
	void setUp() {
		clock.setInstant(NOW);
	}

	@Test
	@DisplayName("R16: 받은 지 14일이 지난 payload만 비우고, 행 자체와 다른 컬럼(상태·전달 ID·이벤트·시각·시도·오류)은 남긴다")
	void purgesOnlyPayloadsOlderThanFourteenDays() {
		long older = insertInbox(NOW.minus(FOURTEEN_DAYS).minusSeconds(1), "FAILED", "{\"zen\": \"older\"}", "boom");
		long exactly = insertInbox(NOW.minus(FOURTEEN_DAYS), "PROCESSED", "{\"zen\": \"exactly\"}", null);
		long newer = insertInbox(NOW.minus(FOURTEEN_DAYS).plusSeconds(1), "PROCESSED", "{\"zen\": \"newer\"}", null);
		Map<String, Object> olderBefore = row(older);

		int purged = retention.purgeExpired();

		assertThat(purged).isGreaterThanOrEqualTo(2);
		assertThat(row(older).get("payload")).as("14일 넘음").isNull();
		assertThat(row(exactly).get("payload")).as("딱 14일").isNull();
		assertThat(row(newer).get("payload")).as("14일 안").isNotNull();
		Map<String, Object> olderAfter = row(older);
		for (String column : new String[] { "source", "delivery_id", "event_type", "received_at", "status", "attempts",
				"last_error", "processed_at" }) {
			assertThat(olderAfter.get(column)).as(column).isEqualTo(olderBefore.get(column));
		}
	}

	@Test
	@DisplayName("R16: 다시 돌려도 결과가 그대로다 (이미 비운 행은 세지 않음)")
	void runningTwiceIsSafe() {
		long older = insertInbox(NOW.minus(FOURTEEN_DAYS).minusSeconds(60), "PROCESSED", "{\"zen\": \"twice\"}", null);
		retention.purgeExpired();

		int second = retention.purgeExpired();

		assertThat(second).isZero();
		assertThat(row(older).get("payload")).isNull();
		assertThat(row(older).get("status")).isEqualTo("PROCESSED");
	}

	@Test
	@DisplayName("R16: 한 번에 나눠 지우는 크기보다 많아도 모두 비운다")
	void purgesMoreRowsThanOneBatch() {
		for (int i = 0; i < WebhookPayloadRetention.BATCH_SIZE + 3; i++) {
			insertInbox(NOW.minus(FOURTEEN_DAYS).minusSeconds(3600 + i), "PROCESSED", "{\"zen\": \"batch\"}", null);
		}

		retention.purgeExpired();

		assertThat(jdbc.sql("""
				select count(*) from studybot.webhook_inbox
				where payload is not null and received_at <= :cutoff
				""").param("cutoff", Timestamp.from(NOW.minus(FOURTEEN_DAYS))).query(Long.class).single()).isZero();
	}

	private long insertInbox(Instant receivedAt, String status, String payload, @Nullable String lastError) {
		return jdbc.sql("""
				insert into studybot.webhook_inbox
					(source, delivery_id, event_type, payload, received_at, status, attempts, last_error, processed_at)
				values ('GITHUB', :deliveryId, 'ping', cast(:payload as jsonb), :receivedAt, :status, 1, :lastError,
					case when :status = 'PROCESSED' then cast(:receivedAt as timestamptz) end)
				returning id
				""")
			.param("deliveryId", UUID.randomUUID().toString())
			.param("payload", payload)
			.param("receivedAt", Timestamp.from(receivedAt))
			.param("status", status)
			.param("lastError", lastError)
			.query(Long.class)
			.single();
	}

	private Map<String, Object> row(long id) {
		Map<String, Object> row = jdbc.sql("""
				select source, delivery_id, event_type, payload::text as payload, received_at, status, attempts, last_error,
					processed_at
				from studybot.webhook_inbox where id = :id
				""").param("id", id).query().singleRow();
		row.replaceAll((key, value) -> value instanceof OffsetDateTime time ? time.toInstant() : value);
		return row;
	}

}
