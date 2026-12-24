package com.duskafka.studybot.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import com.duskafka.studybot.progress.StudyDayRows;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * S24 만들 것 4: 실패한 알림을 관리자가 다시 보낸다 (5.17). 사람이 정함 (2026-12-23 S24 세션 "FAILED이고 만료 전만"): 만료된 마감 전 알림을 다시 보내면
 * 틀린 정보가 되니 409로 까닭을 알린다.
 */
@IntegrationTest
class AdminNotificationRetryIntegrationTest {

	private static final Instant CREATED = Instant.parse("2026-11-20T03:00:00Z");

	private static final Instant EXPIRES = CREATED.plusSeconds(3600);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private NotificationDispatcher dispatcher;

	private TestApi api;

	private NotificationRows notifications;

	private long admin;

	private long user;

	private long studyId;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		notifications = new NotificationRows(jdbc);
		notifications.expireLeftovers();
		StudyDayRows rows = new StudyDayRows(jdbc);
		admin = AdminUsers.adminUserId(jdbc);
		user = rows.newUser("s24-retry");
		studyId = rows.newStudy(StudyDayRows.SEOUL);
		rows.join(studyId, user, StudyDayRows.NOV_1);
		clock.setInstant(CREATED.plusSeconds(600));
	}

	@Test
	@DisplayName("S24: 실패한 알림을 되돌리면 발송 대기가 되고 발송기가 실제로 보낸다. 시도 횟수는 그대로 이어 센다")
	void failedNotificationIsSentAgain() {
		String endpoint = WebPushStub.newEndpoint();
		WebPushStub.reply(endpoint, 201);
		notifications.insertSubscription(user, endpoint, PushReceiver.create());
		long id = insert("FAILED", EXPIRES);

		MvcTestResult result = retry(id);

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("id").asLong()).isEqualTo(id);
		assertThat(body.get("status").asString()).isEqualTo("PENDING");
		assertThat(body.get("attempts").asInt()).isEqualTo(3);
		assertThat(body.get("lastError").asString()).as("왜 실패했었는지 남긴다").isEqualTo("HTTP_400");
		assertThat(body.has("payload")).isFalse();
		assertThat(Instant.parse(body.get("nextAttemptAt").asString())).isEqualTo(clock.instant());

		dispatcher.run();

		NotificationRow row = notifications.byId(id);
		assertThat(row.status()).isEqualTo("SENT");
		assertThat(row.attempts()).isEqualTo(4);
		assertThat(WebPushStub.requestsTo(endpoint)).hasSize(1);
	}

	@ParameterizedTest
	@ValueSource(strings = { "PENDING", "SENDING", "SENT", "SKIPPED", "EXPIRED" })
	@DisplayName("S24: 실패가 아닌 알림은 409 NOTIFICATION_NOT_FAILED이고 그대로 둔다 (두 번 보내지 않음)")
	void onlyFailedNotificationsAreRetried(String status) {
		long id = insert(status, EXPIRES);

		MvcTestResult result = retry(id);

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo("NOTIFICATION_NOT_FAILED");
		assertThat(notifications.byId(id).status()).isEqualTo(status);
	}

	@Test
	@DisplayName("S24: 만료 시각이 된 알림은 409 NOTIFICATION_EXPIRED이고 그대로 실패다. 1초 전까지는 된다")
	void expiredNotificationIsNotRetried() {
		long expired = insert("FAILED", clock.instant());
		long lastSecond = insert("FAILED", clock.instant().plusSeconds(1));

		MvcTestResult result = retry(expired);

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo("NOTIFICATION_EXPIRED");
		assertThat(notifications.byId(expired).status()).isEqualTo("FAILED");
		assertThat(retry(lastSecond)).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S24: 두 번 누르면 두 번째는 409다")
	void secondClickConflicts() {
		long id = insert("FAILED", EXPIRES);

		assertThat(retry(id)).hasStatus(HttpStatus.OK);

		assertThat(retry(id)).hasStatus(HttpStatus.CONFLICT);
	}

	@Test
	@DisplayName("S28: 받는 사람의 방해 금지 시간에 다시 보내면 바로 가지 않고, 그 시간이 끝난 뒤에 간다")
	void retriedNotificationWaitsForQuietHours() {
		String endpoint = WebPushStub.newEndpoint();
		WebPushStub.reply(endpoint, 201);
		notifications.insertSubscription(user, endpoint, PushReceiver.create());
		new NotificationSettingsRows(jdbc).quietHours(user, "12:00", "12:30");
		long id = insert("FAILED", EXPIRES);

		assertThat(retry(id)).hasStatus(HttpStatus.OK);
		dispatcher.run();

		NotificationRow held = notifications.byId(id);
		assertThat(held.status()).isEqualTo("PENDING");
		assertThat(held.attempts()).isEqualTo(3);
		assertThat(held.nextAttemptAt()).isEqualTo(CREATED.plusSeconds(1800));
		assertThat(WebPushStub.requestsTo(endpoint)).isEmpty();

		clock.setInstant(CREATED.plusSeconds(1800));
		dispatcher.run();

		assertThat(notifications.byId(id).status()).isEqualTo("SENT");
		assertThat(WebPushStub.requestsTo(endpoint)).hasSize(1);
	}

	private MvcTestResult retry(long id) {
		return api.postJson(admin, "/admin/notifications/{id}/retry", "{}", id);
	}

	private long insert(String status, Instant expiresAt) {
		long id = notifications.insertPending("RULE_CHANGED", studyId, user, null, "{\"title\": \"t\"}", CREATED, expiresAt);
		jdbc.sql("""
				update studybot.notifications set status = :status, attempts = 3, last_error = 'HTTP_400', sent_at = :sentAt,
					locked_until = :lockedUntil
				where id = :id
				""")
			.param("status", status)
			.param("sentAt", "SENT".equals(status) ? Timestamp.from(CREATED) : null)
			.param("lockedUntil", "SENDING".equals(status) ? Timestamp.from(EXPIRES) : null)
			.param("id", id)
			.update();
		return id;
	}

}
