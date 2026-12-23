package com.duskafka.studybot.notification;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** S24 만들 것 1: 푸시 서비스가 410을 줘서 지운 구독 수를 하루 합계로 남긴다 (metrics.md 10.2 '410으로 정리된 구독 수'). */
@IntegrationTest
class SubscriptionRemovalStatsIntegrationTest {

	private static final LocalDate DAY = LocalDate.of(2026, 11, 14);

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private NotificationDispatcher dispatcher;

	@Autowired
	private DailyStats stats;

	@Test
	@DisplayName("S24: 410을 받아 지운 구독만 센다. 받은 구독은 세지 않는다")
	void countsRemovedSubscriptions() {
		NotificationRows notifications = new NotificationRows(jdbc);
		notifications.expireLeftovers();
		StudyDayRows rows = new StudyDayRows(jdbc);
		long user = rows.newUser("s24-removed");
		long studyId = rows.newStudy(StudyDayRows.SEOUL);
		rows.join(studyId, user, StudyDayRows.NOV_1);
		String gone = WebPushStub.newEndpoint();
		String alive = WebPushStub.newEndpoint();
		WebPushStub.reply(gone, 410);
		WebPushStub.reply(alive, 201);
		notifications.insertSubscription(user, gone, PushReceiver.create());
		notifications.insertSubscription(user, alive, PushReceiver.create());
		Instant now = seoul(DAY, 12, 0);
		clock.setInstant(now);
		long id = notifications.insertPending("RULE_CHANGED", studyId, user, null, "{\"title\": \"t\"}", now,
				now.plusSeconds(3600));
		stats.flush();
		long before = stats.totals(DailyStat.SUBSCRIPTIONS_REMOVED, DAY, DAY).count();

		dispatcher.run();
		stats.flush();

		assertThat(notifications.byId(id).status()).isEqualTo("SENT");
		assertThat(stats.totals(DailyStat.SUBSCRIPTIONS_REMOVED, DAY, DAY).count() - before).isEqualTo(1);
	}

}
