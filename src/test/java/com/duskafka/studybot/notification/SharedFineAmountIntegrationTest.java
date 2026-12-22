package com.duskafka.studybot.notification;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.notification.DiscordStub.Webhook;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * '공유 카드 벌금 금액 표시'를 켰을 때의 오늘 카드와 디스코드 현황·결과 (S21 만들 것 5, 5.9 '벌금 금액', 사람이 정함 2026-12-22 S21 세션 "1회 벌금
 * 금액"). 끈 때(기본)는 기존 테스트({@link ShareCardIntegrationTest}, {@link DiscordSendIntegrationTest})가 지킨다.
 */
@IntegrationTest
class SharedFineAmountIntegrationTest {

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final String NOTICE = "서비스는 돈을 받거나 보내지 않아요";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private NotificationDispatcher dispatcher;

	private StudyDayRows rows;

	private NotificationRows notifications;

	private TestApi api;

	private long studyId;

	private long alice;

	private long bob;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		notifications = new NotificationRows(jdbc);
		api = new TestApi(mvc, jdbc);
		notifications.expireLeftovers();
		alice = rows.newUser("s21-fine-alice");
		bob = rows.newUser("s21-fine-bob");
		TestStudy study = rows.standardStudy(alice);
		studyId = study.studyId();
		rows.join(studyId, bob, NOV_1);
		notifications.setOwner(studyId, alice);
		jdbc.sql("update studybot.memberships set role = 'OWNER' where id = :id")
			.param("id", study.membershipId())
			.update();
		new LedgerRows(jdbc).setPenalty(studyId, "FINE", 1000);
		showFineAmount(studyId, NOV_1);
		clock.setInstant(seoul(NOV_20, 21, 0));
	}

	@Test
	@DisplayName("S21: 켜면 오늘 카드의 남은 멤버 뒤에 1회 벌금을 붙이고, 돈을 받거나 보내지 않는다는 안내를 넣는다")
	void todayCard() {
		rows.putMemberDay(studyId, alice, NOV_20, 1, null, null);

		JsonNode json = todayCard(studyId, alice);

		String summary = "완료 1명 · 남음 1명 (" + notifications.loginOf(bob) + ") · 벌금 1,000원 · 마감 24:00";
		assertThat(json.path("summary").asString()).isEqualTo(summary);
		assertThat(json.path("notice").asString()).isEqualTo(NOTICE);
		assertThat(json.path("text").asString()).isEqualTo(json.path("title").asString() + "\n" + summary + "\n" + NOTICE
				+ "\n현황 보기: " + json.path("url").asString());
		assertThat(json.path("periodStart").isNull()).isTrue();
	}

	@Test
	@DisplayName("S21: 남은 멤버가 없는 날, 쉬는 날, 벌금 방식이 '없음'인 날에는 금액을 넣지 않는다")
	void noAmountWhenNobodyCanBeFined() {
		rows.putMemberDay(studyId, alice, NOV_20, 1, null, null);
		rows.putMemberDay(studyId, bob, NOV_20, 1, null, null);
		assertNoAmount(todayCard(studyId, alice));

		TestStudy rest = rows.standardStudy(alice, SEOUL, LocalTime.MIDNIGHT, 30, "FRIDAY");
		new LedgerRows(jdbc).setPenalty(rest.studyId(), "FINE", 1000);
		showFineAmount(rest.studyId(), NOV_1);
		assertNoAmount(todayCard(rest.studyId(), alice));

		TestStudy none = rows.standardStudy(alice);
		showFineAmount(none.studyId(), NOV_1);
		assertNoAmount(todayCard(none.studyId(), alice));
	}

	@Test
	@DisplayName("T11: 켜고 끈 것은 그 스터디 일 규칙부터다. 오늘 켜면 오늘 카드에는 없고 내일 카드부터 있다 (R2)")
	void t11FollowsTheRuleOfThatDay() {
		jdbc.sql("update studybot.study_rules set show_fine_amount = false where study_id = :id")
			.param("id", studyId)
			.update();
		long tomorrow = rows.addRule(studyId, NOV_21, 1, LocalTime.MIDNIGHT, 30, "");
		new LedgerRows(jdbc).setRulePenalty(tomorrow, "FINE", 1000);
		showFineAmount(studyId, NOV_21);

		assertNoAmount(todayCard(studyId, alice));
		clock.setInstant(seoul(NOV_21, 0, 0));
		assertThat(todayCard(studyId, alice).path("summary").asString()).contains("벌금 1,000원");
	}

	@Test
	@DisplayName("S21: 켜면 디스코드 현황에 1회 벌금과 안내가 들어간다")
	void discordStatus() {
		Webhook webhook = registered();
		insert("DISCORD_STATUS", seoul(NOV_20, 21, 0));

		dispatcher.run();

		assertThat(description(webhook)).contains("남음 2명").contains(") · 벌금 1,000원 · 마감 24:00\n" + NOTICE);
	}

	@Test
	@DisplayName("S21: 켜면 디스코드 결과에 그날 규칙의 벌금을 '1,000원씩'으로 쓴다. 실패가 없으면 넣지 않는다")
	void discordResult() {
		rows.markJudged(studyId, alice, NOV_20, "SUCCESS");
		rows.markJudged(studyId, bob, NOV_20, "FAIL");
		Webhook webhook = registered();
		clock.setInstant(seoul(NOV_21, 0, 45));
		insert("DAILY_RESULT", seoul(NOV_21, 0, 45));

		dispatcher.run();

		assertThat(description(webhook))
			.isEqualTo("성공 1명 · 실패 1명 (" + notifications.loginOf(bob) + ") · 벌금 1,000원씩\n" + NOTICE);

		rows.markJudged(studyId, bob, NOV_20, "SUCCESS");
		Webhook second = registered();
		insert("DAILY_RESULT", seoul(NOV_21, 0, 45));
		dispatcher.run();
		assertThat(description(second)).isEqualTo("성공 2명");
	}

	private void showFineAmount(long study, LocalDate effectiveFrom) {
		assertThat(jdbc
			.sql("update studybot.study_rules set show_fine_amount = true where study_id = :id and effective_from = :day")
			.param("id", study)
			.param("day", effectiveFrom)
			.update()).isEqualTo(1);
	}

	private void insert(String type, Instant now) {
		notifications.insertDiscordPending(type, studyId, NOV_20,
				"{\"type\":\"" + type + "\",\"title\":\"S21\",\"body\":\"11/20\",\"url\":\"/studies/" + studyId + "\"}", now,
				seoul(LocalDate.of(2026, 11, 22), 0, 0));
	}

	private Webhook registered() {
		Webhook webhook = DiscordStub.newWebhook();
		assertThat(api.putJson(alice, "/api/studies/{id}/channels/discord",
				"{\"webhookUrl\":\"" + webhook.officialUrl() + "\"}", studyId))
			.hasStatusOk();
		DiscordStub.reply(webhook, 204);
		return webhook;
	}

	private static String description(Webhook webhook) {
		assertThat(DiscordStub.requestsTo(webhook)).hasSize(1);
		return JSON.readTree(DiscordStub.requestsTo(webhook).getFirst().getBodyAsString())
			.path("embeds")
			.get(0)
			.path("description")
			.asString();
	}

	private JsonNode todayCard(long study, long userId) {
		return TestApi.json(api.getWithParams(userId, "/api/studies/" + study + "/share-card", "type", "today"));
	}

	private static void assertNoAmount(JsonNode card) {
		assertThat(card.path("summary").asString()).isNotEmpty().doesNotContain("벌금").doesNotContain("원");
		assertThat(card.path("notice").isNull()).isTrue();
		assertThat(card.path("text").asString()).doesNotContain(NOTICE);
	}

}
