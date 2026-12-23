package com.duskafka.studybot.notification.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.common.ops.OpsAlert;
import com.duskafka.studybot.common.ops.OpsAlertKind;
import com.duskafka.studybot.common.ops.OpsAlertRows;
import com.duskafka.studybot.common.ops.OpsAlertRows.OpsAlertRow;
import com.duskafka.studybot.common.ops.OpsAlerts;
import com.duskafka.studybot.notification.DiscordStub;
import com.duskafka.studybot.notification.DiscordStub.Webhook;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * S24 만들 것 3: 운영 알림을 남기고 운영 채널(디스코드)로 보낸다 (결정 제안서 019). 웹훅은 WireMock이다. 테스트 설정의 운영 웹훅은
 * {@link DiscordStub#opsWebhook()}이다.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class OpsAlertDispatchIntegrationTest {

	private static final Instant NOW = Instant.parse("2026-12-23T03:00:00Z");

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final Webhook WEBHOOK = DiscordStub.opsWebhook();

	@Autowired
	private OpsAlerts alerts;

	@Autowired
	private OpsAlertDispatcher dispatcher;

	@Autowired
	private OpsAlertRetention retention;

	@Autowired
	private MutableClock clock;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private OpsAlertRows rows;

	@BeforeEach
	void setUp() {
		rows = new OpsAlertRows(jdbc);
		rows.clear();
		DiscordStub.forgetRequestsTo(WEBHOOK);
		DiscordStub.reply(WEBHOOK, 204);
		clock.setInstant(NOW);
	}

	@AfterEach
	void tearDown() {
		rows.clear();
	}

	// --- 남기기 ---

	@Test
	@DisplayName("S24: 같은 일은 두 번 남기지 않는다. 처음 남긴 것만 참이다")
	void raisesOncePerKey() {
		assertThat(alerts.raise(alert("1"))).isTrue();
		assertThat(alerts.raise(alert("1"))).isFalse();
		assertThat(alerts.raise(alert("2"))).isTrue();

		assertThat(rows.all()).extracting(OpsAlertRow::dedupeKey).containsExactly("INBOX_DEAD:1", "INBOX_DEAD:2");
	}

	@Test
	@DisplayName("S24: 부르는 쪽 트랜잭션이 되돌아가면 알림도 남지 않는다")
	void joinsTheCallersTransaction() {
		assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			alerts.raise(alert("1"));
			throw new IllegalStateException("되돌림");
		})).isInstanceOf(IllegalStateException.class);

		assertThat(rows.all()).isEmpty();
	}

	@Test
	@DisplayName("S24: 한 줄이 200자를 넘으면 자른다 (여러 알림을 묶어도 디스코드 본문 한도를 넘지 않게)")
	void cutsLongMessages() {
		alerts.raise(OpsAlert.of(OpsAlertKind.INBOX_DEAD, "1", "가".repeat(300)));

		assertThat(rows.all()).singleElement()
			.satisfies(row -> assertThat(row.message()).hasSize(OpsAlert.MAX_MESSAGE).endsWith("…"));
	}

	// --- 보내기 ---

	@Test
	@DisplayName("S24: 밀린 알림을 메시지 하나로 묶어 운영 채널로 보내고 SENT로 남긴다. 다시 돌아도 또 보내지 않는다")
	void sendsPendingAlertsAsOneMessage() {
		alerts.raise(alert("1"));
		alerts.raise(alert("2"));

		assertThat(dispatcher.run()).isEqualTo(2);
		assertThat(dispatcher.run()).isZero();

		List<LoggedRequest> requests = DiscordStub.requestsTo(WEBHOOK);
		assertThat(requests).hasSize(1);
		JsonNode body = JSON.readTree(requests.getFirst().getBodyAsString());
		assertThat(body.at("/embeds/0/title").asString()).isEqualTo("studybot 운영 알림 2건");
		assertThat(body.at("/embeds/0/description").asString()).isEqualTo("• 테스트 알림 1\n• 테스트 알림 2");
		assertThat(body.at("/allowed_mentions/parse").isArray()).isTrue();
		assertThat(body.at("/allowed_mentions/parse").isEmpty()).isTrue();
		assertThat(rows.all()).allSatisfy(row -> {
			assertThat(row.status()).isEqualTo("SENT");
			assertThat(row.sentAt()).isEqualTo(NOW);
			assertThat(row.attempts()).isEqualTo(1);
		});
	}

	@Test
	@DisplayName("S24: 한 메시지에 20건까지 묶고 남은 것은 다음 실행이 보낸다")
	void sendsAtMostTwentyPerMessage() {
		for (int i = 1; i <= 21; i++) {
			alerts.raise(OpsAlert.of(OpsAlertKind.INBOX_DEAD, String.valueOf(i), "가".repeat(200)));
		}

		assertThat(dispatcher.run()).isEqualTo(20);
		assertThat(dispatcher.run()).isEqualTo(1);

		JsonNode first = JSON.readTree(DiscordStub.requestsTo(WEBHOOK).getFirst().getBodyAsString());
		assertThat(first.at("/embeds/0/description").asString()).as("디스코드 한도(4096자)에 잘리지 않는다")
			.hasSize(20 * 202 + 19);
	}

	@Test
	@DisplayName("S24: 429면 Retry-After만큼, 5xx면 발송기 백오프만큼 기다렸다 다시 보낸다")
	void retriesTemporaryFailures() {
		alerts.raise(alert("1"));
		DiscordStub.reply(WEBHOOK, 503);
		dispatcher.run();

		assertThat(rows.all()).singleElement().satisfies(row -> {
			assertThat(row.status()).isEqualTo("PENDING");
			assertThat(row.attempts()).isEqualTo(1);
			assertThat(row.nextAttemptAt()).isEqualTo(NOW.plusSeconds(30));
			assertThat(row.lastError()).isEqualTo("HTTP_503");
		});
		assertThat(dispatcher.run()).as("다음 시도 시각 전에는 보내지 않는다").isZero();

		clock.advance(Duration.ofSeconds(30));
		DiscordStub.replyRateLimited(WEBHOOK, "7", 7.0);
		dispatcher.run();
		assertThat(rows.all()).singleElement()
			.satisfies(row -> assertThat(row.nextAttemptAt()).isEqualTo(clock.instant().plusSeconds(7)));

		clock.advance(Duration.ofSeconds(7));
		DiscordStub.reply(WEBHOOK, 204);
		dispatcher.run();
		assertThat(rows.all()).singleElement().satisfies(row -> {
			assertThat(row.status()).isEqualTo("SENT");
			assertThat(row.attempts()).isEqualTo(3);
			assertThat(row.lastError()).isNull();
		});
	}

	@ParameterizedTest(name = "HTTP {0}")
	@ValueSource(ints = { 400, 401, 403, 404 })
	@DisplayName("S24: 웹훅을 쓸 수 없으면 FAILED로 두고 ERROR 로그를 남긴다. 웹훅 토큰은 로그에 없다 (9.6)")
	void givesUpWhenTheWebhookIsUnusable(int status, CapturedOutput output) {
		alerts.raise(alert("1"));
		DiscordStub.reply(WEBHOOK, status);

		dispatcher.run();
		clock.advance(Duration.ofDays(1));
		assertThat(dispatcher.run()).isZero();

		assertThat(rows.all()).singleElement().satisfies(row -> {
			assertThat(row.status()).isEqualTo("FAILED");
			assertThat(row.lastError()).isEqualTo("HTTP_" + status);
		});
		assertThat(output.getAll()).contains("ERROR")
			.contains("운영 채널로 알림을 보내지 못해 그만둬요")
			.doesNotContain(WEBHOOK.token());
	}

	@Test
	@DisplayName("S24: 보내다 서버가 죽어 SENDING으로 남은 알림은 잠금이 만료되면 다시 보낸다")
	void resendsAfterTheLockExpires() {
		alerts.raise(alert("1"));
		jdbc.sql("update studybot.ops_alerts set status = 'SENDING', locked_until = :until")
			.param("until", Timestamp.from(NOW.plusSeconds(60)))
			.update();

		assertThat(dispatcher.run()).isZero();
		clock.advance(Duration.ofSeconds(61));
		assertThat(dispatcher.run()).isEqualTo(1);
		assertThat(rows.all()).singleElement().satisfies(row -> assertThat(row.status()).isEqualTo("SENT"));
	}

	// --- 보관 ---

	@Test
	@DisplayName("S24: 운영 알림은 남긴 지 90일이 지나면 지운다")
	void deletesAfterNinetyDays() {
		clock.setInstant(NOW.minus(Duration.ofDays(90)));
		alerts.raise(alert("old"));
		clock.setInstant(NOW.minus(Duration.ofDays(90)).plusSeconds(1));
		alerts.raise(alert("recent"));
		clock.setInstant(NOW);

		assertThat(retention.deleteExpired()).isEqualTo(1);
		assertThat(rows.all()).extracting(OpsAlertRow::dedupeKey).containsExactly("INBOX_DEAD:recent");
	}

	private static OpsAlert alert(String subject) {
		return OpsAlert.of(OpsAlertKind.INBOX_DEAD, subject, "테스트 알림 " + subject);
	}

}
