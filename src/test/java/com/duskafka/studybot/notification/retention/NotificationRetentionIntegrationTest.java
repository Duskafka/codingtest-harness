package com.duskafka.studybot.notification.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.progress.StudyDayRows;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * S15 만들 것 8: 만든 지 90일이 지난 알림 행을 지운다 (security.md 9.8 '알림 기록 만든 뒤 90일', data-model 4.3 '알림 테이블', 사람이 정함
 * 2026-11-29 "90일 뒤 삭제"). 받는 사람이 탈퇴했는지와 상관없고, 상태와도 상관없다.
 *
 * <p>공유 DB의 다른 테스트 행을 건드리지 않게 만든 시각을 2020년으로 두고 시계도 그때로 맞춘다 (다른 테스트의 행은 2025년 이후).
 */
@IntegrationTest
class NotificationRetentionIntegrationTest {

	private static final Instant NOW = Instant.parse("2020-06-15T03:00:00Z");

	private static final Duration NINETY_DAYS = Duration.ofDays(90);

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private NotificationRetention retention;

	private NotificationRows notifications;

	private long studyId;

	private long userId;

	@BeforeEach
	void setUp() {
		clock.setInstant(NOW);
		notifications = new NotificationRows(jdbc);
		StudyDayRows rows = new StudyDayRows(jdbc);
		studyId = rows.newStudy(StudyDayRows.SEOUL);
		userId = rows.newUser("retention-receiver");
	}

	@Test
	@DisplayName("S15 후속: 만든 지 90일이 지난 알림 행만 지우고(딱 90일 포함), 90일 안의 행은 남긴다. 상태와 상관없다")
	void deletesOnlyNotificationsOlderThanNinetyDays() {
		long older = insert(NOW.minus(NINETY_DAYS).minusSeconds(1));
		markSent(older);
		long exactly = insert(NOW.minus(NINETY_DAYS));
		long newer = insert(NOW.minus(NINETY_DAYS).plusSeconds(1));

		int deleted = retention.deleteExpired();

		assertThat(deleted).isGreaterThanOrEqualTo(2);
		assertThat(exists(older)).as("90일 넘음 (보낸 알림)").isFalse();
		assertThat(exists(exactly)).as("딱 90일 (보내지 않은 알림)").isFalse();
		assertThat(exists(newer)).as("90일 안").isTrue();
	}

	@Test
	@DisplayName("S15 후속: 다시 돌려도 결과가 그대로다")
	void runningTwiceIsSafe() {
		long older = insert(NOW.minus(NINETY_DAYS).minusSeconds(60));
		retention.deleteExpired();

		int second = retention.deleteExpired();

		assertThat(second).isZero();
		assertThat(exists(older)).isFalse();
	}

	@Test
	@DisplayName("S15 후속: 한 번에 나눠 지우는 크기보다 많아도 모두 지운다")
	void deletesMoreRowsThanOneBatch() {
		for (int i = 0; i < NotificationRetention.BATCH_SIZE + 3; i++) {
			insert(NOW.minus(NINETY_DAYS).minusSeconds(3600 + i));
		}

		retention.deleteExpired();

		assertThat(jdbc.sql("select count(*) from studybot.notifications where created_at <= :cutoff")
			.param("cutoff", Timestamp.from(NOW.minus(NINETY_DAYS)))
			.query(Long.class)
			.single()).isZero();
	}

	/** 만든 시각이 {@code createdAt}인 발송 대기 알림. */
	private long insert(Instant createdAt) {
		return notifications.insertPending("RULE_CHANGED", studyId, userId, null, "{}", createdAt,
				createdAt.plusSeconds(3600));
	}

	private void markSent(long id) {
		jdbc.sql("update studybot.notifications set status = 'SENT', sent_at = created_at where id = :id")
			.param("id", id)
			.update();
	}

	private boolean exists(long id) {
		return jdbc.sql("select count(*) from studybot.notifications where id = :id")
			.param("id", id)
			.query(Long.class)
			.single() > 0;
	}

}
