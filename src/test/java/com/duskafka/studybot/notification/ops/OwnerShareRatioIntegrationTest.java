package com.duskafka.studybot.notification.ops;

import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.common.inbox.InboxIntake;
import com.duskafka.studybot.common.inbox.WebhookSource;
import com.duskafka.studybot.github.inbox.InboxOutcome;
import com.duskafka.studybot.github.inbox.InboxProcessor;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.progress.StudyDayRows;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * S29 수용 기준: 방장 공유율 (metrics.md 10.1, 결정 제안서 022 4번·8번). 손으로 센 값을 관리자 API의 응답으로 본다.
 *
 * <p>공유 DB에서 다른 테스트와 섞이지 않게 테스트마다 2021년의 다른 주를 쓴다. 이 지표는 '그 주까지 받은 공유 결과가 있는지'도 봐서, 2020년의 주를 쓰는
 * AdminMetricsIntegrationTest보다 뒤여야 한다. {@link #weeksBeforeTheFirstResultHaveNoValue}는 그중 가장 앞선 주를 쓴다.
 */
@IntegrationTest
class OwnerShareRatioIntegrationTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private InboxIntake inbox;

	@Autowired
	private InboxProcessor processor;

	private StudyDayRows rows;

	private NotificationRows notifications;

	private long admin;

	private long owner;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		notifications = new NotificationRows(jdbc);
		admin = AdminUsers.adminUserId(jdbc);
		owner = rows.newUser("s29-ratio-owner");
	}

	@Test
	@DisplayName("S29: 공유 유도를 보낸 날 가운데 공유한 날의 비율이다. 스터디 둘에서 6일 중 3일이면 0.5다")
	void countsSharedDaysAmongPromptedDays() {
		LocalDate monday = LocalDate.of(2021, 3, 8);
		clock.setInstant(seoul(monday.plusWeeks(1), 9, 0));
		long first = rows.newStudy(SEOUL);
		long second = rows.newStudy(SEOUL);
		// 첫 스터디: 월~목에 공유 유도를 보냄. 화요일은 방장이 바뀌어 두 번 보냄
		prompt(first, monday, "SENT");
		prompt(first, monday.plusDays(1), "SENT");
		prompt(first, monday.plusDays(1), "SENT");
		prompt(first, monday.plusDays(2), "SENT");
		prompt(first, monday.plusDays(3), "SENT");
		// 둘째 스터디: 월요일과 일요일에 보냄. 화요일은 보내지 못함
		prompt(second, monday, "SENT");
		prompt(second, monday.plusDays(1), "EXPIRED");
		prompt(second, monday.plusDays(6), "SENT");
		// 세는 것: 첫 스터디의 월요일(두 번 공유)과 수요일, 둘째 스터디의 일요일
		share(first, monday);
		share(first, monday);
		share(first, monday.plusDays(2));
		share(second, monday.plusDays(6));
		// 세지 않는 것: 공유 유도가 없던 날(다른 알림은 보냄), 보내지 못한 날, 앞 주와 다음 주
		send("REMINDER", first, monday.plusDays(4), "SENT");
		share(first, monday.plusDays(4));
		share(second, monday.plusDays(1));
		prompt(first, monday.minusDays(1), "SENT");
		share(first, monday.minusDays(1));
		prompt(first, monday.plusDays(7), "SENT");
		share(first, monday.plusDays(7));

		assertOwnerShares(monday, "0.5", "3", "6");
	}

	@Test
	@DisplayName("S29: 첫 공유 결과를 받기 전의 주는 값 없이 분모만 있다. 받은 주부터는 비율이고, 그 뒤에 공유가 없으면 0이다 (결정 022 8-A)")
	void weeksBeforeTheFirstResultHaveNoValue() {
		LocalDate before = LocalDate.of(2021, 1, 4);
		LocalDate firstResult = before.plusWeeks(1);
		LocalDate after = before.plusWeeks(2);
		clock.setInstant(seoul(before.plusWeeks(3), 9, 0));
		long study = rows.newStudy(SEOUL);
		prompt(study, before, "SENT");
		prompt(study, before.plusDays(6), "SENT");
		prompt(study, firstResult, "SENT");
		prompt(study, firstResult.plusDays(6), "SENT");
		prompt(study, after, "SENT");
		share(study, firstResult.plusDays(6));

		assertOwnerShares(before, "null", "null", "2");
		assertOwnerShares(firstResult, "0.5", "1", "2");
		assertOwnerShares(after, "0.0", "0", "1");
	}

	@Test
	@DisplayName("S29: 공유 유도를 보낸 날이 없는 주는 공유가 있어도 분모가 0이고 값이 없다 (화면에는 '대상 없음')")
	void weeksWithoutPromptsHaveNoValue() {
		LocalDate monday = LocalDate.of(2021, 5, 10);
		clock.setInstant(seoul(monday.plusWeeks(1), 9, 0));
		share(rows.newStudy(SEOUL), monday);

		assertOwnerShares(monday, "null", "0", "0");
	}

	/** 방장에게 그날의 공유 유도를 보냈다 (또는 보내지 못했다). */
	private void prompt(long study, LocalDate day, String status) {
		send("SHARE_PROMPT", study, day, status);
	}

	private void send(String type, long study, LocalDate day, String status) {
		Instant at = seoul(day, 21, 0);
		long id = notifications.insertPending(type, study, owner, day, "{}", at, at.plusSeconds(3600));
		jdbc.sql("update studybot.notifications set status = :status, sent_at = :sentAt where id = :id")
			.param("status", status)
			.param("sentAt", "SENT".equals(status) ? Timestamp.from(at) : null)
			.param("id", id)
			.update();
	}

	/** 방장이 그날 카드를 카카오톡으로 공유한 결과가 와서 워커가 처리했다. */
	private void share(long study, LocalDate day) {
		String delivery = "s29-ratio-" + UUID.randomUUID();
		inbox.receive(WebhookSource.KAKAO, delivery, "kakao-share",
				"{\"studyId\":%d,\"studyDay\":\"%s\"}".formatted(study, day));
		long inboxId = jdbc.sql("select id from studybot.webhook_inbox where delivery_id = :delivery")
			.param("delivery", delivery)
			.query(Long.class)
			.single();
		assertThat(processor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED);
	}

	private void assertOwnerShares(LocalDate week, String value, String numerator, String denominator) {
		MvcTestResult result = new TestApi(mvc, jdbc).get(admin, "/admin/metrics?week=" + week);
		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode metric = TestApi.json(result)
			.get("metrics")
			.valueStream()
			.filter(node -> node.get("key").asString().equals("OWNER_SHARE_RATIO"))
			.findFirst()
			.orElseThrow();
		assertThat(metric.get("value").toString()).as(week + " 값").isEqualTo(value);
		assertThat(metric.get("numerator").toString()).as(week + " 분자").isEqualTo(numerator);
		assertThat(metric.get("denominator").toString()).as(week + " 분모").isEqualTo(denominator);
	}

}
