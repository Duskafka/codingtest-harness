package com.duskafka.studybot.notification.ops;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.common.ops.OpsAlertRows;
import com.duskafka.studybot.common.ops.OpsAlertRows.OpsAlertRow;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.progress.StudyDayRows;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * S24 만들 것 3 '알림 실패율 급증' (사람이 정함 2026-12-23 "10건 이상, 50%", "하루 한 번"). 다른 테스트의 알림과 섞이지 않게 2018년 날짜를 쓴다.
 */
@IntegrationTest
class NotificationFailureCheckIntegrationTest {

	/** 서울로 2018-05-10 12:00. */
	private static final Instant NOON = Instant.parse("2018-05-10T03:00:00Z");

	@Autowired
	private NotificationFailureCheck check;

	@Autowired
	private MutableClock clock;

	@Autowired
	private JdbcClient jdbc;

	private NotificationRows notifications;

	private OpsAlertRows alerts;

	private long studyId;

	private long userId;

	@BeforeEach
	void setUp() {
		notifications = new NotificationRows(jdbc);
		alerts = new OpsAlertRows(jdbc);
		alerts.clear();
		deleteOld();
		StudyDayRows rows = new StudyDayRows(jdbc);
		userId = rows.newUser("s24-failure-check");
		studyId = rows.standardStudy(userId).studyId();
		clock.setInstant(NOON);
	}

	@AfterEach
	void tearDown() {
		alerts.clear();
		deleteOld();
	}

	@Test
	@DisplayName("S24: 그날 10건 가운데 5건이 실패하면 알린다. 다시 돌아도 하루 한 번이다")
	void raisesAtTheThreshold() {
		insert(5, "SENT", null, NOON);
		insert(4, "FAILED", "HTTP_400", NOON);
		check.run();
		assertThat(alerts.all()).as("9건이면 아직 아니다").isEmpty();

		insert(1, "FAILED", "HTTP_400", NOON);
		check.run();
		insert(5, "FAILED", "HTTP_400", NOON);
		check.run();

		assertThat(alerts.all()).singleElement().satisfies(alert -> {
			assertThat(alert.kind()).isEqualTo("NOTIFICATION_FAILURES");
			assertThat(alert.dedupeKey()).isEqualTo("NOTIFICATION_FAILURES:2018-05-10");
			assertThat(alert.message()).contains("2018-05-10", "10건 중 5건");
		});
	}

	@Test
	@DisplayName("S24: 푸시 구독이 없어 실패한 것(NO_SUBSCRIPTION)과 아직 보내지 않은 것은 세지 않는다")
	void ignoresMissingSubscriptionsAndUnsent() {
		insert(20, "FAILED", "NO_SUBSCRIPTION", NOON);
		insert(9, "FAILED", "HTTP_400", NOON);
		insert(20, "SKIPPED", null, NOON);
		insert(20, "EXPIRED", null, NOON);

		check.run();

		assertThat(alerts.all()).isEmpty();
	}

	@Test
	@DisplayName("S24: 어제(서울) 늦게 실패한 것도 본다. 그제 것은 보지 않는다")
	void looksAtTodayAndYesterday() {
		insert(10, "FAILED", "HTTP_400", Instant.parse("2018-05-08T14:59:59Z"));
		insert(10, "FAILED", "HTTP_400", Instant.parse("2018-05-09T14:59:59Z"));

		check.run();

		assertThat(alerts.all()).extracting(OpsAlertRow::dedupeKey).containsExactly("NOTIFICATION_FAILURES:2018-05-09");
	}

	private void insert(int count, String status, @Nullable String error, Instant createdAt) {
		for (int i = 0; i < count; i++) {
			long id = notifications.insertPending("REMINDER", studyId, userId, null, "{}", createdAt,
					createdAt.plus(Duration.ofHours(1)));
			jdbc.sql("update studybot.notifications set status = :status, last_error = :error, sent_at = :sentAt where id = :id")
				.param("status", status)
				.param("error", error)
				.param("sentAt", "SENT".equals(status) ? Timestamp.from(createdAt) : null)
				.param("id", id)
				.update();
		}
	}

	private void deleteOld() {
		jdbc.sql("delete from studybot.notifications where created_at < '2019-01-01'").update();
	}

}
