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
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import com.duskafka.studybot.notification.season.SeasonQuestionGenerator;
import com.duskafka.studybot.notification.season.SeasonQuestionSchedule;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 이어가기 질문의 생성과 발송 직전 재확인 (S27 만들 것 1, R13 '이어가기 확인', 5.13, 5.8).
 *
 * <p>기본 스터디: 서울, 기준 시각 00:00, 알림 오프셋 120분, 1기 11-01~11-28, 방장과 멤버 두 명. 끝나기 7일 전 날은 11-21이고 그날의 마감 전 알림 시각은
 * 22:00이다. 응답 기한은 11-29 00:00이다. 테스트는 스터디 하나씩 {@link SeasonQuestionGenerator#askStudy}로 돌린다 (공유 DB의 다른 스터디를 건드리지
 * 않음).
 */
@IntegrationTest
class SeasonQuestionIntegrationTest {

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final LocalDate NOV_29 = LocalDate.of(2026, 11, 29);

	/** 질문이 열리는 시각. */
	private static final Instant ASK_AT = seoul(NOV_21, 22, 0);

	/** 응답 기한. */
	private static final Instant CLOSES_AT = seoul(NOV_29, 0, 0);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private SeasonQuestionGenerator generator;

	@Autowired
	private SeasonQuestionSchedule schedule;

	@Autowired
	private NotificationDispatcher dispatcher;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private NotificationRows notifications;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		notifications = new NotificationRows(jdbc);
		api = new TestApi(mvc, jdbc);
		notifications.expireLeftovers();
	}

	/** 방장 하나와 멤버 둘이 있는 그룹 스터디. */
	private record Asked(long studyId, long ownerId, long aliceId, long aliceMembership, long bobId, long bobMembership) {
	}

	private Asked study(String prefix) {
		return study(prefix, NOV_1, NOV_28);
	}

	private Asked study(String prefix, LocalDate startDay, LocalDate endDay) {
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, startDay, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, startDay, endDay);
		long owner = rows.newUser(prefix + "-owner");
		long alice = rows.newUser(prefix + "-alice");
		long bob = rows.newUser(prefix + "-bob");
		notifications.setOwner(studyId, owner);
		rows.joinAsOwner(studyId, owner, startDay);
		Instant joinedAt = seoul(startDay.minusDays(1), 9, 0);
		return new Asked(studyId, owner, alice, rows.join(studyId, alice, joinedAt, startDay), bob,
				rows.join(studyId, bob, joinedAt, startDay));
	}

	private void askAt(Asked study, Instant at) {
		clock.setInstant(at);
		generator.askStudy(study.studyId());
	}

	private List<Long> askedUsers(long studyId) {
		return notifications.ofStudy(studyId, "SEASON_CONTINUE").stream().map(NotificationRow::userId).toList();
	}

	// --- 생성 ---

	@Test
	@DisplayName("S27: 끝나기 7일 전 날의 마감 전 알림 시각에 방장이 아닌 멤버마다 웹 푸시 하나를 만든다. 두 번 돌려도, 다음 날 다시 돌려도 하나다")
	void asksEachMemberOncePerSeason() {
		Asked study = study("s27-ask");

		askAt(study, ASK_AT.minusSeconds(1));
		assertThat(askedUsers(study.studyId())).as("아직 이르다").isEmpty();

		askAt(study, ASK_AT);
		askAt(study, ASK_AT);
		askAt(study, ASK_AT.plus(Duration.ofDays(1)));
		askAt(study, CLOSES_AT.minusSeconds(1));

		assertThat(askedUsers(study.studyId())).as("방장에게는 묻지 않는다").containsExactly(study.aliceId(), study.bobId());
		NotificationRow row = notifications.ofStudy(study.studyId(), "SEASON_CONTINUE").getFirst();
		assertThat(row.channel()).isEqualTo("WEB_PUSH");
		assertThat(row.status()).isEqualTo("PENDING");
		assertThat(row.studyDay()).as("기수의 마지막 날").isEqualTo(NOV_28);
		assertThat(row.dedupeKey()).isEqualTo("SEASON_CONTINUE:" + study.studyId() + ":1:" + study.aliceId());
		assertThat(row.expiresAt()).as("응답 기한").isEqualTo(CLOSES_AT);
		assertThat(row.createdAt()).isEqualTo(ASK_AT);
	}

	@Test
	@DisplayName("S27: 질문의 payload에는 스터디 이름과 끝나는 날만 있고 사람 이름이 없다. 누르면 화면 14를 연다 (5.8)")
	void payloadHasNoNames() {
		Asked study = study("s27-ask-payload");
		notifications.setStudyName(study.studyId(), "아침 코테");

		askAt(study, ASK_AT);

		NotificationRow row = notifications.ofStudy(study.studyId(), "SEASON_CONTINUE").getFirst();
		JsonNode payload = JSON.readTree(row.payload());
		assertThat(payload.path("type").asString()).isEqualTo("SEASON_CONTINUE");
		assertThat(payload.path("title").asString()).isEqualTo("아침 코테");
		assertThat(payload.path("body").asString()).contains("11월 28일").contains("이어가");
		assertThat(payload.path("url").asString()).isEqualTo("/studies/" + study.studyId() + "/season");
		assertThat(row.payload()).doesNotContain(notifications.loginOf(study.ownerId()), notifications.loginOf(study.aliceId()),
				notifications.loginOf(study.bobId()));
	}

	@Test
	@DisplayName("S27: 혼자 쓰기 스터디에는 묻지 않는다 (R13)")
	void soloStudyIsNotAsked() {
		Asked study = study("s27-ask-solo");
		jdbc.sql("delete from studybot.memberships where study_id = :id and role = 'MEMBER'")
			.param("id", study.studyId())
			.update();
		notifications.setStudyMode(study.studyId(), "SOLO");

		askAt(study, ASK_AT);

		assertThat(notifications.ofStudy(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S27: 다음 기수가 없는 스터디(닫기 예약, 닫힘)에는 묻지 않는다. 예약을 취소하면 그때 묻는다 (R13, R14)")
	void studyWithoutNextSeasonIsNotAsked() {
		Asked closing = study("s27-ask-closing");
		clock.setInstant(ASK_AT.minus(Duration.ofHours(1)));
		assertThat(api.postJson(closing.ownerId(), "/api/studies/{id}/closing", "{}", closing.studyId()))
			.hasStatus(HttpStatus.OK);
		Asked closed = study("s27-ask-closed");
		jdbc.sql("update studybot.studies set status = 'CLOSED' where id = :id").param("id", closed.studyId()).update();

		askAt(closing, ASK_AT);
		askAt(closed, ASK_AT);

		assertThat(askedUsers(closing.studyId())).isEmpty();
		assertThat(askedUsers(closed.studyId())).isEmpty();

		assertThat(api.delete(closing.ownerId(), "/api/studies/{id}/closing", closing.studyId())).hasStatus(HttpStatus.OK);
		askAt(closing, ASK_AT.plusSeconds(60));

		assertThat(askedUsers(closing.studyId())).containsExactly(closing.aliceId(), closing.bobId());
	}

	@Test
	@DisplayName("S27: 기수가 7일이나 8일이면 끝나기 7일 전 날이 기수 전이거나 첫날이라, 첫날의 마감 전 알림 시각에 묻는다 (R1, 사람이 정함 2026-12-24)")
	void shortSeasonAsksOnTheFirstDay() {
		Asked sevenDays = study("s27-ask-short7", NOV_1, NOV_1.plusDays(6));
		Asked eightDays = study("s27-ask-short8", NOV_1, NOV_1.plusDays(7));
		Instant firstDay = seoul(NOV_1, 22, 0);

		for (Asked study : List.of(sevenDays, eightDays)) {
			askAt(study, firstDay.minusSeconds(1));
			assertThat(askedUsers(study.studyId())).isEmpty();
			askAt(study, firstDay);
			assertThat(askedUsers(study.studyId())).hasSize(2);
		}
	}

	@Test
	@DisplayName("S27: 서버가 며칠 꺼져 있었어도 마지막 날이 끝나기 전이면 켜질 때 묻고, 끝났으면 묻지 않는다 (5.8 '늦게 깨어나도 의미 있게')")
	void lateServerStillAsksBeforeTheDeadline() {
		Asked late = study("s27-ask-late");
		Asked tooLate = study("s27-ask-too-late");

		askAt(late, seoul(NOV_28, 9, 0));
		askAt(tooLate, CLOSES_AT);

		assertThat(askedUsers(late.studyId())).containsExactly(late.aliceId(), late.bobId());
		assertThat(askedUsers(tooLate.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S27: 질문이 열린 뒤 가입한 멤버와 이미 답한 멤버와 나간 멤버에게는 보내지 않는다")
	void skipsLateJoinersAnsweredAndFormerMembers() {
		Asked study = study("s27-ask-skip");
		long carol = rows.newUser("s27-ask-skip-carol");
		rows.leave(study.bobMembership(), seoul(NOV_21, 12, 0));
		clock.setInstant(ASK_AT);
		assertThat(answer(study, study.aliceId(), "CONTINUE")).isEqualTo(200);
		rows.join(study.studyId(), carol, ASK_AT.plusSeconds(1), NOV_21.plusDays(1));

		askAt(study, ASK_AT.plus(Duration.ofMinutes(5)));

		assertThat(askedUsers(study.studyId())).isEmpty();
		assertThat(answer(study, carol, "STOP")).as("푸시는 없어도 화면에서는 답할 수 있다").isEqualTo(200);
	}

	@Test
	@DisplayName("S27: 질문이 열린 뒤 방장을 위임하면 멤버가 된 옛 방장에게 묻는다")
	void formerOwnerIsAskedAfterDelegation() {
		Asked study = study("s27-ask-delegate");
		askAt(study, ASK_AT);
		assertThat(api.patchJson(study.ownerId(), "/api/studies/{id}", "{\"ownerUserId\": " + study.aliceId() + "}",
				study.studyId()))
			.hasStatus(HttpStatus.OK);

		askAt(study, ASK_AT.plusSeconds(60));

		assertThat(askedUsers(study.studyId())).containsExactly(study.aliceId(), study.bobId(), study.ownerId());
	}

	// --- 겹쳐 돌 때 ---

	@Test
	@DisplayName("S27: 질문 작업 둘이 겹쳐 돌아도 멤버마다 하나다 (dedupe_key)")
	void overlappingRunsAskOnce() throws Exception {
		Asked study = study("s27-ask-overlap");
		clock.setInstant(ASK_AT);

		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			List<Future<Integer>> runs = new TransactionTemplate(transactionManager).execute(status -> {
				// 두 번째 멤버의 행을 잡아, 둘 다 넣는 도중에 서로 기다리게 한다
				holdUser(study.bobId());
				Future<Integer> first = executor.submit(() -> generator.askStudy(study.studyId()));
				awaitWaiters(1);
				Future<Integer> second = executor.submit(() -> generator.askStudy(study.studyId()));
				awaitWaiters(2);
				return List.of(first, second);
			});
			assertThat(runs.get(0).get(30, TimeUnit.SECONDS)).isEqualTo(2);
			assertThat(runs.get(1).get(30, TimeUnit.SECONDS)).isZero();
		}

		assertThat(askedUsers(study.studyId())).containsExactly(study.aliceId(), study.bobId());
	}

	@Test
	@DisplayName("S27: 질문 작업이 도는 동안 다른 서버의 실행은 바로 끝난다 (ShedLock)")
	void secondServerIsSkippedByTheLock() throws Exception {
		// 다른 테스트가 남긴 스터디(2026년)는 아직 시작하지 않아 할 일이 없도록 2025년 날짜로 본다
		LocalDate startDay = LocalDate.of(2025, 3, 1);
		Asked study = study("s27-ask-shedlock", startDay, startDay.plusDays(27));
		clock.setInstant(seoul(startDay.plusDays(20), 22, 0));
		deleteLock();

		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<?> first = new TransactionTemplate(transactionManager).execute(status -> {
				holdUser(study.aliceId());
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

		assertThat(askedUsers(study.studyId())).containsExactly(study.aliceId(), study.bobId());
	}

	// --- 발송 직전 재확인 (5.8) ---

	@Test
	@DisplayName("S27: 아직 답하지 않은 멤버에게는 보내고 SENT다")
	void unansweredMemberReceivesTheQuestion() {
		Asked study = study("s27-send");
		String endpoint = subscribe(study.aliceId());
		askAt(study, ASK_AT);

		dispatcher.run();

		assertThat(statusOf(study, study.aliceId())).isEqualTo("SENT");
		assertThat(WebPushStub.requestsTo(endpoint)).hasSize(1);
	}

	@Test
	@DisplayName("S27: 보내기 전에 답했거나, 나갔거나, 방장이 됐으면 SKIPPED다")
	void answeredLeftOrPromotedMemberIsSkipped() {
		Asked answered = study("s27-skip-answered");
		String answeredEndpoint = subscribe(answered.aliceId());
		String leftEndpoint = subscribe(answered.bobId());
		Asked promoted = study("s27-skip-promoted");
		String promotedEndpoint = subscribe(promoted.aliceId());
		askAt(answered, ASK_AT);
		askAt(promoted, ASK_AT);
		assertThat(answer(answered, answered.aliceId(), "STOP")).isEqualTo(200);
		assertThat(api.delete(answered.bobId(), "/api/studies/{id}/members/me", answered.studyId()))
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(api.patchJson(promoted.ownerId(), "/api/studies/{id}", "{\"ownerUserId\": " + promoted.aliceId() + "}",
				promoted.studyId()))
			.hasStatus(HttpStatus.OK);

		dispatcher.run();

		assertThat(statusOf(answered, answered.aliceId())).as("이미 답함").isEqualTo("SKIPPED");
		assertThat(statusOf(answered, answered.bobId())).as("나감").isEqualTo("SKIPPED");
		assertThat(statusOf(promoted, promoted.aliceId())).as("방장이 됨").isEqualTo("SKIPPED");
		assertThat(WebPushStub.requestsTo(answeredEndpoint)).isEmpty();
		assertThat(WebPushStub.requestsTo(leftEndpoint)).isEmpty();
		assertThat(WebPushStub.requestsTo(promotedEndpoint)).isEmpty();
	}

	@Test
	@DisplayName("S27: 보내기 전에 나갔다가 다시 가입했으면 질문이 열린 뒤 가입한 멤버라 SKIPPED다. 화면에서는 답할 수 있다 (CodeRabbit 리뷰)")
	void rejoinedMemberIsSkipped() {
		Asked study = study("s27-skip-rejoined");
		String endpoint = subscribe(study.aliceId());
		askAt(study, ASK_AT);
		assertThat(api.delete(study.aliceId(), "/api/studies/{id}/members/me", study.studyId()))
			.hasStatus(HttpStatus.NO_CONTENT);
		Instant joinedAgain = ASK_AT.plusSeconds(60);
		rows.join(study.studyId(), study.aliceId(), joinedAgain, NOV_21.plusDays(1));
		clock.setInstant(joinedAgain);

		dispatcher.run();

		assertThat(statusOf(study, study.aliceId())).isEqualTo("SKIPPED");
		assertThat(WebPushStub.requestsTo(endpoint)).isEmpty();
		assertThat(answer(study, study.aliceId(), "CONTINUE")).isEqualTo(200);
	}

	@Test
	@DisplayName("S27: 보내기 전에 방장이 닫기를 예약했으면 다음 기수가 없으니 SKIPPED다 (R14)")
	void closingReservedBeforeSendingIsSkipped() {
		Asked study = study("s27-skip-closing");
		String endpoint = subscribe(study.aliceId());
		askAt(study, ASK_AT);
		assertThat(api.postJson(study.ownerId(), "/api/studies/{id}/closing", "{}", study.studyId())).hasStatus(HttpStatus.OK);

		dispatcher.run();

		assertThat(statusOf(study, study.aliceId())).isEqualTo("SKIPPED");
		assertThat(WebPushStub.requestsTo(endpoint)).isEmpty();
	}

	@Test
	@DisplayName("S27: 보내기 전에 닫기를 예약해 건너뛴 질문은 예약을 취소해도 다시 보내지 않는다. 화면에서는 답할 수 있다 (CodeRabbit 리뷰)")
	void skippedQuestionIsNotSentAfterCancelling() {
		Asked study = study("s27-skip-cancelled");
		String endpoint = subscribe(study.aliceId());
		askAt(study, ASK_AT);
		assertThat(api.postJson(study.ownerId(), "/api/studies/{id}/closing", "{}", study.studyId())).hasStatus(HttpStatus.OK);
		dispatcher.run();
		assertThat(api.delete(study.ownerId(), "/api/studies/{id}/closing", study.studyId())).hasStatus(HttpStatus.OK);

		askAt(study, ASK_AT.plusSeconds(60));
		dispatcher.run();

		assertThat(statusOf(study, study.aliceId())).isEqualTo("SKIPPED");
		assertThat(WebPushStub.requestsTo(endpoint)).isEmpty();
		assertThat(answer(study, study.aliceId(), "STOP")).isEqualTo(200);
	}

	private String subscribe(long userId) {
		String endpoint = WebPushStub.newEndpoint();
		WebPushStub.reply(endpoint, 201);
		notifications.insertSubscription(userId, endpoint, PushReceiver.create());
		return endpoint;
	}

	private String statusOf(Asked study, long userId) {
		return notifications.ofStudy(study.studyId(), "SEASON_CONTINUE")
			.stream()
			.filter(row -> Long.valueOf(userId).equals(row.userId()))
			.findFirst()
			.orElseThrow()
			.status();
	}

	private int answer(Asked study, long userId, String answer) {
		return api
			.postJson(userId, "/api/studies/{id}/seasons/next/confirm",
					"{\"seasonSeq\": 1, \"answer\": \"" + answer + "\"}", study.studyId())
			.getResponse()
			.getStatus();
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
