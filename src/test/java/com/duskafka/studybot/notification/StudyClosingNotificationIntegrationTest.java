package com.duskafka.studybot.notification;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import com.duskafka.studybot.notification.reminder.ReminderGenerator;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 내보내기·닫기와 마감 전 알림 (S23 수용 기준, 5.8, R14). 기본 스터디는 {@link LedgerRows#study}와 같고 알림 시각은 22:00이다. 11-20이 내보내는
 * 날이자 닫히는 날이다.
 */
@IntegrationTest
class StudyClosingNotificationIntegrationTest {

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private ReminderGenerator generator;

	@Autowired
	private NotificationDispatcher dispatcher;

	@Autowired
	private DailyJudgmentBatch batch;

	private NotificationRows notifications;

	private TestApi api;

	private LedgerStudy study;

	@BeforeEach
	void setUp() {
		notifications = new NotificationRows(jdbc);
		notifications.expireLeftovers();
		api = new TestApi(mvc, jdbc);
		study = new LedgerRows(jdbc).study("s23-notify", "NONE", 0);
		notifications.setOwner(study.studyId(), study.ownerId());
		jdbc.sql("update studybot.studies set last_judged_day = date '2026-11-19' where id = :id")
			.param("id", study.studyId())
			.update();
		clock.setInstant(seoul(NOV_20, 10, 0));
	}

	@Test
	@DisplayName("S23 (5.8): 내보낸 멤버는 마감 전 알림 대상에서 빠진다")
	void removedMemberIsNotReminded() {
		remove();

		remindAt(NOV_20);

		assertThat(notifications.ofStudy(study.studyId(), "REMINDER")).extracting(NotificationRow::userId)
			.containsExactly(study.ownerId());
	}

	@Test
	@DisplayName("S23 (5.8): 이미 만든 알림은 내보낸 뒤 발송 직전 재확인에서 SKIPPED다")
	void pendingReminderIsSkippedAfterRemoval() {
		remindAt(NOV_20);
		remove();

		dispatcher.run();

		assertThat(memberReminder().status()).isEqualTo("SKIPPED");
	}

	@Test
	@DisplayName("S23 (5.8): 발송하기 전에 만료됐으면 내보낸 멤버의 알림도 지금처럼 EXPIRED다")
	void pendingReminderExpiresFirst() {
		remindAt(NOV_20);
		remove();
		clock.setInstant(seoul(NOV_21, 0, 0));

		dispatcher.run();

		assertThat(memberReminder().status()).isEqualTo("EXPIRED");
	}

	@Test
	@DisplayName("S23: 닫기를 예약한 날의 마감 전 알림은 평소대로 만들고 보낸다")
	void reminderOnTheClosingDayIsSent() {
		String endpoint = WebPushStub.newEndpoint();
		WebPushStub.reply(endpoint, 201);
		notifications.insertSubscription(study.memberId(), endpoint, PushReceiver.create());
		close();

		remindAt(NOV_20);
		dispatcher.run();

		assertThat(notifications.ofStudy(study.studyId(), "REMINDER")).extracting(NotificationRow::userId)
			.containsExactlyInAnyOrder(study.ownerId(), study.memberId());
		assertThat(memberReminder().status()).isEqualTo("SENT");
		assertThat(WebPushStub.requestsTo(endpoint)).hasSize(1);
	}

	@Test
	@DisplayName("S23: 닫히는 날 다음 날부터는 마감 전 알림이 없다. 판정이 밀려 아직 ACTIVE여도 같다")
	void noReminderAfterTheClosingDay() {
		close();

		remindAt(NOV_21);
		assertThat(notifications.ofStudy(study.studyId(), "REMINDER")).as("판정 전 (ACTIVE)").isEmpty();

		assertThat(batch.judgeStudy(study.studyId()).errors()).as("판정 배치 오류").isZero();
		assertThat(jdbc.sql("select status from studybot.studies where id = :id")
			.param("id", study.studyId())
			.query(String.class)
			.single()).isEqualTo("CLOSED");
		remindAt(NOV_21.plusDays(1));
		assertThat(notifications.ofStudy(study.studyId(), "REMINDER")).as("닫힌 뒤").isEmpty();
	}

	private void remindAt(LocalDate day) {
		clock.setInstant(seoul(day, 22, 0));
		generator.remindStudy(study.studyId());
	}

	private NotificationRow memberReminder() {
		return notifications.ofStudy(study.studyId(), "REMINDER")
			.stream()
			.filter(row -> row.userId() != null && row.userId() == study.memberId())
			.findFirst()
			.orElseThrow();
	}

	private void remove() {
		assertThat(api.delete(study.ownerId(), "/api/studies/{id}/members/{userId}", study.studyId(), study.memberId()))
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	private void close() {
		assertThat(api.postJson(study.ownerId(), "/api/studies/{id}/closing", "{}", study.studyId()))
			.hasStatus(HttpStatus.OK);
	}

}
