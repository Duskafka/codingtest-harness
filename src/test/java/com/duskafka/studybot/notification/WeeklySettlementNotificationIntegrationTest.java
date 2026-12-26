package com.duskafka.studybot.notification;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.ledger.LockWaiters;
import com.duskafka.studybot.ledger.SettlementRows;
import com.duskafka.studybot.ledger.settlement.WeeklySettlementBatch;
import com.duskafka.studybot.notification.DiscordStub.Webhook;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 주간 정산 알림과 공유 카드 (S21 만들 것 3·4, 5.8 {@code WEEKLY_SETTLEMENT}, 5.9, R15, T19).
 *
 * <p>기본 스터디: 서울, 1기 11-01~11-28, 벌금 1,000원, 방장과 멤버 한 명. 11-02~11-08 주의 정산을 11-09(월) 09:00에 만든다. 멤버는 두 번(2,000원),
 * 방장은 한 번(1,000원) 실패했다.
 */
@IntegrationTest
class WeeklySettlementNotificationIntegrationTest {

	private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);

	private static final LocalDate NOV_8 = LocalDate.of(2026, 11, 8);

	private static final Instant MONDAY_NINE = seoul(LocalDate.of(2026, 11, 9), 9, 0);

	private static final Instant NEXT_MONDAY_NINE = seoul(LocalDate.of(2026, 11, 16), 9, 0);

	private static final String NOTICE = "서비스는 돈을 받거나 보내지 않아요";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private WeeklySettlementBatch batch;

	@Autowired
	private NotificationDispatcher dispatcher;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private NotificationRows notifications;

	private SettlementRows settlements;

	private TestApi api;

	private LedgerStudy study;

	private long studyId;

	private String ownerLogin;

	private String memberLogin;

	@BeforeEach
	void setUp() {
		notifications = new NotificationRows(jdbc);
		settlements = new SettlementRows(jdbc);
		api = new TestApi(mvc, jdbc);
		notifications.expireLeftovers();
		study = new LedgerRows(jdbc).study("s21-notify", "FINE", 1000);
		studyId = study.studyId();
		notifications.setOwner(studyId, study.ownerId());
		notifications.setStudyName(studyId, "알고리즘반");
		ownerLogin = notifications.loginOf(study.ownerId());
		memberLogin = notifications.loginOf(study.memberId());
		settlements.charge(studyId, study.seasonId(), study.memberId(), NOV_2, 1000);
		settlements.charge(studyId, study.seasonId(), study.memberId(), NOV_8, 1000);
		settlements.charge(studyId, study.seasonId(), study.ownerId(), NOV_8, 1000);
		settlements.setLastJudgedDay(studyId, NOV_8);
		clock.setInstant(MONDAY_NINE);
	}

	@Test
	@DisplayName("S21: 디스코드가 없으면 방장에게 공유를 권하는 웹 푸시 하나를 만든다. 두 번 돌려도 하나이고 payload에 이름과 금액이 없다")
	void ownerWebPushWithoutDiscord() {
		assertThat(batch.settleStudy(studyId)).isTrue();
		assertThat(batch.settleStudy(studyId)).isFalse();

		assertThat(notifications.ofStudy(studyId)).singleElement().satisfies(row -> {
			assertThat(row.type()).isEqualTo("WEEKLY_SETTLEMENT");
			assertThat(row.channel()).isEqualTo("WEB_PUSH");
			assertThat(row.userId()).isEqualTo(study.ownerId());
			assertThat(row.studyDay()).isEqualTo(NOV_2);
			assertThat(row.dedupeKey()).isEqualTo("WEEKLY:" + studyId + ":2026-11-02");
			assertThat(row.status()).isEqualTo("PENDING");
			assertThat(row.expiresAt()).as("다음 주간 정산을 만들기 시작할 때").isEqualTo(NEXT_MONDAY_NINE);
			JsonNode payload = JSON.readTree(row.payload());
			assertThat(payload.path("type").asString()).isEqualTo("WEEKLY_SETTLEMENT");
			assertThat(payload.path("title").asString()).isEqualTo("알고리즘반");
			assertThat(payload.path("body").asString()).isEqualTo("11/2~11/8 주간 정산이 나왔어요. 단톡방에 공유해 주세요");
			assertThat(payload.path("url").asString()).isEqualTo("/studies/" + studyId + "/settlement");
			assertThat(row.payload()).doesNotContain(ownerLogin, memberLogin, "000");
		});
	}

	@Test
	@DisplayName("S21: 디스코드가 켜져 있으면 채널 행 하나만 만들고, 보내면 임베드에 이름만 있고 금액은 없다 (기본)")
	void discordPostWithoutAmounts() {
		Webhook webhook = registered();
		DiscordStub.reply(webhook, 204);
		batch.settleStudy(studyId);
		NotificationRow row = onlyWeekly();
		assertThat(row.channel()).isEqualTo("DISCORD");
		assertThat(row.userId()).isNull();
		assertThat(row.payload()).doesNotContain(ownerLogin, memberLogin, "000");

		dispatcher.run();

		assertThat(notifications.byId(row.id()).status()).isEqualTo("SENT");
		JsonNode body = JSON.readTree(DiscordStub.requestsTo(webhook).getFirst().getBodyAsString());
		assertThat(body.path("allowed_mentions").path("parse")).isEmpty();
		JsonNode embed = body.path("embeds").get(0);
		assertThat(embed.path("title").asString()).isEqualTo("\\[알고리즘반\\] 11/2\\~11/8 주간 정산");
		assertThat(embed.path("description").asString()).isEqualTo("낼 돈 있음 2명 (" + names() + ")\n" + NOTICE);
		assertThat(embed.path("url").asString())
			.isEqualTo("https://studybot.example.invalid/studies/" + studyId + "/settlement");
	}

	@Test
	@DisplayName("S21: '공유 카드 벌금 금액 표시'를 켜면 디스코드 게시와 공유 카드에 금액이 들어간다")
	void amountsWhenTurnedOn() {
		showFineAmountFrom(LocalDate.of(2026, 11, 1));
		Webhook webhook = registered();
		DiscordStub.reply(webhook, 204);
		batch.settleStudy(studyId);

		dispatcher.run();

		String expected = "낼 돈 3,000원 (" + ownerLogin + " 1,000원, " + memberLogin + " 2,000원)";
		assertThat(JSON.readTree(DiscordStub.requestsTo(webhook).getFirst().getBodyAsString())
			.path("embeds")
			.get(0)
			.path("description")
			.asString()).isEqualTo(expected + "\n" + NOTICE);
		assertThat(TestApi.json(card(study.memberId(), studyId)).path("summary").asString()).isEqualTo(expected);
	}

	@Test
	@DisplayName("S21: 금액을 넣을지는 카드를 보내는 스터디 일의 규칙으로 본다 (사람이 정함 2026-12-22 '카드를 보내는 날')")
	void amountFollowsTheRuleOfTheSendingDay() {
		batch.settleStudy(studyId);
		showFineAmountFrom(LocalDate.of(2026, 11, 10));

		assertThat(TestApi.json(card(study.ownerId(), studyId)).path("summary").asString()).startsWith("낼 돈 있음 2명");
		clock.setInstant(seoul(LocalDate.of(2026, 11, 10), 0, 0));
		assertThat(TestApi.json(card(study.ownerId(), studyId)).path("summary").asString()).startsWith("낼 돈 3,000원");
	}

	@Test
	@DisplayName("S21: 보내기 전에 디스코드를 해제했으면 SKIPPED로 두고 방장 웹 푸시로 대신 넣는다 (사람이 정함 2026-12-22 '방장 웹 푸시로 대신')")
	void fallsBackToOwnerWhenUnregistered() {
		registered();
		batch.settleStudy(studyId);
		NotificationRow discord = onlyWeekly();
		assertThat(api.putJson(study.ownerId(), "/api/studies/{id}/channels/discord", "{\"webhookUrl\":null}", studyId))
			.hasStatusOk();

		dispatcher.run();
		dispatcher.run();

		assertThat(notifications.byId(discord.id()).status()).isEqualTo("SKIPPED");
		assertOneOwnerFallback(discord);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 404, 401, 403 })
	@DisplayName("S21: 디스코드가 404·401·403을 주면 방장 웹 푸시로 대신 넣는다")
	void fallsBackToOwnerWhenGone(int status) {
		Webhook webhook = registered();
		DiscordStub.reply(webhook, status);
		batch.settleStudy(studyId);
		NotificationRow discord = onlyWeekly();

		dispatcher.run();

		assertThat(notifications.byId(discord.id()).status()).isEqualTo("FAILED");
		assertOneOwnerFallback(discord);
	}

	@Test
	@DisplayName("S21: 스터디 이름의 마크다운과 멘션이 디스코드에서 동작하지 않는다")
	void discordTextIsEscaped() {
		notifications.setStudyName(studyId, "@everyone **[공짜](https://evil.example)**");
		Webhook webhook = registered();
		DiscordStub.reply(webhook, 204);
		batch.settleStudy(studyId);

		dispatcher.run();

		JsonNode body = JSON.readTree(DiscordStub.requestsTo(webhook).getFirst().getBodyAsString());
		assertThat(body.path("allowed_mentions").path("parse")).isEmpty();
		assertThat(body.path("embeds").get(0).path("title").asString())
			.startsWith("\\[@everyone \\*\\*\\[공짜\\](https://evil.example)\\*\\*\\]");
	}

	@Test
	@DisplayName("S21: 공유 카드 weekly는 가장 최근 주간 정산이다. 제목·요약·안내·링크·텍스트 네 줄을 준다")
	void weeklyShareCard() {
		batch.settleStudy(studyId);

		MvcTestResult result = card(study.memberId(), studyId);

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode json = TestApi.json(result);
		String title = "[알고리즘반] 11/2~11/8 주간 정산";
		String summary = "낼 돈 있음 2명 (" + names() + ")";
		String url = "https://studybot.example.invalid/studies/" + studyId + "/settlement";
		assertThat(json.path("type").asString()).isEqualTo("weekly");
		assertThat(json.path("studyDay").isNull()).isTrue();
		assertThat(json.path("periodStart").asString()).isEqualTo("2026-11-02");
		assertThat(json.path("periodEnd").asString()).isEqualTo("2026-11-08");
		assertThat(json.path("title").asString()).isEqualTo(title);
		assertThat(json.path("summary").asString()).isEqualTo(summary);
		assertThat(json.path("notice").asString()).isEqualTo(NOTICE);
		assertThat(json.path("url").asString()).isEqualTo(url);
		assertThat(json.path("text").asString())
			.isEqualTo(title + "\n" + summary + "\n" + NOTICE + "\n정산 보기: " + url);
		assertThat(json.path("counts").isNull()).isTrue();
	}

	@Test
	@DisplayName("S29: 주간 카드에는 방장에게도 카카오톡 공유 토큰을 주지 않는다 (공유한 날로 세지 않음, 결정 제안서 022)")
	void weeklyCardHasNoKakaoToken() {
		batch.settleStudy(studyId);

		JsonNode json = TestApi.json(card(study.ownerId(), studyId));

		assertThat(json.path("type").asString()).isEqualTo("weekly");
		assertThat(json.has("kakaoCallbackToken")).isTrue();
		assertThat(json.path("kakaoCallbackToken").isNull()).isTrue();
	}

	@Test
	@DisplayName("S21: 주간 정산이 아직 없으면 공유 카드는 404(WEEKLY_SETTLEMENT_NOT_FOUND)다")
	void noWeeklySettlementYet() {
		MvcTestResult result = card(study.memberId(), studyId);

		assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(TestApi.json(result).path("code").asString()).isEqualTo("WEEKLY_SETTLEMENT_NOT_FOUND");
	}

	@Test
	@DisplayName("S21: 혼자 쓰기 스터디는 스냅샷만 남기고 알리지 않는다. 주간 공유 카드는 409다 (R15, 사람이 정함 2026-12-22 '스냅샷만 남김')")
	void soloStudyIsNotShared() {
		notifications.setStudyMode(studyId, "SOLO");

		assertThat(batch.settleStudy(studyId)).isTrue();

		assertThat(settlements.ofStudy(studyId)).hasSize(1);
		assertThat(notifications.ofStudy(studyId)).isEmpty();
		MvcTestResult result = card(study.ownerId(), studyId);
		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).path("code").asString()).isEqualTo("SOLO_STUDY_NO_SHARING");
	}

	@Test
	@DisplayName("T19: 다른 스터디의 주간 카드는 404이고 로그인하지 않으면 401이다")
	void t19OtherStudiesCannotReadTheCard() {
		batch.settleStudy(studyId);
		LedgerStudy other = new LedgerRows(jdbc).study("s21-notify-other", "FINE", 1000);

		assertThat(card(other.memberId(), studyId)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(card(study.memberId(), Long.MAX_VALUE)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.getAnonymous("/api/studies/{id}/share-card?type=weekly", studyId))
			.hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	@DisplayName("S21: 알림 행을 넣지 못하면 스냅샷도 남지 않아 다음 실행이 둘 다 만든다")
	void snapshotAndNotificationCommitTogether() {
		String name = "s21_fail_weekly_" + studyId;
		jdbc.sql("""
				create function studybot.%1$s() returns trigger language plpgsql as $f$
				begin
					if new.type = 'WEEKLY_SETTLEMENT' and new.study_id = %2$d then
						raise exception 'S21 테스트가 일부러 낸 오류';
					end if;
					return new;
				end $f$
				""".formatted(name, studyId)).update();
		jdbc.sql("create trigger %1$s before insert on studybot.notifications for each row execute function studybot.%1$s()"
			.formatted(name)).update();
		try {
			batch.run();
		}
		finally {
			jdbc.sql("drop trigger %1$s on studybot.notifications".formatted(name)).update();
			jdbc.sql("drop function studybot.%1$s()".formatted(name)).update();
		}
		assertThat(settlements.ofStudy(studyId)).isEmpty();

		assertThat(batch.settleStudy(studyId)).isTrue();
		assertThat(notifications.ofStudy(studyId, "WEEKLY_SETTLEMENT")).hasSize(1);
	}

	@Test
	@DisplayName("S21: 방장의 계정 삭제와 겹쳐도 교착하지 않는다. 사용자 행을 스터디 행보다 먼저 잡는다 (결정 011 '잠금')")
	void doesNotDeadlockWithOwnerAccountDeletion() throws Exception {
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<Boolean> settling = new TransactionTemplate(transactionManager).execute(status -> {
				// 계정 삭제의 순서: 사용자 행 FOR UPDATE → 스터디 행 (AccountDeletionService, study 참여자)
				lockRow("users", study.ownerId());
				Future<Boolean> run = executor.submit(() -> batch.settleStudy(studyId));
				// FK 확인이 기다리면 바깥 INSERT로 보여서 쿼리 글로 거르지 않는다
				await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("") == 1);
				jdbc.sql("set local lock_timeout = '3s'").update();
				lockRow("studies", studyId);
				return run;
			});
			assertThat(settling.get(30, TimeUnit.SECONDS)).isTrue();
		}
		assertThat(notifications.ofStudy(studyId, "WEEKLY_SETTLEMENT")).hasSize(1);
	}

	private void lockRow(String table, long id) {
		jdbc.sql("select id from studybot." + table + " where id = :id for update")
			.param("id", id)
			.query(Long.class)
			.single();
	}

	private void assertOneOwnerFallback(NotificationRow discord) {
		List<NotificationRow> pushes = notifications.ofStudy(studyId, "WEEKLY_SETTLEMENT")
			.stream()
			.filter(row -> row.channel().equals("WEB_PUSH"))
			.toList();
		assertThat(pushes).singleElement().satisfies(row -> {
			assertThat(row.userId()).isEqualTo(study.ownerId());
			assertThat(row.dedupeKey()).isEqualTo("WEEKLY:" + studyId + ":2026-11-02:owner");
			assertThat(row.studyDay()).isEqualTo(NOV_2);
			assertThat(row.expiresAt()).isEqualTo(NEXT_MONDAY_NINE);
			assertThat(JSON.readTree(row.payload())).isEqualTo(JSON.readTree(discord.payload()));
		});
	}

	private NotificationRow onlyWeekly() {
		List<NotificationRow> weekly = notifications.ofStudy(studyId, "WEEKLY_SETTLEMENT");
		assertThat(weekly).hasSize(1);
		return weekly.getFirst();
	}

	/** 이 스터디 일부터 '공유 카드 벌금 금액 표시'를 켠 규칙 버전. */
	private void showFineAmountFrom(LocalDate day) {
		StudyDayRows rows = new StudyDayRows(jdbc);
		if (day.isAfter(StudyDayRows.NOV_1)) {
			long ruleId = rows.addRule(studyId, day, 1, java.time.LocalTime.MIDNIGHT, 30, "");
			new LedgerRows(jdbc).setRulePenalty(ruleId, "FINE", 1000);
		}
		jdbc.sql("update studybot.study_rules set show_fine_amount = true where study_id = :id and effective_from = :day")
			.param("id", studyId)
			.param("day", day)
			.update();
	}

	private Webhook registered() {
		Webhook webhook = DiscordStub.newWebhook();
		assertThat(api.putJson(study.ownerId(), "/api/studies/{id}/channels/discord",
				"{\"webhookUrl\":\"" + webhook.officialUrl() + "\"}", studyId))
			.hasStatusOk();
		return webhook;
	}

	private MvcTestResult card(long userId, long study) {
		return api.getWithParams(userId, "/api/studies/" + study + "/share-card", "type", "weekly");
	}

	/** 가입 순서의 이름 둘. */
	private String names() {
		return ownerLogin + ", " + memberLogin;
	}

}
