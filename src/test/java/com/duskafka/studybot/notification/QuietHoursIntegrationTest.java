package com.duskafka.studybot.notification;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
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
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 방해 금지 시간에 걸린 웹 푸시 (S28 만들 것 2, 5.8). 그 시간 안에는 기기로 보내지 않고 끝난 뒤 보낸다. 끝났을 때 만료가 지났으면 EXPIRED다. 시간은 그 알림이
 * 속한 스터디의 시간대로 센다.
 *
 * <p>기본 스터디는 {@link StudyDayRows#standardStudy}: 서울, 11/20(금)의 첫 알림 22:00, 마감 11/21 00:00.
 */
@IntegrationTest
class QuietHoursIntegrationTest {

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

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
	private NotificationDispatcher dispatcher;

	@Autowired
	private MeterRegistry meterRegistry;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private NotificationRows notifications;

	private NotificationSettingsRows settings;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		notifications = new NotificationRows(jdbc);
		settings = new NotificationSettingsRows(jdbc);
		api = new TestApi(mvc, jdbc);
		notifications.expireLeftovers();
	}

	/** 201로 답하는 기기가 있는 멤버 하나와 그 멤버의 서울 스터디. */
	private Member member(String login) {
		long userId = rows.newUser(login);
		TestStudy study = rows.standardStudy(userId);
		return new Member(study.studyId(), userId, device(userId));
	}

	private record Member(long studyId, long userId, String endpoint) {
	}

	private String device(long userId) {
		String endpoint = WebPushStub.newEndpoint();
		WebPushStub.reply(endpoint, 201);
		notifications.insertSubscription(userId, endpoint, PushReceiver.create());
		return endpoint;
	}

	/** 11/20 첫 알림을 22:00에 만든다. */
	private long reminderAt22(Member member) {
		clock.setInstant(seoul(NOV_20, 22, 0));
		firstGenerator.remindStudy(member.studyId());
		return notifications.ofStudy(member.studyId(), "REMINDER").getFirst().id();
	}

	/** 날과 상관없는 알림 하나 (만료 하루 뒤). 받는 사람이 멤버이기만 하면 보낸다. */
	private long notice(long studyId, long userId, Instant at) {
		return notifications.insertPending("RULE_CHANGED", studyId, userId, null,
				"{\"type\":\"RULE_CHANGED\",\"title\":\"S28\",\"body\":\"규칙이 바뀌어요\",\"url\":\"/studies/" + studyId + "\"}", at,
				at.plus(Duration.ofDays(1)));
	}

	private void dispatchAt(Instant at) {
		clock.setInstant(at);
		dispatcher.run();
	}

	private void assertHeldUntil(long notificationId, Instant end) {
		NotificationRow row = notifications.byId(notificationId);
		assertThat(row.status()).isEqualTo("PENDING");
		assertThat(row.lockedUntil()).isNull();
		assertThat(row.nextAttemptAt()).isEqualTo(end);
		assertThat(settings.heldUntil(notificationId)).isEqualTo(end);
	}

	// --- 미루고 보내기 ---

	@Test
	@DisplayName("S28: 방해 금지 시간에 걸린 웹 푸시는 그 시간 안에 기기로 보내지 않고 끝나는 시각에 보낸다. 시도 횟수는 세지 않는다")
	void heldDuringQuietHoursAndSentAfterwards() {
		Member member = member("s28-quiet");
		settings.quietHours(member.userId(), "21:00", "22:30");
		long id = reminderAt22(member);
		double heldBefore = held();

		dispatcher.run();

		assertHeldUntil(id, seoul(NOV_20, 22, 30));
		assertThat(notifications.byId(id).attempts()).isZero();
		assertThat(notifications.byId(id).lastError()).isNull();
		assertThat(held()).isEqualTo(heldBefore + 1);
		dispatchAt(seoul(NOV_20, 22, 30).minusSeconds(1));
		assertThat(WebPushStub.requestsTo(member.endpoint())).as("방해 금지 시간 안에는 보내지 않는다").isEmpty();

		dispatchAt(seoul(NOV_20, 22, 30));

		NotificationRow row = notifications.byId(id);
		assertThat(row.status()).isEqualTo("SENT");
		assertThat(row.sentAt()).isEqualTo(seoul(NOV_20, 22, 30));
		assertThat(row.attempts()).isEqualTo(1);
		assertThat(WebPushStub.requestsTo(member.endpoint())).hasSize(1);
	}

	private double held() {
		return meterRegistry.counter("studybot.notification.dispatched", "result", "HELD", "reason", "none").count();
	}

	@Test
	@DisplayName("S28: 방해 금지가 끝났을 때 만료(마감)가 지났으면 EXPIRED이고 보내지 않는다")
	void expiredWhenQuietHoursEndAfterTheDeadline() {
		Member member = member("s28-quiet-expired");
		settings.quietHours(member.userId(), "21:00", "07:00");
		long id = reminderAt22(member);
		dispatcher.run();
		dispatchAt(seoul(NOV_21, 6, 59));
		assertThat(WebPushStub.requestsTo(member.endpoint())).isEmpty();

		dispatchAt(seoul(NOV_21, 7, 0));

		assertThat(notifications.byId(id).status()).isEqualTo("EXPIRED");
		assertThat(WebPushStub.requestsTo(member.endpoint())).isEmpty();
	}

	@Test
	@DisplayName("S28: 방해 금지가 끝나고 보내기 직전에도 다시 확인한다. 그새 목표를 채웠으면 SKIPPED다 (T16)")
	void recheckedAfterQuietHours() {
		Member member = member("s28-quiet-solved");
		settings.quietHours(member.userId(), "21:00", "22:30");
		long id = reminderAt22(member);
		dispatcher.run();
		rows.putMemberDay(member.studyId(), member.userId(), NOV_20, 1, null, null);

		dispatchAt(seoul(NOV_20, 22, 30));

		assertThat(notifications.byId(id).status()).isEqualTo("SKIPPED");
		assertThat(WebPushStub.requestsTo(member.endpoint())).isEmpty();
	}

	@Test
	@DisplayName("S28: 자정을 넘기는 방해 금지는 밤에도 새벽에도 같은 아침에 끝난다")
	void quietHoursAcrossMidnight() {
		Member member = member("s28-quiet-midnight");
		settings.quietHours(member.userId(), "23:00", "07:00");
		Instant morning = seoul(NOV_21, 7, 0);
		long beforeStart = notice(member.studyId(), member.userId(), seoul(NOV_20, 22, 59));
		dispatchAt(seoul(NOV_20, 22, 59));
		assertThat(notifications.byId(beforeStart).status()).isEqualTo("SENT");

		long atNight = notice(member.studyId(), member.userId(), seoul(NOV_20, 23, 0));
		dispatchAt(seoul(NOV_20, 23, 0));
		assertHeldUntil(atNight, morning);
		long atDawn = notice(member.studyId(), member.userId(), seoul(NOV_21, 6, 59));
		dispatchAt(seoul(NOV_21, 6, 59));
		assertHeldUntil(atDawn, morning);

		dispatchAt(morning);
		assertThat(notifications.byId(atDawn).status()).isEqualTo("SENT");
		assertThat(WebPushStub.requestsTo(member.endpoint())).as("밤의 것은 새 규칙 알림이 있어 건너뛴다").hasSize(2);
	}

	@Test
	@DisplayName("S28: 방해 금지 시간은 그 알림이 속한 스터디의 시간대로 센다. 서울과 뉴욕 스터디에 있는 멤버는 같은 순간에도 하나만 밀린다")
	void countedInEachStudysTimezone() {
		Member member = member("s28-zones");
		long newYorkStudy = rows.standardStudy(member.userId(), NEW_YORK, LocalTime.MIDNIGHT, 30, "").studyId();
		settings.quietHours(member.userId(), "22:00", "23:00");
		// 서울 22:30 = 뉴욕 08:30
		Instant seoulNight = seoul(NOV_20, 22, 30);
		long toSeoul = notice(member.studyId(), member.userId(), seoulNight);
		long toNewYork = notice(newYorkStudy, member.userId(), seoulNight);

		dispatchAt(seoulNight);

		assertHeldUntil(toSeoul, seoul(NOV_20, 23, 0));
		assertThat(notifications.byId(toNewYork).status()).isEqualTo("SENT");
		dispatchAt(seoul(NOV_20, 23, 0));
		assertThat(notifications.byId(toSeoul).status()).isEqualTo("SENT");

		// 뉴욕 22:30 = 서울 다음 날 12:30
		Instant newYorkNight = NOV_20.atTime(22, 30).atZone(NEW_YORK).toInstant();
		long toSeoulAtNoon = notice(member.studyId(), member.userId(), newYorkNight);
		long toNewYorkAtNight = notice(newYorkStudy, member.userId(), newYorkNight);

		dispatchAt(newYorkNight);

		assertThat(notifications.byId(toSeoulAtNoon).status()).isEqualTo("SENT");
		assertHeldUntil(toNewYorkAtNight, NOV_20.atTime(23, 0).atZone(NEW_YORK).toInstant());
	}

	// --- 무엇에 거는지 ---

	@ParameterizedTest
	@ValueSource(strings = { "REMINDER", "SHARE_PROMPT", "RULE_CHANGED", "DAILY_RESULT", "DISCORD_DISABLED",
			"WEEKLY_SETTLEMENT", "APPEAL", "SEASON_CONTINUE", "SEASON_SUMMARY" })
	@DisplayName("S28: 방해 금지는 그 멤버에게 가는 모든 종류의 웹 푸시에 건다")
	void everyWebPushTypeIsHeld(String type) {
		Member member = member("s28-type");
		settings.quietHours(member.userId(), "21:00", "22:30");
		Instant now = seoul(NOV_20, 22, 0);
		long id = notifications.insertPending(type, member.studyId(), member.userId(), NOV_20,
				"{\"type\":\"" + type + "\",\"title\":\"S28\",\"body\":\"본문\",\"url\":\"/studies/" + member.studyId() + "\"}",
				now, seoul(NOV_21, 0, 0));

		dispatchAt(now);

		assertHeldUntil(id, seoul(NOV_20, 22, 30));
		assertThat(WebPushStub.requestsTo(member.endpoint())).isEmpty();
	}

	@Test
	@DisplayName("S28: 디스코드 채널 게시는 방장이 방해 금지를 켰어도 늦추지 않는다 (채널은 사람의 기기가 아님)")
	void discordPostIsNotHeld() {
		Member member = member("s28-discord");
		long owner = notifications.ownerOf(member.studyId());
		rows.joinAsOwner(member.studyId(), owner, NOV_1);
		settings.quietHours(owner, "21:00", "22:30");
		settings.quietHours(member.userId(), "21:00", "22:30");
		Webhook webhook = DiscordStub.newWebhook();
		DiscordStub.reply(webhook, 204);
		Instant now = seoul(NOV_20, 22, 0);
		clock.setInstant(now);
		assertThat(api.putJson(owner, "/api/studies/{id}/channels/discord",
				"{\"webhookUrl\":\"" + webhook.officialUrl() + "\"}", member.studyId()))
			.hasStatusOk();
		long id = notifications.insertDiscordPending("DISCORD_STATUS", member.studyId(), NOV_20,
				"{\"type\":\"DISCORD_STATUS\",\"title\":\"S28\",\"body\":\"11/20 인증 현황\",\"url\":\"/studies/"
						+ member.studyId() + "/today\"}",
				now, seoul(NOV_21, 0, 0));

		dispatcher.run();

		assertThat(notifications.byId(id).status()).isEqualTo("SENT");
		assertThat(settings.heldUntil(id)).isNull();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "설정한 적 없음", "두 번째 알림만 켬", "방해 금지 시간 밖", "다른 멤버만 켬" })
	@DisplayName("S28: 방해 금지를 켜지 않은 멤버에게는 지금과 똑같이 바로 보낸다")
	void sentRightAwayWithoutQuietHours(String situation) {
		Member member = member("s28-quiet-off");
		switch (situation) {
			case "두 번째 알림만 켬" -> settings.secondReminder(member.userId(), 60);
			case "방해 금지 시간 밖" -> settings.quietHours(member.userId(), "22:01", "21:59");
			case "다른 멤버만 켬" -> {
				long other = rows.newUser("s28-quiet-other");
				rows.join(member.studyId(), other, NOV_1);
				settings.quietHours(other, "21:00", "22:30");
			}
			default -> {
			}
		}
		clock.setInstant(seoul(NOV_20, 22, 0));
		firstGenerator.remindStudy(member.studyId());

		dispatcher.run();

		NotificationRow row = notifications.ofStudy(member.studyId(), "REMINDER").getFirst();
		assertThat(row.userId()).isEqualTo(member.userId());
		assertThat(row.status()).isEqualTo("SENT");
		assertThat(row.sentAt()).isEqualTo(seoul(NOV_20, 22, 0));
		assertThat(settings.heldUntil(row.id())).isNull();
		assertThat(WebPushStub.requestsTo(member.endpoint())).hasSize(1);
	}

	@Test
	@DisplayName("S28: 실패해서 다시 보낼 차례가 방해 금지 시간이면 그때도 미룬다")
	void retryIsHeldToo() {
		Member member = member("s28-quiet-retry");
		settings.quietHours(member.userId(), "22:01", "22:30");
		WebPushStub.replyWithRetryAfter(member.endpoint(), 503, "120");
		long id = reminderAt22(member);
		dispatcher.run();
		assertThat(notifications.byId(id).nextAttemptAt()).isEqualTo(seoul(NOV_20, 22, 2));
		assertThat(notifications.byId(id).attempts()).isEqualTo(1);
		WebPushStub.reply(member.endpoint(), 201);

		dispatchAt(seoul(NOV_20, 22, 2));

		assertHeldUntil(id, seoul(NOV_20, 22, 30));
		assertThat(notifications.byId(id).attempts()).isEqualTo(1);
		dispatchAt(seoul(NOV_20, 22, 30));
		assertThat(notifications.byId(id).status()).isEqualTo("SENT");
	}

	@Test
	@DisplayName("S28: 디스코드가 꺼져 방장에게 대신 가는 결과 알림도 방장의 방해 금지에 걸린다")
	void resultSentToTheOwnerInsteadOfDiscordIsHeldToo() {
		Member member = member("s28-result");
		long owner = notifications.ownerOf(member.studyId());
		rows.joinAsOwner(member.studyId(), owner, NOV_1);
		settings.quietHours(owner, "23:00", "07:00");
		String endpoint = device(owner);
		Instant judged = seoul(NOV_21, 0, 45);
		long discord = notifications.insertDiscordPending("DAILY_RESULT", member.studyId(), NOV_20,
				"{\"type\":\"DAILY_RESULT\",\"title\":\"S28\",\"body\":\"11/20 결과\",\"url\":\"/studies/" + member.studyId()
						+ "\"}",
				judged, judged.plus(Duration.ofHours(23)));
		dispatchAt(judged);
		assertThat(notifications.byId(discord).status()).isEqualTo("SKIPPED");
		long replacement = notifications.ofStudy(member.studyId(), "DAILY_RESULT").getLast().id();
		assertThat(notifications.byId(replacement).userId()).isEqualTo(owner);

		dispatchAt(judged.plusSeconds(5));

		assertHeldUntil(replacement, seoul(NOV_21, 7, 0));
		assertThat(WebPushStub.requestsTo(endpoint)).isEmpty();
		dispatchAt(seoul(NOV_21, 7, 0));
		assertThat(notifications.byId(replacement).status()).isEqualTo("SENT");
	}

	// --- 두 번째 알림과 함께 ---

	@Test
	@DisplayName("S28: 두 번째 알림도 방해 금지에 걸리면 끝난 뒤 간다")
	void secondReminderIsHeldToo() {
		Member member = member("s28-both");
		settings.secondReminder(member.userId(), 60);
		settings.quietHours(member.userId(), "22:30", "23:30");
		reminderAt22(member);
		dispatcher.run();
		clock.setInstant(seoul(NOV_20, 23, 0));
		assertThat(secondGenerator.remindStudy(member.studyId())).isEqualTo(1);

		dispatcher.run();
		assertThat(WebPushStub.requestsTo(member.endpoint())).as("첫 알림").hasSize(1);
		dispatchAt(seoul(NOV_20, 23, 30));

		assertThat(WebPushStub.requestsTo(member.endpoint())).hasSize(2);
	}

	@Test
	@DisplayName("S28: 첫 알림이 방해 금지로 밀려 두 번째 알림 시각 뒤에 나가면 하나만 간다")
	void firstReminderHeldPastTheSecondTimeGoesAlone() {
		Member member = member("s28-merged");
		settings.secondReminder(member.userId(), 60);
		settings.quietHours(member.userId(), "21:00", "23:15");
		reminderAt22(member);
		dispatcher.run();
		clock.setInstant(seoul(NOV_20, 23, 0));
		assertThat(secondGenerator.remindStudy(member.studyId())).isZero();

		dispatchAt(seoul(NOV_20, 23, 15));
		clock.setInstant(seoul(NOV_20, 23, 16));
		assertThat(secondGenerator.remindStudy(member.studyId())).isZero();

		assertThat(notifications.ofStudy(member.studyId(), "REMINDER")).singleElement()
			.satisfies(row -> assertThat(row.status()).isEqualTo("SENT"));
		assertThat(WebPushStub.requestsTo(member.endpoint())).hasSize(1);
	}

	// --- 설정을 바꿀 때 ---

	private void save(long userId, @Nullable Integer secondMinutes, @Nullable String start, @Nullable String end) {
		String quiet = start == null ? "null" : "{\"start\": \"" + start + "\", \"end\": \"" + end + "\"}";
		assertThat(api.putJson(userId, "/api/me/notification-settings",
				"{\"secondReminderMinutes\": " + secondMinutes + ", \"quietHours\": " + quiet + "}"))
			.hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S28: 방해 금지를 끄면 밀려 있던 알림을 바로 보낸다")
	void turningQuietHoursOffReleasesHeldNotifications() {
		Member member = member("s28-release");
		settings.quietHours(member.userId(), "21:00", "07:00");
		long id = reminderAt22(member);
		dispatcher.run();
		clock.setInstant(seoul(NOV_20, 22, 10));

		save(member.userId(), null, null, null);
		dispatcher.run();

		assertThat(notifications.byId(id).status()).isEqualTo("SENT");
		assertThat(WebPushStub.requestsTo(member.endpoint())).hasSize(1);
	}

	@Test
	@DisplayName("S28: 방해 금지를 줄이면 밀려 있던 알림은 새 시각에 간다")
	void shorteningQuietHoursMovesHeldNotifications() {
		Member member = member("s28-shorten");
		settings.quietHours(member.userId(), "21:00", "07:00");
		long id = reminderAt22(member);
		dispatcher.run();
		clock.setInstant(seoul(NOV_20, 22, 10));

		save(member.userId(), null, "21:00", "22:30");
		dispatcher.run();

		assertHeldUntil(id, seoul(NOV_20, 22, 30));
		dispatchAt(seoul(NOV_20, 22, 30));
		assertThat(notifications.byId(id).status()).isEqualTo("SENT");
	}

	@Test
	@DisplayName("S28: 설정을 바꿔도 방해 금지 때문에 밀린 것이 아닌 알림(오전 9시에 보낼 기수 요약, 재시도 대기)과 다른 사람의 알림은 앞당기지 않는다")
	void savingDoesNotPullOtherWaitingNotificationsForward() {
		Member member = member("s28-not-held");
		long other = rows.newUser("s28-not-held-other");
		rows.join(member.studyId(), other, NOV_1);
		settings.quietHours(member.userId(), "21:00", "22:00");
		settings.quietHours(other, "21:00", "23:00");
		Instant nineAm = seoul(NOV_21, 9, 0);
		long scheduled = notice(member.studyId(), member.userId(), nineAm);
		long retrying = notice(member.studyId(), member.userId(), seoul(NOV_20, 21, 30));
		long othersHeld = notice(member.studyId(), other, seoul(NOV_20, 21, 30));
		dispatchAt(seoul(NOV_20, 21, 30));
		// 밀렸다가 방해 금지가 끝나 보냈지만 실패해 다시 기다린다
		WebPushStub.replyWithRetryAfter(member.endpoint(), 429, "1800");
		dispatchAt(seoul(NOV_20, 22, 0));
		assertThat(notifications.byId(retrying).nextAttemptAt()).isEqualTo(seoul(NOV_20, 22, 30));
		clock.setInstant(seoul(NOV_20, 22, 10));

		save(member.userId(), 60, null, null);

		assertThat(notifications.byId(scheduled).nextAttemptAt()).isEqualTo(nineAm);
		assertThat(notifications.byId(retrying).nextAttemptAt()).isEqualTo(seoul(NOV_20, 22, 30));
		assertHeldUntil(othersHeld, seoul(NOV_20, 23, 0));
	}

	@Test
	@DisplayName("S28: 방해 금지에 걸린 두 번째 알림은 그 전에 두 번째 알림을 끄면 가지 않는다. 첫 알림은 그대로 간다")
	void turningSecondReminderOffDropsTheHeldOne() {
		Member alice = member("s28-off-second");
		settings.secondReminder(alice.userId(), 60);
		settings.quietHours(alice.userId(), "22:30", "23:30");
		reminderAt22(alice);
		dispatcher.run();
		clock.setInstant(seoul(NOV_20, 23, 0));
		secondGenerator.remindStudy(alice.studyId());
		Member bob = member("s28-off-first-held");
		settings.secondReminder(bob.userId(), 60);
		settings.quietHours(bob.userId(), "21:00", "23:30");
		firstGenerator.remindStudy(bob.studyId());
		dispatcher.run();

		save(alice.userId(), null, "22:30", "23:30");
		save(bob.userId(), null, "21:00", "23:30");
		dispatchAt(seoul(NOV_20, 23, 30));

		assertThat(notifications.ofStudy(alice.studyId(), "REMINDER")).extracting(NotificationRow::status)
			.containsExactly("SENT", "SKIPPED");
		assertThat(WebPushStub.requestsTo(alice.endpoint())).as("첫 알림만").hasSize(1);
		assertThat(notifications.ofStudy(bob.studyId(), "REMINDER")).extracting(NotificationRow::status)
			.containsExactly("SENT");
	}

	@Test
	@DisplayName("S28: 방해 금지에 걸린 동안 두 번째 알림을 껐다가 다시 켜면 그대로 간다")
	void secondReminderTurnedBackOnIsSent() {
		Member member = member("s28-off-on-second");
		settings.secondReminder(member.userId(), 60);
		settings.quietHours(member.userId(), "22:30", "23:30");
		reminderAt22(member);
		dispatcher.run();
		clock.setInstant(seoul(NOV_20, 23, 0));
		secondGenerator.remindStudy(member.studyId());
		dispatcher.run();

		save(member.userId(), null, "22:30", "23:30");
		dispatcher.run();
		save(member.userId(), 60, "22:30", "23:30");
		dispatcher.run();
		assertThat(WebPushStub.requestsTo(member.endpoint())).as("첫 알림").hasSize(1);
		dispatchAt(seoul(NOV_20, 23, 30));

		assertThat(WebPushStub.requestsTo(member.endpoint())).hasSize(2);
	}

	@Test
	@DisplayName("S28: 설정을 바꾸는 중에 보낼 차례가 되면 저장이 끝나기를 기다렸다가 새 값으로 정한다 (옛 값으로 밀려 남지 않게)")
	void dispatcherWaitsForASaveInProgress() throws Exception {
		Member member = member("s28-race");
		settings.quietHours(member.userId(), "21:00", "07:00");
		long id = reminderAt22(member);

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<Integer> run = new TransactionTemplate(transactionManager).execute(status -> {
				jdbc.sql("""
						update studybot.notification_settings set quiet_start = null, quiet_end = null
						where user_id = :userId
						""").param("userId", member.userId()).update();
				Future<Integer> dispatch = executor.submit(dispatcher::run);
				await().atMost(Duration.ofSeconds(10))
					.until(() -> new LockWaiters(jdbc).on("notification_settings") == 1);
				return dispatch;
			});
			run.get(30, TimeUnit.SECONDS);
		}

		assertThat(notifications.byId(id).status()).isEqualTo("SENT");
		assertThat(WebPushStub.requestsTo(member.endpoint())).hasSize(1);
	}

	@Test
	@DisplayName("S28: 설정을 기다리는 사이 잠금이 만료돼 다른 발송기가 가져간 알림은 미루지도 보내지도 않는다 (소유 표시)")
	void notificationTakenByAnotherDispatcherIsLeftAlone() throws Exception {
		Member member = member("s28-lost");
		settings.quietHours(member.userId(), "21:00", "07:00");
		long id = reminderAt22(member);
		Instant othersToken = seoul(NOV_20, 22, 30);

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<Integer> run = new TransactionTemplate(transactionManager).execute(status -> {
				jdbc.sql("select user_id from studybot.notification_settings where user_id = :userId for update")
					.param("userId", member.userId())
					.query(Long.class)
					.single();
				Future<Integer> dispatch = executor.submit(dispatcher::run);
				await().atMost(Duration.ofSeconds(10))
					.until(() -> new LockWaiters(jdbc).on("notification_settings") == 1);
				jdbc.sql("update studybot.notifications set locked_until = :token where id = :id")
					.param("token", Timestamp.from(othersToken))
					.param("id", id)
					.update();
				return dispatch;
			});
			run.get(30, TimeUnit.SECONDS);
		}

		assertThat(notifications.byId(id).status()).isEqualTo("SENDING");
		assertThat(notifications.byId(id).lockedUntil()).isEqualTo(othersToken);
		assertThat(settings.heldUntil(id)).isNull();
		assertThat(WebPushStub.requestsTo(member.endpoint())).isEmpty();
	}

	// --- 저장을 기다리는 사이 시각이 지날 때 (CodeRabbit #142) ---

	/** {@code from}에 보낼 차례가 됐는데 설정을 저장하는 중이라 기다리고, 저장이 {@code to}에 이 방해 금지로 끝난다. */
	private void dispatchWaitingForASave(Member member, Instant from, Instant to, @Nullable String start,
			@Nullable String end) throws Exception {
		clock.setInstant(from);
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<Integer> run = new TransactionTemplate(transactionManager).execute(status -> {
				jdbc.sql("""
						update studybot.notification_settings
						set quiet_start = cast(:start as time), quiet_end = cast(:end as time)
						where user_id = :userId
						""").param("start", start).param("end", end).param("userId", member.userId()).update();
				Future<Integer> dispatch = executor.submit(dispatcher::run);
				await().atMost(Duration.ofSeconds(10))
					.until(() -> new LockWaiters(jdbc).on("notification_settings") == 1);
				clock.setInstant(to);
				return dispatch;
			});
			run.get(30, TimeUnit.SECONDS);
		}
	}

	@Test
	@DisplayName("S28: 저장을 기다리는 사이 방해 금지가 시작되면 미룬다 (기다리기 전 시각으로 정하지 않음)")
	void quietHoursStartingDuringTheWaitHoldTheNotification() throws Exception {
		Member member = member("s28-wait-start");
		settings.quietHours(member.userId(), "01:00", "07:00");
		long id = reminderAt22(member);

		dispatchWaitingForASave(member, seoul(NOV_20, 22, 29), seoul(NOV_20, 22, 30), "22:30", "23:30");

		assertHeldUntil(id, seoul(NOV_20, 23, 30));
		assertThat(WebPushStub.requestsTo(member.endpoint())).isEmpty();
	}

	@Test
	@DisplayName("S28: 저장을 기다리는 사이 만료된 알림은 EXPIRED이고 보내지 않는다")
	void notificationExpiringDuringTheWaitIsNotSent() throws Exception {
		Member member = member("s28-wait-expire");
		settings.quietHours(member.userId(), "01:00", "07:00");
		long id = reminderAt22(member);

		dispatchWaitingForASave(member, seoul(NOV_20, 23, 59), seoul(NOV_21, 0, 0), null, null);

		assertThat(notifications.byId(id).status()).isEqualTo("EXPIRED");
		assertThat(WebPushStub.requestsTo(member.endpoint())).isEmpty();
	}

	@Test
	@DisplayName("S28: 저장을 기다리는 사이 발송 중 잠금이 만료되면 보내지 않고 남겨 둔다 (다른 발송기가 가져갈 수 있음)")
	void lockExpiringDuringTheWaitLeavesTheNotification() throws Exception {
		Member member = member("s28-wait-lock");
		settings.quietHours(member.userId(), "01:00", "07:00");
		long id = reminderAt22(member);

		dispatchWaitingForASave(member, seoul(NOV_20, 22, 10), seoul(NOV_20, 22, 12), null, null);

		assertThat(notifications.byId(id).status()).isEqualTo("SENDING");
		assertThat(WebPushStub.requestsTo(member.endpoint())).isEmpty();
	}

	@Test
	@DisplayName("S28: 저장을 기다리다 두 번째 알림 시각이 지나서야 나간 첫 알림은 두 번째를 대신한다 (보낸 시각을 기다린 뒤로 남김)")
	void firstReminderSentAfterTheWaitCoversTheSecond() throws Exception {
		Member member = member("s28-wait-second");
		settings.quietHours(member.userId(), "01:00", "07:00");
		settings.secondReminder(member.userId(), 60);
		long id = reminderAt22(member);

		dispatchWaitingForASave(member, seoul(NOV_20, 22, 59), seoul(NOV_20, 23, 0), null, null);
		secondGenerator.remindStudy(member.studyId());

		assertThat(notifications.byId(id).status()).isEqualTo("SENT");
		assertThat(notifications.byId(id).sentAt()).isEqualTo(seoul(NOV_20, 23, 0));
		assertThat(notifications.ofStudy(member.studyId(), "REMINDER")).as("첫 알림 하나").hasSize(1);
	}

}
