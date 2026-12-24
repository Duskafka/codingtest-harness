package com.duskafka.studybot.notification;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LockWaiters;
import com.duskafka.studybot.notification.DiscordStub.Webhook;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import com.duskafka.studybot.notification.reminder.ReminderGenerator;
import com.duskafka.studybot.notification.reminder.SecondReminderGenerator;
import com.duskafka.studybot.notification.reminder.SecondReminderSchedule;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 두 번째 마감 전 알림의 생성과 발송 직전 재확인 (S28 만들 것 1, 5.8, T14·T15·T16과 같은 대상·방식).
 *
 * <p>기본 스터디: 서울, 기준 시각 00:00, 목표 1문제, 알림 오프셋 120분, 1기 11-01~11-28 ({@link StudyDayRows#standardStudy}). 그래서
 * 11/20(금)의 첫 알림은 22:00, 마감 60분 전으로 켠 사람의 두 번째 알림은 23:00, 마감은 11/21 00:00이다. 테스트는 스터디 하나씩
 * {@link SecondReminderGenerator#remindStudy}로 돌린다 (공유 DB의 다른 스터디를 건드리지 않음).
 */
@IntegrationTest
class SecondReminderIntegrationTest {

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final Instant FIRST_AT = seoul(NOV_20, 22, 0);

	private static final Instant SECOND_AT = seoul(NOV_20, 23, 0);

	private static final Instant DEADLINE = seoul(NOV_21, 0, 0);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private ReminderGenerator firstGenerator;

	@Autowired
	private SecondReminderGenerator secondGenerator;

	@Autowired
	private SecondReminderSchedule schedule;

	@Autowired
	private NotificationDispatcher dispatcher;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private NotificationRows notifications;

	private NotificationSettingsRows settings;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		notifications = new NotificationRows(jdbc);
		settings = new NotificationSettingsRows(jdbc);
		notifications.expireLeftovers();
	}

	/** 201로 답하는 기기 하나. 첫 알림이 실제로 보내지게 한다. */
	private String device(long userId) {
		String endpoint = WebPushStub.newEndpoint();
		WebPushStub.reply(endpoint, 201);
		notifications.insertSubscription(userId, endpoint, PushReceiver.create());
		return endpoint;
	}

	/** 마감 60분 전으로 켜고 기기도 있는 멤버 하나의 스터디. */
	private Enabled enabled(String login) {
		long userId = rows.newUser(login);
		TestStudy study = rows.standardStudy(userId);
		settings.secondReminder(userId, 60);
		return new Enabled(study.studyId(), userId, study.membershipId(), device(userId));
	}

	private record Enabled(long studyId, long userId, long membershipId, String endpoint) {
	}

	/** 11/20 22:00에 첫 알림을 만들어 보낸다. */
	private void sendFirst(long studyId) {
		clock.setInstant(FIRST_AT);
		firstGenerator.remindStudy(studyId);
		dispatcher.run();
	}

	private int remindSecondAt(long studyId, Instant at) {
		clock.setInstant(at);
		return secondGenerator.remindStudy(studyId);
	}

	private List<NotificationRow> seconds(long studyId) {
		return notifications.ofStudy(studyId, "REMINDER")
			.stream()
			.filter(row -> row.dedupeKey().endsWith(":second"))
			.toList();
	}

	private NotificationRow first(long studyId) {
		return notifications.ofStudy(studyId, "REMINDER")
			.stream()
			.filter(row -> !row.dedupeKey().endsWith(":second"))
			.findFirst()
			.orElseThrow();
	}

	// --- 대상 (T14) ---

	@Test
	@DisplayName("T14: 두 번째 알림은 켠 멤버에게만, 그 시각에 아직 남았을 때만 만든다. 그새 풀었거나 면제권을 썼거나 탈퇴한 멤버, 가입한 날인 멤버는 켰어도 빠진다")
	void t14OnlyMembersWhoTurnedItOnAndStillRemain() {
		long alice = rows.newUser("s28-alice");
		long notOn = rows.newUser("s28-not-on");
		long solved = rows.newUser("s28-solved");
		long exempted = rows.newUser("s28-exempted");
		long left = rows.newUser("s28-left");
		long joinedToday = rows.newUser("s28-joined-today");
		TestStudy study = rows.standardStudy(alice);
		long studyId = study.studyId();
		rows.join(studyId, notOn, NOV_1);
		rows.join(studyId, solved, NOV_1);
		rows.join(studyId, exempted, NOV_1);
		long leftMembership = rows.join(studyId, left, NOV_1);
		rows.join(studyId, joinedToday, seoul(NOV_20, 9, 0), NOV_21);
		for (long userId : List.of(alice, solved, exempted, left, joinedToday)) {
			settings.secondReminder(userId, 60);
		}
		for (long userId : List.of(alice, notOn, solved, exempted, left)) {
			device(userId);
		}
		sendFirst(studyId);
		assertThat(notifications.ofStudy(studyId, "REMINDER")).as("첫 알림은 켜지 않은 멤버에게도 지금처럼 간다")
			.extracting(NotificationRow::userId)
			.containsExactlyInAnyOrder(alice, notOn, solved, exempted, left);
		rows.putMemberDay(studyId, solved, NOV_20, 1, null, null);
		rows.putMemberDay(studyId, exempted, NOV_20, 0, null, seoul(NOV_20, 22, 30));
		rows.leave(leftMembership, seoul(NOV_20, 22, 30));

		remindSecondAt(studyId, SECOND_AT);

		assertThat(seconds(studyId)).extracting(NotificationRow::userId).containsExactly(alice);
	}

	@Test
	@DisplayName("T14: 쉬는 날에는 두 번째 알림도 만들지 않는다")
	void t14RestDayHasNoSecondReminder() {
		long alice = rows.newUser("s28-rest");
		TestStudy study = rows.standardStudy(alice, SEOUL, LocalTime.MIDNIGHT, 30, "FRIDAY");
		settings.secondReminder(alice, 60);
		sendFirst(study.studyId());

		assertThat(remindSecondAt(study.studyId(), SECOND_AT)).isZero();

		assertThat(notifications.ofStudy(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S28: 23:00에는 다 풀었지만 그 뒤 다시 남음이 된 멤버(풀이 취소)에게는 마감 전이면 만든다")
	void memberWhoRemainsAgainIsReminded() {
		Enabled member = enabled("s28-again");
		sendFirst(member.studyId());
		rows.putMemberDay(member.studyId(), member.userId(), NOV_20, 1, null, null);
		assertThat(remindSecondAt(member.studyId(), SECOND_AT)).isZero();
		jdbc.sql("update studybot.member_days set solved_count = 0 where study_id = :studyId and user_id = :userId")
			.param("studyId", member.studyId())
			.param("userId", member.userId())
			.update();

		assertThat(remindSecondAt(member.studyId(), seoul(NOV_20, 23, 20))).isEqualTo(1);
	}

	// --- 시각과 행 ---

	@Test
	@DisplayName("S28: 마감 60분 전이 되기 전에는 만들지 않는다. 행은 첫 알림과 같은 종류이고 키에 :second가 붙고 만료는 그날 마감이다")
	void createdAtTheChosenTimeBeforeTheDeadline() {
		Enabled member = enabled("s28-row");
		sendFirst(member.studyId());

		assertThat(remindSecondAt(member.studyId(), SECOND_AT.minusSeconds(1))).isZero();
		assertThat(remindSecondAt(member.studyId(), SECOND_AT)).isEqualTo(1);

		assertThat(seconds(member.studyId())).singleElement().satisfies(row -> {
			assertThat(row.channel()).isEqualTo("WEB_PUSH");
			assertThat(row.userId()).isEqualTo(member.userId());
			assertThat(row.studyDay()).isEqualTo(NOV_20);
			assertThat(row.dedupeKey())
				.isEqualTo("REMINDER:" + member.studyId() + ":" + member.userId() + ":2026-11-20:second");
			assertThat(row.status()).isEqualTo("PENDING");
			assertThat(row.nextAttemptAt()).isEqualTo(SECOND_AT);
			assertThat(row.expiresAt()).isEqualTo(DEADLINE);
			JsonNode payload = JSON.readTree(row.payload());
			assertThat(payload.path("title").asString()).isEqualTo("S09 스터디");
			assertThat(payload.path("body").asString()).isEqualTo("아직 1문제 남았어요, 24시 마감");
			assertThat(payload.path("url").asString()).isEqualTo("/studies/" + member.studyId() + "/today");
		});
	}

	@Test
	@DisplayName("S28: 한 스터디 안에서도 사람마다 자기가 정한 시각에 만든다")
	void eachMemberHasTheirOwnTime() {
		Enabled alice = enabled("s28-time-alice");
		long bob = rows.newUser("s28-time-bob");
		rows.join(alice.studyId(), bob, NOV_1);
		settings.secondReminder(bob, 30);
		device(bob);
		sendFirst(alice.studyId());

		remindSecondAt(alice.studyId(), SECOND_AT);
		assertThat(seconds(alice.studyId())).extracting(NotificationRow::userId).containsExactly(alice.userId());
		remindSecondAt(alice.studyId(), seoul(NOV_20, 23, 30));
		assertThat(seconds(alice.studyId())).extracting(NotificationRow::userId)
			.containsExactly(alice.userId(), bob);
	}

	@ParameterizedTest(name = "첫 알림 {0}분 전, 두 번째 {1}분 전 → {2}개")
	@CsvSource({ "60, 60, 0", "60, 90, 0", "60, 59, 1", "360, 180, 1" })
	@DisplayName("S28: 그 스터디의 첫 알림보다 늦을 때만 만든다. 같은 시각이거나 더 이르면 그 스터디에는 가지 않는다")
	void onlyWhenLaterThanTheFirstReminder(int firstOffset, int secondMinutes, int expected) {
		long alice = rows.newUser("s28-offset");
		long studyId = rows.newStudy(SEOUL);
		notifications.setReminderOffset(rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, ""), firstOffset);
		rows.addSeason(studyId, 1, NOV_1, NOV_28);
		rows.join(studyId, alice, NOV_1);
		device(alice);
		settings.secondReminder(alice, secondMinutes);
		clock.setInstant(DEADLINE.minus(Duration.ofMinutes(firstOffset)));
		firstGenerator.remindStudy(studyId);
		// 나간 첫 알림이 두 번째를 대신하는 규칙에 가리지 않게 실패로 둔다. 남는 것은 시각을 견주는 규칙뿐이다
		setStatus(first(studyId).id(), "FAILED", null);

		remindSecondAt(studyId, DEADLINE.minus(Duration.ofMinutes(Math.min(secondMinutes, firstOffset))));
		remindSecondAt(studyId, DEADLINE.minusSeconds(1));

		assertThat(seconds(studyId)).hasSize(expected);
	}

	@Test
	@DisplayName("S28: 그 시각이 지난 뒤에 켜면 마감 전까지는 다음 실행에 만든다")
	void turnedOnAfterTheTimeIsCreatedAtTheNextRun() {
		long alice = rows.newUser("s28-late-on");
		TestStudy study = rows.standardStudy(alice);
		device(alice);
		sendFirst(study.studyId());
		assertThat(remindSecondAt(study.studyId(), seoul(NOV_20, 23, 29))).isZero();
		settings.secondReminder(alice, 60);

		assertThat(remindSecondAt(study.studyId(), seoul(NOV_20, 23, 30))).isEqualTo(1);
	}

	@Test
	@DisplayName("S28: 서버가 마감 뒤에 켜졌으면 지난 날의 두 번째 알림은 만들지 않는다")
	void nothingAfterTheDeadline() {
		Enabled member = enabled("s28-after-deadline");
		sendFirst(member.studyId());

		assertThat(remindSecondAt(member.studyId(), DEADLINE)).isZero();
		assertThat(remindSecondAt(member.studyId(), seoul(NOV_21, 0, 10))).isZero();

		assertThat(seconds(member.studyId())).isEmpty();
	}

	// --- 첫 알림과 겹칠 때 ---

	@ParameterizedTest(name = "첫 알림 {0} {1} → {2}개")
	@CsvSource({ "PENDING,, 0", "SENDING,, 0", "SENT, 22:59, 1", "SENT, 23:00, 0", "SENT, 23:20, 0", "FAILED,, 1",
			"SKIPPED,, 1", "EXPIRED,, 0" })
	@DisplayName("S28: 첫 알림이 아직 기다리는 중이면 만들지 않고, 두 번째 알림 시각이 지나서야 나갔으면 그것으로 대신한다 (거의 같은 알림 둘이 함께 가지 않게)")
	void waitsForTheFirstReminder(String status, @Nullable LocalTime sentAt, int expected) {
		Enabled member = enabled("s28-first-" + status.toLowerCase());
		clock.setInstant(FIRST_AT);
		firstGenerator.remindStudy(member.studyId());
		setStatus(first(member.studyId()).id(), status, sentAt == null ? null : NOV_20.atTime(sentAt).atZone(SEOUL).toInstant());

		remindSecondAt(member.studyId(), seoul(NOV_20, 23, 30));

		assertThat(seconds(member.studyId())).hasSize(expected);
	}

	private void setStatus(long id, String status, @Nullable Instant sentAt) {
		jdbc.sql("""
				update studybot.notifications
				set status = :status, sent_at = :sentAt,
					locked_until = case when :status = 'SENDING' then cast(:lockedUntil as timestamptz) end
				where id = :id
				""")
			.param("status", status)
			.param("sentAt", sentAt == null ? null : Timestamp.from(sentAt))
			.param("lockedUntil", Timestamp.from(seoul(NOV_20, 23, 45)))
			.param("id", id)
			.update();
	}

	@Test
	@DisplayName("S28: 서버가 두 알림 시각을 모두 지나 켜졌으면 첫 알림 하나만 간다. 두 번째 생성이 먼저 돌아도 첫 알림을 기다린다")
	void serverDownOverBothTimesSendsOnlyTheFirst() {
		Enabled member = enabled("s28-down");

		assertThat(remindSecondAt(member.studyId(), seoul(NOV_20, 23, 10))).isZero();
		firstGenerator.remindStudy(member.studyId());
		dispatcher.run();
		assertThat(remindSecondAt(member.studyId(), seoul(NOV_20, 23, 11))).isZero();

		assertThat(notifications.ofStudy(member.studyId(), "REMINDER")).singleElement()
			.satisfies(row -> assertThat(row.status()).isEqualTo("SENT"));
		assertThat(WebPushStub.requestsTo(member.endpoint())).hasSize(1);
	}

	@Test
	@DisplayName("S28: 공유 유도와 디스코드 현황은 다시 만들지 않는다 (두 번째는 켠 멤버의 알림뿐)")
	void sharePromptAndDiscordStatusAreNotRepeated() {
		Enabled member = enabled("s28-share");
		long owner = notifications.ownerOf(member.studyId());
		rows.joinAsOwner(member.studyId(), owner, NOV_1);
		device(owner);
		Webhook webhook = DiscordStub.newWebhook();
		DiscordStub.reply(webhook, 204);
		clock.setInstant(FIRST_AT);
		assertThat(new TestApi(mvc, jdbc).putJson(owner, "/api/studies/{id}/channels/discord",
				"{\"webhookUrl\":\"" + webhook.officialUrl() + "\"}", member.studyId()))
			.hasStatusOk();
		sendFirst(member.studyId());

		remindSecondAt(member.studyId(), SECOND_AT);

		assertThat(seconds(member.studyId())).extracting(NotificationRow::userId).containsExactly(member.userId());
		assertThat(notifications.ofStudy(member.studyId(), "SHARE_PROMPT")).hasSize(1);
		assertThat(notifications.ofStudy(member.studyId(), "DISCORD_STATUS")).hasSize(1);
	}

	// --- 하루에 하나 (T15) ---

	@Test
	@DisplayName("T15: 두 번째 알림 생성을 두 번 돌려도 하루에 하나다. 받은 뒤에 시각을 더 늦게 바꿔도 하나다")
	void t15RunningTwiceCreatesOne() {
		Enabled member = enabled("s28-once");
		sendFirst(member.studyId());

		assertThat(remindSecondAt(member.studyId(), SECOND_AT)).isEqualTo(1);
		assertThat(remindSecondAt(member.studyId(), SECOND_AT)).isZero();
		dispatcher.run();
		settings.secondReminder(member.userId(), 30);
		assertThat(remindSecondAt(member.studyId(), seoul(NOV_20, 23, 30))).isZero();

		assertThat(seconds(member.studyId())).hasSize(1);
	}

	@Test
	@DisplayName("T15: 두 번째 알림 생성 둘이 겹쳐 돌아도 사람마다 하나다 (dedupe_key)")
	void t15OverlappingRunsCreateOne() throws Exception {
		Enabled member = enabled("s28-overlap");
		sendFirst(member.studyId());
		clock.setInstant(SECOND_AT);

		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			List<Future<Integer>> runs = new TransactionTemplate(transactionManager).execute(status -> {
				// 받는 사람의 행을 잡아, 둘 다 키가 없는 것을 본 뒤 넣다가 기다리게 한다
				holdUser(member.userId());
				Future<Integer> one = executor.submit(() -> secondGenerator.remindStudy(member.studyId()));
				awaitWaiters(1);
				Future<Integer> two = executor.submit(() -> secondGenerator.remindStudy(member.studyId()));
				awaitWaiters(2);
				return List.of(one, two);
			});
			assertThat(runs.get(0).get(30, TimeUnit.SECONDS) + runs.get(1).get(30, TimeUnit.SECONDS)).isEqualTo(1);
		}

		assertThat(seconds(member.studyId())).hasSize(1);
	}

	// --- 발송 (T16) ---

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "풀었음", "면제권을 씀", "탈퇴함" })
	@DisplayName("T16: 두 번째 알림을 보내기 직전에 목표를 채웠거나 면제권을 썼거나 탈퇴했으면 SKIPPED이고 보내지 않는다")
	void t16DoneBeforeSendingIsSkipped(String change) {
		Enabled member = enabled("s28-skip");
		sendFirst(member.studyId());
		remindSecondAt(member.studyId(), SECOND_AT);
		switch (change) {
			case "풀었음" -> rows.putMemberDay(member.studyId(), member.userId(), NOV_20, 1, null, null);
			case "면제권을 씀" -> rows.putMemberDay(member.studyId(), member.userId(), NOV_20, 0, null, SECOND_AT);
			default -> rows.leave(member.membershipId(), SECOND_AT);
		}

		dispatcher.run();

		assertThat(seconds(member.studyId())).singleElement()
			.satisfies(row -> assertThat(row.status()).isEqualTo("SKIPPED"));
		assertThat(WebPushStub.requestsTo(member.endpoint())).as("첫 알림만 갔다").hasSize(1);
	}

	@Test
	@DisplayName("S28: 두 번째 알림을 만든 뒤 보내기 전에 껐으면 SKIPPED이고 보내지 않는다 (켠 멤버에게만)")
	void turnedOffBeforeSendingIsSkipped() {
		Enabled member = enabled("s28-turned-off");
		sendFirst(member.studyId());
		remindSecondAt(member.studyId(), SECOND_AT);
		settings.secondReminder(member.userId(), null);

		dispatcher.run();

		assertThat(seconds(member.studyId())).singleElement()
			.satisfies(row -> assertThat(row.status()).isEqualTo("SKIPPED"));
		assertThat(WebPushStub.requestsTo(member.endpoint())).as("첫 알림만 갔다").hasSize(1);
	}

	@Test
	@DisplayName("S28: 아직 남았으면 보낸다. 첫 알림과 Topic이 같아 아직 받지 못한 첫 알림을 덮고, 마감까지만 유효하다")
	void stillRemainingIsSentWithTheSameTopic() {
		Enabled member = enabled("s28-send");
		sendFirst(member.studyId());
		remindSecondAt(member.studyId(), SECOND_AT);

		dispatcher.run();

		assertThat(seconds(member.studyId())).singleElement().satisfies(row -> {
			assertThat(row.status()).isEqualTo("SENT");
			assertThat(row.sentAt()).isEqualTo(SECOND_AT);
		});
		List<LoggedRequest> requests = WebPushStub.requestsTo(member.endpoint());
		assertThat(requests).hasSize(2);
		assertThat(requests.get(1).getHeader("Topic")).isEqualTo(requests.get(0).getHeader("Topic"));
		assertThat(requests.get(1).getHeader("Urgency")).isEqualTo("high");
		assertThat(requests.get(1).getHeader("TTL")).isEqualTo("3600");
	}

	// --- 여러 스터디 ---

	@Test
	@DisplayName("S28: 켠 멤버의 활성 스터디마다 그 스터디의 마감에서 센다. 닫힌 스터디·나간 스터디는 보지 않고, 한 스터디의 오류가 다른 스터디를 막지 않는다")
	void runLooksAtEveryStudyOfMembersWhoTurnedItOn() {
		// 다른 테스트가 남긴 스터디(2026년)는 아직 시작하지 않아 할 일이 없도록 2025년 날짜로 본다
		LocalDate startDay = LocalDate.of(2025, 3, 1);
		ZoneId kolkata = ZoneId.of("Asia/Kolkata");
		long alice = rows.newUser("s28-run");
		device(alice);
		settings.secondReminder(alice, 60);
		long broken = rows.newStudy(SEOUL);
		rows.join(broken, alice, startDay);
		long seoulStudy = study(SEOUL, startDay, alice);
		long kolkataStudy = study(kolkata, startDay, alice);
		long closed = study(SEOUL, startDay, alice);
		long left = study(SEOUL, startDay, rows.newUser("s28-run-other"));
		rows.leave(rows.join(left, alice, Instant.parse("2025-02-01T00:00:00Z"), startDay), seoul(startDay, 12, 0));
		LocalDate day = startDay.plusDays(5);
		for (long studyId : List.of(seoulStudy, kolkataStudy, closed, left)) {
			notifications.setLastRemindedDay(studyId, day);
		}
		jdbc.sql("update studybot.studies set status = 'CLOSED' where id = :id").param("id", closed).update();

		clock.setInstant(day.atTime(23, 0).atZone(SEOUL).toInstant());
		secondGenerator.run();
		assertThat(seconds(seoulStudy)).extracting(NotificationRow::userId).containsExactly(alice);
		assertThat(seconds(kolkataStudy)).as("인도는 아직 19:30").isEmpty();

		clock.setInstant(day.atTime(23, 0).atZone(kolkata).toInstant());
		secondGenerator.run();
		assertThat(seconds(kolkataStudy)).extracting(NotificationRow::userId).containsExactly(alice);
		assertThat(seconds(closed)).isEmpty();
		assertThat(seconds(left)).isEmpty();
	}

	private long study(ZoneId zone, LocalDate startDay, long memberId) {
		long studyId = rows.newStudy(zone);
		Instant joinedAt = Instant.parse("2025-02-01T00:00:00Z");
		jdbc.sql("update studybot.studies set created_at = :at where id = :id")
			.param("at", Timestamp.from(joinedAt))
			.param("id", studyId)
			.update();
		rows.addRule(studyId, startDay, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, startDay, startDay.plusDays(27));
		rows.join(studyId, memberId, joinedAt, startDay);
		return studyId;
	}

	@Test
	@DisplayName("S28: 두 번째 알림 생성이 도는 동안 다른 서버의 실행은 바로 끝난다 (ShedLock)")
	void secondServerIsSkippedByTheLock() throws Exception {
		LocalDate startDay = LocalDate.of(2025, 3, 1);
		long alice = rows.newUser("s28-shedlock");
		device(alice);
		settings.secondReminder(alice, 60);
		long studyId = study(SEOUL, startDay, alice);
		LocalDate day = startDay.plusDays(6);
		notifications.setLastRemindedDay(studyId, day);
		clock.setInstant(seoul(day, 23, 0));
		deleteLock();

		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<?> first = new TransactionTemplate(transactionManager).execute(status -> {
				holdUser(alice);
				Future<?> run = executor.submit(schedule::runScheduled);
				awaitWaiters(1);
				try {
					executor.submit(schedule::runScheduled).get(10, TimeUnit.SECONDS);
				}
				catch (Exception ex) {
					throw new IllegalStateException("둘째 실행이 바로 끝나지 않았어요", ex);
				}
				assertThat(run).as("첫 실행은 아직 기다린다").isNotDone();
				return run;
			});
			first.get(30, TimeUnit.SECONDS);
		}
		finally {
			deleteLock();
		}

		assertThat(seconds(studyId)).hasSize(1);
	}

	private void holdUser(long userId) {
		jdbc.sql("select id from studybot.users where id = :id for update").param("id", userId).query(Long.class).single();
	}

	private void awaitWaiters(int count) {
		await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("notifications") == count);
	}

	private void deleteLock() {
		jdbc.sql("delete from studybot.shedlock").update();
	}

}
