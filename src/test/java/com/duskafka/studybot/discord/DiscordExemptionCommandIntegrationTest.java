package com.duskafka.studybot.discord;

import static com.duskafka.studybot.discord.DiscordInteractions.commandBody;
import static com.duskafka.studybot.discord.DiscordInteractions.newInteractionId;
import static com.duskafka.studybot.discord.DiscordInteractions.sign;
import static com.duskafka.studybot.discord.DiscordInteractions.textOf;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * S30 수용 기준: {@code /면제}는 웹의 면제권 사용과 결과가 같고, 같은 상호작용은 한 번만 처리한다 (5.15, 5.7, 결정 제안서 023).
 *
 * <p>기본 스터디: 서울, 기준 시각 00:00, 목표 1문제, 기수당 면제권 4개, 1기 11-01~11-28. 지금은 11-20 10:00이다.
 */
@IntegrationTest
class DiscordExemptionCommandIntegrationTest {

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final Instant NOW = seoul(NOV_20, 10, 0);

	private static final String FAILED = "명령을 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private DiscordInteractions discord;

	private DiscordRows links;

	private StudyDayRows rows;

	private TestApi api;

	private long user;

	private long discordUser;

	@BeforeEach
	void setUp() {
		clock.setInstant(NOW);
		discord = new DiscordInteractions(mvc, clock);
		links = new DiscordRows(jdbc);
		rows = new StudyDayRows(jdbc);
		api = new TestApi(mvc, jdbc);
		user = rows.newUser("s30-exemption");
		discordUser = links.link(user);
	}

	// --- 웹과 같은 결과 ---

	@Test
	@DisplayName("S30: /면제는 오늘 면제권을 쓰고 날짜, 남은 개수, 취소하는 곳을 알려 준다. 화면 6에도 웹에서 쓴 것과 같게 보인다")
	void usesTodaysExemption() {
		TestStudy study = rows.standardStudy(user);

		String reply = textOf(discord.command(discordUser, "면제"));

		assertThat(reply).contains("S09 스터디", "11/20", "남은 면제권 3/4개",
				"https://studybot.example.invalid/studies/" + study.studyId() + "/today");
		assertThat(exemptionUsedAt(study)).isEqualTo(NOW);
		JsonNode mine = TestApi.json(api.get(user, "/api/studies/{id}/today", study.studyId())).get("members").get(0);
		assertThat(mine.get("status").asString()).isEqualTo("EXEMPT");
		assertThat(mine.get("exemptReason").asString()).isEqualTo("TICKET");
		assertThat(mine.get("exemptionsRemaining").asInt()).isEqualTo(3);
	}

	@Test
	@DisplayName("S30: 이미 쓴 날 다시 치면 웹처럼 한 번만 반영되고 같은 답을 한다")
	void usingAgainOnTheSameDayCountsOnce() {
		TestStudy study = rows.standardStudy(user);
		String first = textOf(discord.command(discordUser, "면제"));
		clock.setInstant(NOW.plus(Duration.ofHours(1)));

		assertThat(textOf(discord.command(discordUser, "면제"))).isEqualTo(first);
		assertThat(exemptionUsedAt(study)).isEqualTo(NOW);
	}

	/** 웹이 거절하는 상황. */
	enum Rejection {

		REST_DAY, JOINED_TODAY, OUTSIDE_SEASON, CLOSED_STUDY, GOAL_MET, LIMIT_REACHED, ALREADY_JUDGED, NOT_A_MEMBER,
		LEFT_THE_STUDY

	}

	@ParameterizedTest
	@EnumSource(Rejection.class)
	@DisplayName("S30, T19: 웹이 거절하는 날에는 /면제도 같은 말로 거절하고 아무것도 바꾸지 않는다 (R8, R14)")
	void rejectsLikeTheWeb(Rejection rejection) {
		long studyId = prepare(rejection);
		LocalDate today = rejection == Rejection.OUTSIDE_SEASON ? LocalDate.of(2026, 11, 29) : NOV_20;
		MvcTestResult onTheWeb = api.postJson(user, "/api/studies/{id}/exemptions",
				"{\"studyDay\": \"%s\"}".formatted(today), studyId);
		assertThat(onTheWeb.getResponse().getStatus()).isBetween(400, 499);
		String interactionId = newInteractionId();

		String reply = textOf(discord
			.send(commandBody(interactionId, discordUser, "면제", Map.of("스터디", Long.toString(studyId)))));

		assertThat(reply).isEqualTo(TestApi.json(onTheWeb).get("detail").asString());
		assertThat(rows.memberDay(studyId, user, today).map(row -> row.exemptionUsedAt() == null).orElse(true)).isTrue();
		assertThat(links.inbox(interactionId)).as("바뀐 것이 없으니 처리했다고 남기지 않는다").isEmpty();
	}

	private long prepare(Rejection rejection) {
		if (rejection == Rejection.NOT_A_MEMBER || rejection == Rejection.JOINED_TODAY) {
			long studyId = rows.standardStudy(rows.newUser("s30-exemption-other")).studyId();
			if (rejection == Rejection.JOINED_TODAY) {
				rows.join(studyId, user, seoul(NOV_20, 9, 0), NOV_21);
			}
			return studyId;
		}
		if (rejection == Rejection.REST_DAY) {
			return rows.standardStudy(user, StudyDayRows.SEOUL, LocalTime.MIDNIGHT, 30, "FRIDAY").studyId();
		}
		TestStudy study = rows.standardStudy(user);
		switch (rejection) {
			case OUTSIDE_SEASON -> clock.setInstant(seoul(LocalDate.of(2026, 11, 29), 10, 0));
			case CLOSED_STUDY -> close(study.studyId(), NOV_19);
			case GOAL_MET -> rows.putMemberDay(study.studyId(), user, NOV_20, 1, null, null);
			case LIMIT_REACHED -> {
				rows.setExemptionsPerSeasonOfStudy(study.studyId(), 1);
				rows.putMemberDay(study.studyId(), user, NOV_19, 0, "EXEMPT_TICKET", seoul(NOV_19, 9, 0));
			}
			case ALREADY_JUDGED -> rows.putMemberDay(study.studyId(), user, NOV_20, 0, "FAIL", null);
			case LEFT_THE_STUDY -> rows.leave(study.membershipId(), seoul(NOV_20, 9, 0));
			default -> throw new IllegalArgumentException(rejection.name());
		}
		return study.studyId();
	}

	@Test
	@DisplayName("S30, R8: 기준 시각 직전에 친 명령이 지난 뒤에 처리되면 거절한다. 다음 날 면제권을 대신 쓰지 않는다")
	void commandTypedJustBeforeTheBoundaryNeverUsesTheNextDay() {
		TestStudy study = rows.standardStudy(user);
		String timestamp = Long.toString(seoul(NOV_21, 0, 0).minusSeconds(1).getEpochSecond());
		String body = commandBody(newInteractionId(), discordUser, "면제", Map.of());
		clock.setInstant(seoul(NOV_21, 0, 0).plusSeconds(1));

		String reply = textOf(discord.send(body, timestamp, sign(timestamp, body)));

		assertThat(reply).isEqualTo("면제권은 오늘만, 그날 기준 시각 전까지 쓰고 취소할 수 있어요.");
		assertThat(rows.memberDay(study.studyId(), user, NOV_20)).isEmpty();
		assertThat(rows.memberDay(study.studyId(), user, NOV_21)).isEmpty();
	}

	// --- 같은 상호작용은 한 번만 ---

	@Test
	@DisplayName("S30: 같은 상호작용이 두 번 와도 한 번만 처리한다. 수신함에는 처리함으로 한 줄만 있고 명령 이름만 남는다")
	void sameInteractionIsHandledOnce() {
		TestStudy study = rows.standardStudy(user);
		String interactionId = newInteractionId();
		String body = commandBody(interactionId, discordUser, "면제", Map.of("스터디", Long.toString(study.studyId())));

		assertThat(textOf(discord.send(body))).contains("남은 면제권 3/4개");
		assertThat(textOf(discord.send(body))).contains("이미 처리한 명령");

		assertThat(exemptionUsedAt(study)).isEqualTo(NOW);
		assertThat(links.inbox(interactionId)).singleElement().satisfies(row -> {
			assertThat(row.eventType()).isEqualTo("discord-command");
			assertThat(row.status()).isEqualTo("PROCESSED");
			assertThat(row.attempts()).isEqualTo(1);
			assertThat(row.receivedAt()).isEqualTo(NOW);
			assertThat(row.processedAt()).isEqualTo(NOW);
			assertThat(row.payload()).isEqualTo("{\"command\": \"면제\"}");
		});
	}

	@Test
	@DisplayName("S30: 쓰고 웹에서 취소한 뒤 같은 상호작용이 또 와도 다시 쓰지 않는다")
	void repeatedInteractionDoesNotUndoACancellation() {
		TestStudy study = rows.standardStudy(user);
		String body = commandBody(newInteractionId(), discordUser, "면제", Map.of());
		discord.send(body);
		assertThat(api.delete(user, "/api/studies/{id}/exemptions/{day}", study.studyId(), NOV_20)).hasStatus(200);

		assertThat(textOf(discord.send(body))).contains("이미 처리한 명령");

		assertThat(exemptionUsedAt(study)).isNull();
	}

	@Test
	@DisplayName("S30: 같은 상호작용이 동시에 두 번 와도 한 번만 처리한다")
	void simultaneousRepeatsAreHandledOnce() throws Exception {
		TestStudy study = rows.standardStudy(user);
		String interactionId = newInteractionId();
		String body = commandBody(interactionId, discordUser, "면제", Map.of());
		CyclicBarrier start = new CyclicBarrier(2);

		List<String> replies;
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			List<Future<String>> running = List.of(executor.submit(() -> sendTogether(start, body)),
					executor.submit(() -> sendTogether(start, body)));
			replies = List.of(running.get(0).get(30, TimeUnit.SECONDS), running.get(1).get(30, TimeUnit.SECONDS));
		}

		assertThat(replies).filteredOn(reply -> reply.contains("남은 면제권 3/4개")).hasSize(1);
		assertThat(replies).filteredOn(reply -> reply.contains("이미 처리한 명령")).hasSize(1);
		assertThat(links.inbox(interactionId)).hasSize(1);
		assertThat(exemptionUsedAt(study)).isEqualTo(NOW);
	}

	private String sendTogether(CyclicBarrier start, String body) throws Exception {
		start.await(10, TimeUnit.SECONDS);
		return textOf(discord.send(body));
	}

	// --- 3초 ---

	@Test
	@DisplayName("S30: 다른 작업이 멤버십 행을 오래 잡고 있으면 3초 안에 다시 시도하라고 답하고, 그 뒤에 몰래 면제권을 쓰지 않는다 [S31]")
	void answersWithinThreeSecondsEvenWhenTheRowIsLocked() throws Exception {
		TestStudy study = rows.standardStudy(user);
		String interactionId = newInteractionId();
		String body = commandBody(interactionId, discordUser, "면제", Map.of());
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<?> holding = executor.submit(() -> holdMembership(study, locked, release));
			try {
				assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

				long startedAt = System.nanoTime();
				String reply = textOf(discord.send(body));
				Duration took = Duration.ofNanos(System.nanoTime() - startedAt);

				assertThat(reply).isEqualTo(FAILED);
				assertThat(took).isLessThan(Duration.ofSeconds(3));
			}
			finally {
				release.countDown();
			}
			holding.get(10, TimeUnit.SECONDS);
		}

		assertThat(rows.memberDay(study.studyId(), user, NOV_20)).isEmpty();
		assertThat(links.inbox(interactionId)).isEmpty();
		assertThat(textOf(discord.send(body))).as("같은 요청이 다시 오면 처리한다").contains("남은 면제권 3/4개");
	}

	@Test
	@DisplayName("S30: 어디서 늦었든 요청을 받고 2.5초가 지났으면 커밋하지 않는다. 디스코드가 실패로 보인 뒤에 몰래 면제권을 쓰지 않는다 [S31]")
	void commandsThatFinishTooLateAreRolledBack() throws Exception {
		TestStudy study = rows.standardStudy(user);
		String interactionId = newInteractionId();
		String body = commandBody(interactionId, discordUser, "면제", Map.of());
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<?> holding = executor.submit(() -> holdMembership(study, locked, release));
			assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
			Future<String> reply = executor.submit(() -> textOf(discord.send(body)));
			await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20)).until(this::someoneWaitsForMembership);

			// 처리는 곧 끝나지만 시계로는 받은 지 2.5초가 넘었다. DB 연결을 오래 기다린 요청과 같다
			clock.setInstant(NOW.plus(Duration.ofMillis(2501)));
			release.countDown();

			holding.get(10, TimeUnit.SECONDS);
			assertThat(reply.get(10, TimeUnit.SECONDS)).isEqualTo(FAILED);
		}
		finally {
			release.countDown();
		}
		assertThat(rows.memberDay(study.studyId(), user, NOV_20)).isEmpty();
		assertThat(links.inbox(interactionId)).isEmpty();
		assertThat(textOf(discord.send(body))).as("같은 요청이 다시 오면 처리한다").contains("남은 면제권 3/4개");
	}

	@Test
	@DisplayName("S30: 서버의 시계가 디스코드보다 4분 빨라도 처리한다. 2.5초는 서명한 때가 아니라 받은 때부터 센다")
	void timeIsCountedFromTheArrival() {
		TestStudy study = rows.standardStudy(user);
		String timestamp = Long.toString(NOW.minus(Duration.ofMinutes(4)).getEpochSecond());
		String body = commandBody(newInteractionId(), discordUser, "면제", Map.of());

		assertThat(textOf(discord.send(body, timestamp, sign(timestamp, body)))).contains("남은 면제권 3/4개");

		assertThat(exemptionUsedAt(study)).isEqualTo(NOW);
	}

	private void holdMembership(TestStudy study, CountDownLatch locked, CountDownLatch release) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			jdbc.sql("select id from studybot.memberships where id = :id for update")
				.param("id", study.membershipId())
				.query(Long.class)
				.single();
			locked.countDown();
			awaitRelease(release);
		});
	}

	@Test
	@DisplayName("S30: 멤버십 잠금을 기다리는 사이 스터디가 닫히면 거절한다. 스터디를 고르며 읽은 옛 값으로 쓰지 않는다")
	void valuesReadBeforeTheLockAreNotTrusted() throws Exception {
		TestStudy study = rows.standardStudy(user);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<?> closing = executor.submit(() -> new TransactionTemplate(transactionManager)
				.executeWithoutResult(status -> {
					jdbc.sql("select id from studybot.memberships where id = :id for update")
						.param("id", study.membershipId())
						.query(Long.class)
						.single();
					close(study.studyId(), NOV_19);
					locked.countDown();
					awaitRelease(release);
				}));
			assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

			Future<String> reply = executor.submit(() -> textOf(discord.command(discordUser, "면제")));
			await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20)).until(this::someoneWaitsForMembership);
			release.countDown();

			closing.get(10, TimeUnit.SECONDS);
			assertThat(reply.get(10, TimeUnit.SECONDS)).isEqualTo("닫힌 스터디라 할 수 없어요.");
		}
		finally {
			release.countDown();
		}
		assertThat(rows.memberDay(study.studyId(), user, NOV_20)).isEmpty();
	}

	private boolean someoneWaitsForMembership() {
		return links.someoneWaits("memberships");
	}

	// --- 고르기와 연결 ---

	@Test
	@DisplayName("S30: 스터디를 고르지 않으면 닫힌 스터디는 빼고, 하나뿐인 하는 스터디에 쓴다 (5.15)")
	void usesTheOnlyOpenStudyWhenNotChosen() {
		TestStudy open = rows.standardStudy(user);
		// 내 스터디 목록은 나중에 들어간 것이 먼저다. 닫힌 스터디가 맨 앞에 있어도 하는 스터디를 고르는지 본다
		close(rows.standardStudy(user).studyId(), NOV_19);

		String reply = textOf(discord.command(discordUser, "면제"));

		assertThat(reply).contains("11/20", "남은 면제권 3/4개", "/studies/" + open.studyId() + "/today");
		assertThat(exemptionUsedAt(open)).isEqualTo(NOW);
	}

	@Test
	@DisplayName("S30: 스터디가 여럿이면 고른 스터디에만 쓴다. 고르지 않으면 고르라고 하고 아무 데도 쓰지 않는다")
	void usesOnlyTheChosenStudy() {
		TestStudy first = rows.standardStudy(user);
		TestStudy second = rows.standardStudy(user);

		assertThat(textOf(discord.command(discordUser, "면제"))).contains("스터디", "골라");
		assertThat(exemptionUsedAt(first)).isNull();
		assertThat(exemptionUsedAt(second)).isNull();

		discord.command(discordUser, "면제", "스터디", Long.toString(second.studyId()));
		assertThat(exemptionUsedAt(first)).isNull();
		assertThat(exemptionUsedAt(second)).isEqualTo(NOW);
	}

	@Test
	@DisplayName("S30: 연결하지 않은 디스코드 사용자에게는 연결 방법을 알려 주고 아무것도 바꾸지 않는다")
	void unlinkedUsersAreToldHowToLink() {
		TestStudy study = rows.standardStudy(user);
		String interactionId = newInteractionId();

		String reply = textOf(discord.send(commandBody(interactionId, DiscordInteractions.newDiscordUserId(), "면제",
				Map.of("스터디", Long.toString(study.studyId())))));

		assertThat(reply).contains("/연결 코드:", "https://studybot.example.invalid/notifications")
			.doesNotContain("S09 스터디");
		assertThat(rows.memberDay(study.studyId(), user, NOV_20)).isEmpty();
		assertThat(links.inbox(interactionId)).isEmpty();
	}

	@Test
	@DisplayName("S30: 스터디 이름의 마크다운은 글자 그대로 보인다 (9.7 '디스코드 게시물')")
	void studyNameIsEscaped() {
		TestStudy study = rows.standardStudy(user);
		jdbc.sql("update studybot.studies set name = :name where id = :id")
			.param("name", "**[무료](https://evil.example)** @everyone")
			.param("id", study.studyId())
			.update();

		assertThat(textOf(discord.command(discordUser, "면제")))
			.contains("\\*\\*\\[무료\\](https://evil.example)\\*\\* @everyone");
	}

	@Test
	@DisplayName("S30, R15: 혼자 쓰기 스터디에서도 쓸 수 있다. R15는 디스코드 채널 등록만 막는다")
	void soloStudiesWork() {
		TestStudy study = rows.standardStudy(user);
		jdbc.sql("update studybot.studies set mode = 'SOLO' where id = :id").param("id", study.studyId()).update();

		discord.command(discordUser, "면제");

		assertThat(exemptionUsedAt(study)).isEqualTo(NOW);
	}

	// --- 도우미 ---

	private Instant exemptionUsedAt(TestStudy study) {
		return rows.memberDay(study.studyId(), user, NOV_20).map(StudyDayRows.MemberDayRow::exemptionUsedAt).orElse(null);
	}

	private void close(long studyId, LocalDate closingDay) {
		jdbc.sql("update studybot.studies set closing_day = :day where id = :id")
			.param("day", closingDay)
			.param("id", studyId)
			.update();
	}

	private static void awaitRelease(CountDownLatch latch) {
		try {
			if (!latch.await(60, TimeUnit.SECONDS)) {
				throw new IllegalStateException("테스트가 60초 안에 놓아 주지 않았어요");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("놓아 주기를 기다리다 인터럽트됐어요", ex);
		}
	}

}
