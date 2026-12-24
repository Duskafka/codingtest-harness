package com.duskafka.studybot.notification;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.LockWaiters;
import com.duskafka.studybot.ledger.SettlementRows;
import com.duskafka.studybot.notification.DiscordStub.Webhook;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.study.StudySeasons;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 기수 요약의 값, 조회 API, {@code SEASON_SUMMARY} 알림 (S27 만들 것 4, R13, R14, 5.13, 5.8, T19).
 *
 * <p>기본 스터디: 서울, 벌금 1,000원, 1기 11-01~11-28. 마지막 날을 11-29 00:40에 판정하고 72시간 뒤인 12-02 00:40에 정산이 확정된다. 알림은 그날 09:00에
 * 보낸다 (사람이 정함 2026-12-24 PR #139 열린 질문 "그날 오전 9시"). 손으로 계산한 값은 {@link #handCountedStudy}에 있다.
 */
@IntegrationTest
class SeasonSummaryIntegrationTest {

	private static final LocalDate NOV_27 = LocalDate.of(2026, 11, 27);

	private static final LocalDate NOV_29 = LocalDate.of(2026, 11, 29);

	private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);

	private static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);

	private static final Instant LAST_DAY_JUDGED = seoul(NOV_29, 0, 40);

	private static final LocalDate DEC_2 = LocalDate.of(2026, 12, 2);

	private static final Instant CONFIRMED = seoul(DEC_2, 0, 40);

	/** 확정한 날 오전 9시. 이때부터 보낸다. */
	private static final Instant SENDS_AT = seoul(DEC_2, 9, 0);

	private static final String NOTICE = "서비스는 돈을 받거나 보내지 않아요";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch judgment;

	@Autowired
	private StudySeasons studySeasons;

	@Autowired
	private NotificationDispatcher dispatcher;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private LedgerRows ledger;

	private SettlementRows settlements;

	private NotificationRows notifications;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		ledger = new LedgerRows(jdbc);
		settlements = new SettlementRows(jdbc);
		notifications = new NotificationRows(jdbc);
		api = new TestApi(mvc, jdbc);
		notifications.expireLeftovers();
	}

	/** 손으로 계산한 스터디의 사람들. */
	private record People(long studyId, long seasonId, long owner, long alice, long bob, long carol, long dave) {
	}

	/**
	 * 손으로 계산한 1기. 정산이 확정되기 직전까지 진행한다.
	 *
	 * <ul>
	 * <li>방장: 11/1~11/9 성공 9일, 11/10 실패, 11/11~11/28 성공 18일. 하루 1문제라 27문제. 2기 첫날에 5문제를 더 푼다 (세지 않음).</li>
	 * <li>alice: 11/1~11/20 성공 20일(하루 2문제), 11/21 면제권, 11/22 성공, 11/23 실패, 11/24~11/28 성공 5일. 46문제. 면제는 끊지 않아
	 * 21일이 가장 길다. 이어가기에서 그만한다.</li>
	 * <li>bob: 11/1~11/15 성공 15일, 15문제. 11/15에 스스로 나간다.</li>
	 * <li>carol: 11/19 가입(그날 푼 3문제는 판정 전), 11/20 실패, 11/21~11/27 성공 7일, 11/28 실패. 10문제.</li>
	 * <li>dave: 2기가 시작한 뒤 11/30에 가입한다.</li>
	 * </ul>
	 *
	 * 완주율은 첫날 멤버 3명(방장, alice, bob) 중 2명(방장, alice)이라 67%, 총 풀이는 27 + 46 + 15 + 10 = 98개, 스터디의 가장 긴 스트릭은 21일이다.
	 * 정산은 방장 1,000원, alice 1,000원, carol 2,000원이다.
	 */
	private People handCountedStudy(String prefix) {
		LedgerStudy study = ledger.study(prefix, "FINE", 1000);
		long studyId = study.studyId();
		notifications.setOwner(studyId, study.ownerId());
		notifications.setStudyName(studyId, "알고리즘반");
		People people = new People(studyId, study.seasonId(), study.ownerId(), study.memberId(), rows.newUser(prefix + "-bob"),
				rows.newUser(prefix + "-carol"), rows.newUser(prefix + "-dave"));
		rows.leave(rows.join(studyId, people.bob(), NOV_1), seoul(day(15), 12, 0));
		rows.join(studyId, people.carol(), seoul(day(19), 9, 0), day(20));

		succeed(people, people.owner(), 1, 9, 1);
		fail(people, people.owner(), 10);
		succeed(people, people.owner(), 11, 27, 1);
		succeed(people, people.alice(), 1, 20, 2);
		rows.putMemberDay(studyId, people.alice(), day(21), 0, "EXEMPT_TICKET", seoul(day(21), 9, 0));
		succeed(people, people.alice(), 22, 22, 1);
		fail(people, people.alice(), 23);
		succeed(people, people.alice(), 24, 27, 1);
		succeed(people, people.bob(), 1, 15, 1);
		rows.putMemberDay(studyId, people.carol(), day(19), 3, null, null);
		fail(people, people.carol(), 20);
		succeed(people, people.carol(), 21, 27, 1);
		// 마지막 날은 판정 배치가 판정한다. 방장과 alice만 풀었다
		rows.putMemberDay(studyId, people.owner(), NOV_28, 1, null, null);
		rows.putMemberDay(studyId, people.alice(), NOV_28, 1, null, null);
		settlements.setLastJudgedDay(studyId, NOV_27);

		clock.setInstant(seoul(NOV_28, 10, 0));
		stop(studyId, people.alice());
		judgeAt(studyId, LAST_DAY_JUDGED);
		rows.putMemberDay(studyId, people.owner(), NOV_29, 5, null, null);
		rows.join(studyId, people.dave(), seoul(NOV_30, 9, 0), DEC_1);
		return people;
	}

	private static LocalDate day(int dayOfNovember) {
		return LocalDate.of(2026, 11, dayOfNovember);
	}

	private void succeed(People people, long userId, int from, int to, int solvedADay) {
		for (int day = from; day <= to; day++) {
			rows.putMemberDay(people.studyId(), userId, day(day), solvedADay, "SUCCESS", null);
		}
	}

	private void fail(People people, long userId, int day) {
		settlements.charge(people.studyId(), people.seasonId(), userId, day(day), 1000);
	}

	private void stop(long studyId, long userId) {
		assertThat(api.postJson(userId, "/api/studies/{id}/seasons/next/confirm",
				"{\"seasonSeq\": 1, \"answer\": \"STOP\"}", studyId))
			.hasStatus(HttpStatus.OK);
	}

	private void judgeAt(long studyId, Instant at) {
		clock.setInstant(at);
		assertThat(judgment.judgeStudy(studyId).errors()).as("판정 배치 오류").isZero();
	}

	private void dispatchAt(Instant at) {
		clock.setInstant(at);
		dispatcher.run();
	}

	private MvcTestResult summary(long studyId, long userId) {
		return api.get(userId, "/api/studies/{id}/seasons/summary", studyId);
	}

	private MvcTestResult summary(long studyId, long userId, String seq) {
		return api.get(userId, "/api/studies/{id}/seasons/summary?seq=" + seq, studyId);
	}

	private List<NotificationRow> pushes(long studyId) {
		return notifications.ofStudy(studyId, "SEASON_SUMMARY")
			.stream()
			.filter(row -> row.channel().equals("WEB_PUSH"))
			.toList();
	}

	private List<Long> pushedUsers(long studyId) {
		return pushes(studyId).stream().map(NotificationRow::userId).toList();
	}

	// --- 값과 조회 ---

	@Test
	@DisplayName("S27: 완주율·총 풀이 수·가장 긴 스트릭·정산이 손으로 계산한 값과 같다. 그만한 멤버는 완주로 센다")
	void valuesEqualTheHandCount() {
		People people = handCountedStudy("s27-sum");
		judgeAt(people.studyId(), CONFIRMED);

		JsonNode mine = TestApi.json(summary(people.studyId(), people.owner()));

		assertThat(mine.path("studyId").asLong()).isEqualTo(people.studyId());
		assertThat(mine.path("seq").asInt()).isEqualTo(1);
		assertThat(mine.path("startDay").asString()).isEqualTo("2026-11-01");
		assertThat(mine.path("endDay").asString()).isEqualTo("2026-11-28");
		assertThat(mine.path("startedMembers").asInt()).as("첫날 멤버: 방장, alice, bob").isEqualTo(3);
		assertThat(mine.path("completedMembers").asInt()).as("방장과 그만한 alice").isEqualTo(2);
		assertThat(mine.path("completionPercent").asInt()).isEqualTo(67);
		assertThat(mine.path("totalSolves").asLong()).isEqualTo(27 + 46 + 15 + 10);
		assertThat(mine.path("longestStreak").asInt()).as("alice의 21일").isEqualTo(21);
		assertThat(mine.path("myLongestStreak").asInt()).as("2기 첫날의 성공은 세지 않는다").isEqualTo(18);
		assertThat(mine.path("previousSeq").isNull()).isTrue();
		assertThat(mine.path("nextSeq").isNull()).isTrue();
		assertThat(mine.path("settlement").path("members").valueStream().map(SeasonSummaryIntegrationTest::settled))
			.containsExactly(new Settled(people.owner(), true, 1000), new Settled(people.carol(), true, 2000),
					new Settled(people.dave(), true, 0), new Settled(people.alice(), false, 1000));

		assertThat(TestApi.json(summary(people.studyId(), people.carol())).path("myLongestStreak").asInt()).isEqualTo(7);
		assertThat(longestInStats(people.studyId(), people.carol())).as("다른 기수의 성공이 없으면 통계(S26)와 같다").isEqualTo(7);
		assertThat(TestApi.json(summary(people.studyId(), people.dave())).path("myLongestStreak").isNull())
			.as("그 기수에 없던 멤버")
			.isTrue();
	}

	private int longestInStats(long studyId, long userId) {
		return TestApi.json(api.get(userId, "/api/studies/{id}/stats", studyId))
			.path("longestStreak")
			.asInt();
	}

	private record Settled(long userId, boolean active, long amountOwed) {
	}

	private static Settled settled(JsonNode member) {
		assertThat(member.path("login").asString()).isNotEmpty();
		assertThat(member.path("amountRefundable").isNull()).isTrue();
		return new Settled(member.path("userId").asLong(), member.path("active").asBoolean(),
				member.path("amountOwed").asLong());
	}

	@Test
	@DisplayName("S27: 스트릭은 다시 가입하면 처음부터 센다. 그 기수의 마지막 멤버십이 판정을 시작한 날부터다 (3.1)")
	void streakRestartsWhenRejoined() {
		LedgerStudy study = fourteenDayStreak("s27-sum-rejoin");
		long studyId = study.studyId();
		rows.leave(study.membershipId(), seoul(day(10), 12, 0));
		rows.join(studyId, study.memberId(), seoul(day(10), 13, 0), day(11));
		judgeAt(studyId, LAST_DAY_JUDGED);
		judgeAt(studyId, CONFIRMED);

		JsonNode mine = TestApi.json(summary(studyId, study.memberId()));

		assertThat(mine.path("myLongestStreak").asInt()).as("11/11~11/14").isEqualTo(4);
		assertThat(mine.path("longestStreak").asInt()).isEqualTo(4);
		assertThat(mine.path("completedMembers").asInt()).as("나갔다 돌아온 사람은 남은 것").isEqualTo(2);
	}

	@Test
	@DisplayName("S27: 기수의 마지막 날에 다시 가입했으면 이 기수의 스트릭은 0이다. 다시 가입하면 처음부터 세고, 새 멤버십은 다음 기수부터 판정받는다 (3.1 '나간 날 바로 다시 가입해도 같아요', spec-reviewer)")
	void streakIsZeroWhenRejoinedOnTheLastDay() {
		LedgerStudy study = fourteenDayStreak("s27-sum-rejoin-last");
		long studyId = study.studyId();
		rows.leave(study.membershipId(), seoul(NOV_28, 12, 0));
		rows.join(studyId, study.memberId(), seoul(NOV_28, 13, 0), NOV_29);
		judgeAt(studyId, LAST_DAY_JUDGED);
		judgeAt(studyId, CONFIRMED);

		JsonNode mine = TestApi.json(summary(studyId, study.memberId()));

		assertThat(mine.get("myLongestStreak").intValue()).as("11/1~11/14는 앞 멤버십의 날이다. 이 기수에 판정받은 날은 있어 null이 아니다").isZero();
		assertThat(mine.get("longestStreak").intValue()).as("스터디 최고값").isZero();
		assertThat(longestInStats(studyId, study.memberId())).as("통계(S26)와 같다").isZero();
		assertThat(pushedUsers(studyId)).as("이 기수에 판정받은 날이 있고 지금 멤버다").contains(study.memberId());
	}

	@Test
	@DisplayName("S27: 기수가 끝난 뒤에 다시 가입하면 지난 기수의 스트릭은 그대로다. 그 기수가 끝날 때의 멤버십으로 세고, 끝나는 순간의 재가입도 끝난 뒤다")
	void streakStaysWhenRejoinedAfterTheSeason() {
		LedgerStudy study = fourteenDayStreak("s27-sum-rejoin-after");
		long studyId = study.studyId();
		clock.setInstant(seoul(NOV_28, 10, 0));
		stop(studyId, study.memberId());
		rows.join(studyId, study.memberId(), seoul(NOV_29, 0, 0), NOV_30);
		judgeAt(studyId, LAST_DAY_JUDGED);
		judgeAt(studyId, CONFIRMED);

		JsonNode mine = TestApi.json(summary(studyId, study.memberId()));

		assertThat(mine.path("myLongestStreak").asInt()).as("11/1~11/14").isEqualTo(14);
		assertThat(mine.path("longestStreak").asInt()).isEqualTo(14);
	}

	/** 멤버가 11/1~11/14에 성공하고 11/15~11/27에 실패한 1기. 마지막 날은 아직 판정하지 않았다. */
	private LedgerStudy fourteenDayStreak(String prefix) {
		LedgerStudy study = ledger.study(prefix, "NONE", 1000);
		notifications.setOwner(study.studyId(), study.ownerId());
		for (int day = 1; day <= 27; day++) {
			rows.putMemberDay(study.studyId(), study.memberId(), day(day), day <= 14 ? 1 : 0, day <= 14 ? "SUCCESS" : "FAIL",
					null);
		}
		settlements.setLastJudgedDay(study.studyId(), NOV_27);
		return study;
	}

	@Test
	@DisplayName("S27: 정산이 확정되기 전이거나 없는 기수의 요약은 404 SEASON_SUMMARY_NOT_FOUND다. seq가 숫자가 아니면 400이다")
	void notFoundBeforeTheSettlement() {
		People people = handCountedStudy("s27-sum-early");
		judgeAt(people.studyId(), CONFIRMED.minusSeconds(1));
		assertNoSummary(summary(people.studyId(), people.owner()));
		assertNoSummary(summary(people.studyId(), people.owner(), "1"));

		judgeAt(people.studyId(), CONFIRMED);

		assertThat(summary(people.studyId(), people.owner(), "1")).hasStatus(HttpStatus.OK);
		assertNoSummary(summary(people.studyId(), people.owner(), "2"));
		assertNoSummary(summary(people.studyId(), people.owner(), "99"));
		assertThat(summary(people.studyId(), people.owner(), "first")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	private static void assertNoSummary(MvcTestResult result) {
		assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(TestApi.json(result).path("code").asString("(없음)")).isEqualTo("SEASON_SUMMARY_NOT_FOUND");
	}

	@Test
	@DisplayName("T19: 멤버가 아니거나, 다른 스터디의 멤버거나, 그만해 탈퇴한 사람에게는 기수 요약이 404다. 요약이 있는지도 드러내지 않는다")
	void otherStudysSummaryIsNotFound() {
		People people = handCountedStudy("s27-sum-t19");
		judgeAt(people.studyId(), CONFIRMED);
		People others = handCountedStudy("s27-sum-t19-other");
		clock.setInstant(CONFIRMED);

		for (long outsider : List.of(others.owner(), rows.newUser("s27-sum-stranger"), people.alice(), people.bob())) {
			MvcTestResult result = summary(people.studyId(), outsider, "1");
			assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
			assertThat(TestApi.json(result).path("code").isMissingNode()).as("멤버가 아닌 404").isTrue();
		}
	}

	@Test
	@DisplayName("S27: 지난 기수의 요약도 seq로 보고, 앞뒤 기수 번호를 함께 준다. seq가 없으면 가장 최근에 확정된 기수다")
	void earlierSeasons() {
		People people = handCountedStudy("s27-sum-earlier");
		judgeAt(people.studyId(), CONFIRMED);
		confirmSecondSeason(people.studyId());

		JsonNode latest = TestApi.json(summary(people.studyId(), people.owner()));
		JsonNode first = TestApi.json(summary(people.studyId(), people.owner(), "1"));

		assertThat(latest.path("seq").asInt()).isEqualTo(2);
		assertThat(latest.path("previousSeq").asInt()).isEqualTo(1);
		assertThat(latest.path("nextSeq").isNull()).as("3기는 아직 확정되지 않았다").isTrue();
		assertThat(latest.path("startedMembers").asInt()).as("2기 첫날 멤버: 방장, carol").isEqualTo(2);
		assertThat(first.path("seq").asInt()).isEqualTo(1);
		assertThat(first.path("previousSeq").isNull()).isTrue();
		assertThat(first.path("nextSeq").asInt()).isEqualTo(2);
		assertThat(first.path("totalSolves").asLong()).isEqualTo(98);
	}

	/** 2기도 확정됐고 3기가 진행 중이다. 3기 행은 2기가 시작될 때 판정 배치가 만들었다. */
	private void confirmSecondSeason(long studyId) {
		jdbc.sql("""
				update studybot.seasons set status = 'CLOSED', settling_started_at = :at where study_id = :id and seq = 2
				""")
			.param("at", java.sql.Timestamp.from(seoul(LocalDate.of(2026, 12, 27), 0, 40)))
			.param("id", studyId)
			.update();
		clock.setInstant(seoul(LocalDate.of(2026, 12, 31), 9, 0));
	}

	@Test
	@DisplayName("S27: 앞 기수에서 이어진 스트릭도 그 기수의 첫날부터만 센다 (사람이 정함 2026-12-24 '그 기수 안의 날만'). 기록 화면(S26)은 기수를 넘어 이어 센다")
	void streakDoesNotCarryOverFromTheEarlierSeason() {
		People people = handCountedStudy("s27-sum-carry");
		judgeAt(people.studyId(), CONFIRMED);
		confirmSecondSeason(people.studyId());

		JsonNode second = TestApi.json(summary(people.studyId(), people.owner(), "2"));

		assertThat(second.path("myLongestStreak").asInt()).as("11/29 하루. 1기의 11/11~11/28은 세지 않는다").isEqualTo(1);
		assertThat(second.path("longestStreak").asInt()).isEqualTo(1);
		assertThat(second.path("totalSolves").asLong()).as("2기에 푼 것만").isEqualTo(5);
		assertThat(longestInStats(people.studyId(), people.owner())).as("11/11~11/29").isEqualTo(19);
	}

	@Test
	@DisplayName("S27: 벌금 방식이 '없음'이거나 배포 전에 확정된 기수의 요약은 정산만 비어 있다 (5.11)")
	void settlementIsEmptyWithoutASnapshot() {
		LedgerStudy none = ledger.study("s27-sum-none", "NONE", 1000);
		notifications.setOwner(none.studyId(), none.ownerId());
		settlements.setLastJudgedDay(none.studyId(), NOV_27);
		judgeAt(none.studyId(), LAST_DAY_JUDGED);
		judgeAt(none.studyId(), CONFIRMED);
		LedgerStudy closedBefore = ledger.study("s27-sum-before", "FINE", 1000);
		notifications.setOwner(closedBefore.studyId(), closedBefore.ownerId());
		settlements.setLastJudgedDay(closedBefore.studyId(), NOV_27);
		judgeAt(closedBefore.studyId(), LAST_DAY_JUDGED);
		jdbc.sql("update studybot.seasons set status = 'CLOSED' where id = :id")
			.param("id", closedBefore.seasonId())
			.update();
		judgeAt(closedBefore.studyId(), CONFIRMED);

		JsonNode noPenalty = TestApi.json(summary(none.studyId(), none.ownerId()));
		JsonNode before = TestApi.json(summary(closedBefore.studyId(), closedBefore.ownerId()));

		assertThat(noPenalty.path("settlement").isNull()).isTrue();
		assertThat(noPenalty.path("completionPercent").asInt()).isEqualTo(100);
		assertThat(before.path("settlement").isNull()).isTrue();
		assertThat(before.path("seq").asInt()).isEqualTo(1);
		assertThat(pushedUsers(none.studyId())).containsExactly(none.ownerId(), none.memberId());
		assertThat(pushedUsers(closedBefore.studyId())).as("배포 전에 확정된 기수는 알리지 않는다").isEmpty();
	}

	// --- 알림 ---

	@Test
	@DisplayName("S27: 정산이 확정되면 그 기수에 있던 지금 멤버마다 웹 푸시 하나를 만든다. 확정을 두 번 돌려도 하나다. 그만했거나 나갔거나 새로 온 사람은 받지 않는다")
	void pushesOncePerMemberOfThatSeason() {
		People people = handCountedStudy("s27-sum-push");
		judgeAt(people.studyId(), CONFIRMED.minusSeconds(1));
		assertThat(notifications.ofStudy(people.studyId(), "SEASON_SUMMARY")).as("확정 전").isEmpty();

		judgeAt(people.studyId(), CONFIRMED);
		judgeAt(people.studyId(), CONFIRMED.plusSeconds(600));

		assertThat(notifications.ofStudy(people.studyId(), "SEASON_SUMMARY")).hasSize(2);
		assertThat(pushedUsers(people.studyId())).containsExactly(people.owner(), people.carol());
		NotificationRow row = pushes(people.studyId()).getFirst();
		assertThat(row.dedupeKey()).isEqualTo("SEASON:" + people.studyId() + ":1:" + people.owner());
		assertThat(row.studyDay()).as("기수의 마지막 날").isEqualTo(NOV_28);
		assertThat(row.createdAt()).isEqualTo(CONFIRMED);
		assertThat(row.expiresAt()).isEqualTo(CONFIRMED.plus(Duration.ofDays(7)));
	}

	@Test
	@DisplayName("S27: 웹 푸시에는 완주율, 총 풀이 수, 내 가장 긴 스트릭만 있다. 이름과 금액이 없고, 누르면 그 기수의 요약을 연다 (5.8)")
	void pushHasNoNamesOrAmounts() {
		People people = handCountedStudy("s27-sum-payload");
		judgeAt(people.studyId(), CONFIRMED);

		List<JsonNode> payloads = pushes(people.studyId()).stream().map(row -> JSON.readTree(row.payload())).toList();

		assertThat(payloads).extracting(payload -> payload.path("type").asString()).containsOnly("SEASON_SUMMARY");
		assertThat(payloads).extracting(payload -> payload.path("title").asString()).containsOnly("알고리즘반");
		assertThat(payloads).extracting(payload -> payload.path("url").asString())
			.containsOnly("/studies/" + people.studyId() + "/season?seq=1");
		assertThat(payloads).extracting(payload -> payload.path("body").asString())
			.containsExactly("1기 요약이 나왔어요. 완주율 67%, 총 풀이 98개, 내 가장 긴 스트릭 18일",
					"1기 요약이 나왔어요. 완주율 67%, 총 풀이 98개, 내 가장 긴 스트릭 7일");
		assertThat(pushes(people.studyId())).allSatisfy(row -> assertThat(row.payload()).doesNotContain(loginsOf(people))
			.doesNotContain("000", "원"));
	}

	private String[] loginsOf(People people) {
		return List.of(people.owner(), people.alice(), people.bob(), people.carol(), people.dave())
			.stream()
			.map(notifications::loginOf)
			.toArray(String[]::new);
	}

	@Test
	@DisplayName("S27: 그만했다가 정산 확정 전에 다시 가입한 멤버는 요약을 받는다. 그 기수에 있었고 지금 멤버다")
	void rejoinedMemberIsPushed() {
		People people = handCountedStudy("s27-sum-back");
		rows.join(people.studyId(), people.alice(), seoul(NOV_30, 10, 0), DEC_1);

		judgeAt(people.studyId(), CONFIRMED);

		assertThat(pushedUsers(people.studyId())).containsExactly(people.owner(), people.alice(), people.carol());
		assertThat(TestApi.json(summary(people.studyId(), people.alice())).path("myLongestStreak").asInt())
			.as("1기의 기록이다")
			.isEqualTo(21);
	}

	@Test
	@DisplayName("S27: 기수의 마지막 날에 가입한 멤버는 그 기수에 판정받은 날이 없어 푸시를 받지 않는다. 화면에서는 볼 수 있고 내 스트릭만 비어 있다")
	void memberWhoJoinedOnTheLastDayIsNotPushed() {
		People people = handCountedStudy("s27-sum-last-day");
		long erin = rows.newUser("s27-sum-last-day-erin");
		rows.join(people.studyId(), erin, seoul(NOV_28, 9, 0), NOV_29);

		judgeAt(people.studyId(), CONFIRMED);

		assertThat(pushedUsers(people.studyId())).containsExactly(people.owner(), people.carol());
		JsonNode seen = TestApi.json(summary(people.studyId(), erin));
		assertThat(seen.path("totalSolves").asInt()).isEqualTo(98);
		assertThat(seen.path("myLongestStreak").isNull()).isTrue();
	}

	@Test
	@DisplayName("S27: 요약 알림은 확정할 때 만들어 두고 그날 오전 9시(스터디 시간대)부터 보낸다. 웹 푸시도 디스코드도 그 전에는 보내지 않는다 (사람이 정함 \"그날 오전 9시\")")
	void waitsUntilNineInTheMorning() {
		People people = handCountedStudy("s27-sum-nine");
		String endpoint = subscribe(people.carol());
		Webhook webhook = registered(people);

		judgeAt(people.studyId(), CONFIRMED);

		List<NotificationRow> made = notifications.ofStudy(people.studyId(), "SEASON_SUMMARY");
		assertThat(made).as("방장, carol, 채널").hasSize(3).allSatisfy(row -> {
			assertThat(row.createdAt()).isEqualTo(CONFIRMED);
			assertThat(row.nextAttemptAt()).isEqualTo(SENDS_AT);
		});
		dispatchAt(SENDS_AT.minusSeconds(1));
		assertThat(notifications.ofStudy(people.studyId(), "SEASON_SUMMARY")).extracting(NotificationRow::status)
			.containsOnly("PENDING");
		assertThat(WebPushStub.requestsTo(endpoint)).as("9시 전 웹 푸시").isEmpty();
		assertThat(summaryPosts(webhook)).as("9시 전 채널 게시").isEmpty();

		dispatchAt(SENDS_AT);

		assertThat(pushes(people.studyId()).getLast().status()).as("carol의 웹 푸시").isEqualTo("SENT");
		assertThat(WebPushStub.requestsTo(endpoint)).hasSize(1);
		assertThat(channelPost(people.studyId()).status()).isEqualTo("SENT");
		assertThat(summaryPosts(webhook)).hasSize(1);
	}

	@Test
	@DisplayName("S27: 확정이 늦어 그날 오전 9시가 이미 지났으면 다음 날까지 기다리지 않고 바로 보낸다 (주간 정산과 같다)")
	void sendsAtOnceWhenNineHasPassed() {
		People people = handCountedStudy("s27-sum-late");
		String endpoint = subscribe(people.carol());
		Instant late = seoul(DEC_2, 14, 0);

		judgeAt(people.studyId(), late);
		dispatchAt(late);

		assertThat(pushes(people.studyId()).getLast().status()).as("carol의 웹 푸시").isEqualTo("SENT");
		assertThat(WebPushStub.requestsTo(endpoint)).hasSize(1);
	}

	@Test
	@DisplayName("S27: 오전 9시는 스터디 시간대로 센다. 서울보다 17시간 늦은 로스앤젤레스 스터디는 그곳의 오전 9시다")
	void nineIsInTheStudyTimeZone() {
		LedgerStudy study = ledger.study("s27-sum-zone", "NONE", 1000);
		long studyId = study.studyId();
		notifications.setOwner(studyId, study.ownerId());
		jdbc.sql("update studybot.studies set timezone = 'America/Los_Angeles' where id = :id").param("id", studyId).update();
		settlements.setLastJudgedDay(studyId, NOV_27);
		ZoneId losAngeles = ZoneId.of("America/Los_Angeles");
		judgeAt(studyId, NOV_29.atTime(0, 40).atZone(losAngeles).toInstant());

		judgeAt(studyId, DEC_2.atTime(0, 40).atZone(losAngeles).toInstant());

		assertThat(pushes(studyId)).as("방장과 멤버")
			.hasSize(2)
			.allSatisfy(row -> assertThat(row.nextAttemptAt())
				.isEqualTo(DEC_2.atTime(9, 0).atZone(losAngeles).toInstant()));
	}

	@Test
	@DisplayName("S27: 요약을 만든 뒤 보내기 전에 나간 멤버는 SKIPPED다 (5.8 발송 직전 재확인)")
	void memberWhoLeftBeforeSendingIsSkipped() {
		People people = handCountedStudy("s27-sum-left");
		String endpoint = subscribe(people.carol());
		subscribe(people.owner());
		judgeAt(people.studyId(), CONFIRMED);
		assertThat(api.delete(people.carol(), "/api/studies/{id}/members/me", people.studyId()))
			.hasStatus(HttpStatus.NO_CONTENT);

		dispatchAt(SENDS_AT);

		assertThat(pushes(people.studyId())).extracting(NotificationRow::status).containsExactly("SENT", "SKIPPED");
		assertThat(WebPushStub.requestsTo(endpoint)).as("나간 멤버의 기기").isEmpty();
	}

	@Test
	@DisplayName("S27: 혼자 쓰기 스터디는 방장 본인에게 웹 푸시 하나다 (5.8 표)")
	void soloOwnerIsPushed() {
		LedgerStudy study = ledger.study("s27-sum-solo", "NONE", 1000);
		long studyId = study.studyId();
		notifications.setOwner(studyId, study.ownerId());
		jdbc.sql("delete from studybot.memberships where id = :id").param("id", study.membershipId()).update();
		notifications.setStudyMode(studyId, "SOLO");
		settlements.setLastJudgedDay(studyId, NOV_27);
		rows.putMemberDay(studyId, study.ownerId(), NOV_28, 2, null, null);
		judgeAt(studyId, LAST_DAY_JUDGED);
		judgeAt(studyId, CONFIRMED);

		assertThat(notifications.ofStudy(studyId, "SEASON_SUMMARY")).singleElement()
			.satisfies(row -> assertThat(row.userId()).isEqualTo(study.ownerId()))
			.satisfies(row -> assertThat(JSON.readTree(row.payload()).path("body").asString())
				.isEqualTo("1기 요약이 나왔어요. 완주율 100%, 총 풀이 2개, 내 가장 긴 스트릭 1일"));
	}

	@Test
	@DisplayName("S27: 방장이 예약해 닫은 스터디의 마지막 기수도 요약을 알리고 볼 수 있다 (R13, R14)")
	void lastSeasonOfAClosedStudy() {
		LedgerStudy study = ledger.study("s27-sum-closed", "FINE", 1000);
		long studyId = study.studyId();
		notifications.setOwner(studyId, study.ownerId());
		settlements.setLastJudgedDay(studyId, day(19));
		clock.setInstant(seoul(day(20), 10, 0));
		assertThat(api.postJson(study.ownerId(), "/api/studies/{id}/closing", "{}", studyId)).hasStatus(HttpStatus.OK);
		String endpoint = subscribe(study.memberId());
		judgeAt(studyId, seoul(day(21), 0, 40));
		judgeAt(studyId, seoul(day(24), 0, 40));

		assertThat(pushedUsers(studyId)).containsExactly(study.ownerId(), study.memberId());
		JsonNode json = TestApi.json(summary(studyId, study.memberId()));
		assertThat(json.path("endDay").asString()).isEqualTo("2026-11-20");
		assertThat(json.path("completionPercent").asInt()).isEqualTo(100);
		dispatchAt(seoul(day(24), 9, 0));
		assertThat(pushes(studyId).getLast().status()).as("닫힌 뒤에도 오전 9시에 간다").isEqualTo("SENT");
		assertThat(WebPushStub.requestsTo(endpoint)).hasSize(1);
	}

	// --- 디스코드 ---

	@Test
	@DisplayName("S27: 디스코드가 켜져 있으면 채널에 한 번 더 올린다. 이름이 없고 가장 긴 스트릭은 숫자만이다. 금액은 켜지 않으면 없다 (5.8, 5.9)")
	void postsToTheChannelOnce() {
		People people = handCountedStudy("s27-sum-discord");
		Webhook webhook = registered(people);

		judgeAt(people.studyId(), CONFIRMED);
		judgeAt(people.studyId(), CONFIRMED.plusSeconds(600));

		assertThat(pushedUsers(people.studyId())).containsExactly(people.owner(), people.carol());
		NotificationRow row = channelPost(people.studyId());
		assertThat(row.dedupeKey()).isEqualTo("SEASON:" + people.studyId() + ":1");
		assertThat(row.studyDay()).isEqualTo(NOV_28);
		assertThat(row.payload()).doesNotContain(loginsOf(people)).doesNotContain("000");

		dispatchAt(SENDS_AT);

		assertThat(notifications.byId(row.id()).status()).isEqualTo("SENT");
		JsonNode body = summaryPost(webhook);
		assertThat(body.path("allowed_mentions").path("parse")).isEmpty();
		assertThat(body.toString()).doesNotContain(loginsOf(people));
		JsonNode embed = body.path("embeds").get(0);
		assertThat(embed.path("title").asString()).isEqualTo("\\[알고리즘반\\] 1기 요약");
		assertThat(embed.path("description").asString())
			.isEqualTo("완주율 67% (3명 중 2명) · 총 풀이 98개 · 가장 긴 스트릭 21일 · 낼 돈 있음 2명\n" + NOTICE);
		assertThat(embed.path("url").asString())
			.isEqualTo("https://studybot.example.invalid/studies/" + people.studyId() + "/season?seq=1");
	}

	@Test
	@DisplayName("S27: '공유 카드 벌금 금액 표시'를 켜면 채널 게시에 합계 금액이 들어간다. 사람마다의 금액은 없다")
	void channelPostShowsTheTotalWhenTurnedOn() {
		People people = handCountedStudy("s27-sum-amount");
		Webhook webhook = registered(people);
		jdbc.sql("update studybot.study_rules set show_fine_amount = true where study_id = :id")
			.param("id", people.studyId())
			.update();
		judgeAt(people.studyId(), CONFIRMED);

		dispatchAt(SENDS_AT);

		assertThat(summaryPost(webhook).path("embeds").get(0).path("description").asString())
			.isEqualTo("완주율 67% (3명 중 2명) · 총 풀이 98개 · 가장 긴 스트릭 21일 · 낼 돈 3,000원 (2명)\n" + NOTICE);
	}

	@Test
	@DisplayName("S27: 벌금 방식이 '없음'이면 채널 게시에 정산과 돈 안내가 없다")
	void channelPostWithoutPenalty() {
		LedgerStudy study = ledger.study("s27-sum-discord-none", "NONE", 1000);
		notifications.setOwner(study.studyId(), study.ownerId());
		Webhook webhook = registered(study.studyId(), study.ownerId());
		settlements.setLastJudgedDay(study.studyId(), NOV_27);
		judgeAt(study.studyId(), LAST_DAY_JUDGED);
		judgeAt(study.studyId(), CONFIRMED);

		dispatchAt(SENDS_AT);

		assertThat(summaryPost(webhook).path("embeds").get(0).path("description").asString())
			.isEqualTo("완주율 100% (2명 중 2명) · 총 풀이 0개 · 가장 긴 스트릭 0일");
	}

	@Test
	@DisplayName("S27: 보내기 전에 디스코드를 껐으면 SKIPPED로 두고 방장에게 대신 보내지 않는다. 방장도 자기 웹 푸시를 받는다")
	void channelPostHasNoOwnerFallback() {
		People people = handCountedStudy("s27-sum-off");
		registered(people);
		judgeAt(people.studyId(), CONFIRMED);
		assertThat(api.putJson(people.owner(), "/api/studies/{id}/channels/discord", "{\"webhookUrl\":null}",
				people.studyId()))
			.hasStatusOk();

		dispatchAt(SENDS_AT);

		assertThat(channelPost(people.studyId()).status()).isEqualTo("SKIPPED");
		assertThat(pushedUsers(people.studyId())).containsExactly(people.owner(), people.carol());
	}

	/** 이 웹훅으로 온 기수 요약 게시. 하나여야 한다. 판정 결과 게시도 같은 웹훅으로 온다. */
	private static JsonNode summaryPost(Webhook webhook) {
		List<JsonNode> posts = summaryPosts(webhook);
		assertThat(posts).as("기수 요약 게시").hasSize(1);
		return posts.getFirst();
	}

	private static List<JsonNode> summaryPosts(Webhook webhook) {
		return DiscordStub.requestsTo(webhook)
			.stream()
			.map(request -> JSON.readTree(request.getBodyAsString()))
			.filter(body -> body.path("embeds").get(0).path("title").asString().endsWith("요약"))
			.toList();
	}

	private Webhook registered(People people) {
		return registered(people.studyId(), people.owner());
	}

	private Webhook registered(long studyId, long ownerId) {
		Webhook webhook = DiscordStub.newWebhook();
		DiscordStub.reply(webhook, 204);
		assertThat(api.putJson(ownerId, "/api/studies/{id}/channels/discord",
				"{\"webhookUrl\":\"" + webhook.officialUrl() + "\"}", studyId))
			.hasStatusOk();
		return webhook;
	}

	private NotificationRow channelPost(long studyId) {
		List<NotificationRow> posts = notifications.ofStudy(studyId, "SEASON_SUMMARY")
			.stream()
			.filter(row -> row.channel().equals("DISCORD"))
			.toList();
		assertThat(posts).as("채널에는 하나").hasSize(1);
		assertThat(posts.getFirst().userId()).isNull();
		return posts.getFirst();
	}

	private String subscribe(long userId) {
		String endpoint = WebPushStub.newEndpoint();
		WebPushStub.reply(endpoint, 201);
		notifications.insertSubscription(userId, endpoint, PushReceiver.create());
		return endpoint;
	}

	// --- 동시성 ---

	@ParameterizedTest(name = "정산 확정이 먼저: {0}")
	@ValueSource(booleans = { true, false })
	@DisplayName("S27 (결정 제안서 011): 정산 확정과 멤버의 계정 삭제가 겹쳐도 교착 없이 둘 다 끝난다. 삭제가 먼저면 그 사람의 알림은 만들지 않는다")
	void settlementAndAccountDeletion(boolean settlementFirst) {
		People people = handCountedStudy("s27-sum-race");

		MvcTestResult deletion = settleWhileDeleting(people, people.carol(), settlementFirst);

		assertThat(deletion).as("계정 삭제").hasStatus(HttpStatus.OK);
		assertThat(settlements.ofStudy(people.studyId(), "SEASON")).as("정산은 확정됐다").hasSize(1);
		assertThat(pushedUsers(people.studyId()))
			.isEqualTo(settlementFirst ? List.of(people.owner(), people.carol()) : List.of(people.owner()));
	}

	@ParameterizedTest(name = "정산 확정이 먼저: {0}")
	@ValueSource(booleans = { true, false })
	@DisplayName("S27 (5.8 '빠지는 건 안 돼요'): 다른 스터디의 방장이라 계정 삭제가 409로 거절된 멤버도, 겹친 정산 확정의 요약 알림을 받는다")
	void settlementAndRejectedAccountDeletion(boolean settlementFirst) {
		People people = handCountedStudy("s27-sum-race-rejected");
		makeOwnerOfAnotherStudy(people.carol());

		MvcTestResult deletion = settleWhileDeleting(people, people.carol(), settlementFirst);

		assertThat(deletion).as("계정 삭제").hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(deletion).path("code").asString("(없음)")).isEqualTo("OWNS_STUDY");
		assertThat(settlements.ofStudy(people.studyId(), "SEASON")).as("정산은 확정됐다").hasSize(1);
		assertThat(pushedUsers(people.studyId())).containsExactly(people.owner(), people.carol());
	}

	@Test
	@DisplayName("S27: 정산 확정이 스터디 행을 기다리는 사이 다시 가입한 멤버도 요약을 받는다")
	void memberWhoRejoinsWhileTheSettlementWaits() {
		People people = handCountedStudy("s27-sum-race-back");
		long rejoined = formerMembership(people);
		clock.setInstant(CONFIRMED);

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			prepareWhile(executor, people, () -> revive(rejoined));
		}

		assertThat(pushedUsers(people.studyId())).containsExactly(people.owner(), people.alice(), people.carol());
	}

	@ParameterizedTest(name = "삭제가 거절됨: {0}")
	@ValueSource(booleans = { true, false })
	@DisplayName("S27 (5.8 '빠지는 건 안 돼요'): 기다리는 사이 다시 가입한 멤버가 벌써 계정을 삭제하는 중이면, 삭제를 기다리지 않고 확정을 다음 실행으로 미룬다. 삭제가 거절됐으면 그 사람도 요약을 받는다")
	void settlementIsPutOffWhileARejoinedMemberDeletesTheirAccount(boolean rejected) {
		People people = handCountedStudy("s27-sum-race-back-deleting");
		long rejoined = formerMembership(people);
		if (rejected) {
			makeOwnerOfAnotherStudy(people.alice());
		}

		MvcTestResult deletion = settleWhileDeleting(people, people.alice(), true,
				() -> inNewTransaction(() -> revive(rejoined)));

		assertThat(deletion).as("계정 삭제").hasStatus(rejected ? HttpStatus.CONFLICT : HttpStatus.OK);
		assertThat(settlements.ofStudy(people.studyId(), "SEASON")).as("이번 실행은 확정하지 않는다").isEmpty();
		assertThat(pushedUsers(people.studyId())).isEmpty();
		studySeasons.prepare(people.studyId());
		assertThat(settlements.ofStudy(people.studyId(), "SEASON")).as("다음 실행이 확정한다").hasSize(1);
		assertThat(pushedUsers(people.studyId())).isEqualTo(rejected
				? List.of(people.owner(), people.alice(), people.carol()) : List.of(people.owner(), people.carol()));
	}

	@Test
	@DisplayName("S27 (R13): 스터디 행을 기다리는 사이 72시간이 지난 기수는 다음 실행이 확정한다. 멤버의 사용자 행을 먼저 잡지 않은 채로는 확정하지 않는다")
	void seasonThatBecomesDueWhileWaitingIsSettledByTheNextRun() {
		People people = handCountedStudy("s27-sum-race-due");
		clock.setInstant(CONFIRMED.minusSeconds(1));

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			prepareWhile(executor, people, () -> clock.setInstant(CONFIRMED));
		}

		assertThat(settlements.ofStudy(people.studyId(), "SEASON")).isEmpty();
		assertThat(pushedUsers(people.studyId())).isEmpty();
		studySeasons.prepare(people.studyId());
		assertThat(settlements.ofStudy(people.studyId(), "SEASON")).hasSize(1);
		assertThat(pushedUsers(people.studyId())).containsExactly(people.owner(), people.carol());
	}

	/** 다른 멤버가 있는 스터디의 방장으로 만든다. 그래서 계정 삭제가 409로 거절된다. */
	private void makeOwnerOfAnotherStudy(long userId) {
		long ownedStudyId = rows.newStudy(StudyDayRows.SEOUL);
		rows.joinAsOwner(ownedStudyId, userId, NOV_1);
		rows.join(ownedStudyId, rows.newUser("s27-sum-other-member"), NOV_1);
	}

	/** alice가 다시 가입했다가 나간 멤버십. 가입 INSERT의 FK도 사용자 행을 잡아서, 겹치는 사이의 가입은 이것을 되살려 흉내 낸다. */
	private long formerMembership(People people) {
		long membershipId = rows.join(people.studyId(), people.alice(), seoul(NOV_30, 10, 0), DEC_1);
		rows.leave(membershipId, seoul(NOV_30, 11, 0));
		return membershipId;
	}

	private void revive(long membershipId) {
		jdbc.sql("update studybot.memberships set left_at = null where id = :id").param("id", membershipId).update();
	}

	private MvcTestResult settleWhileDeleting(People people, long deletedUserId, boolean settlementFirst) {
		return settleWhileDeleting(people, deletedUserId, settlementFirst, () -> {
		});
	}

	/**
	 * 스터디 행을 잠근 채 정산 확정과 계정 삭제를 정한 순서로 기다리게 하고 푼다. 확정만 겹치게 하려고 판정 배치가 아니라 기수 준비만 부른다.
	 *
	 * @param between 앞의 것이 기다리기 시작한 뒤, 뒤의 것을 부르기 전에 할 일
	 * @return 계정 삭제의 응답
	 */
	private MvcTestResult settleWhileDeleting(People people, long deletedUserId, boolean settlementFirst,
			Runnable between) {
		clock.setInstant(CONFIRMED);
		CompletableFuture<Void> settling = new CompletableFuture<>();
		CompletableFuture<MvcTestResult> deleting = new CompletableFuture<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Runnable settle = () -> settling.completeAsync(() -> prepare(people), executor);
			Runnable delete = () -> deleting.completeAsync(() -> api.delete(deletedUserId, "/api/me"), executor);
			lockingStudy(people, () -> {
				(settlementFirst ? settle : delete).run();
				awaitWaiters(1);
				between.run();
				(settlementFirst ? delete : settle).run();
				awaitWaiters(2);
			});
			settling.orTimeout(20, TimeUnit.SECONDS).join();
			return deleting.orTimeout(20, TimeUnit.SECONDS).join();
		}
	}

	/** 스터디 행을 잠근 채 기수 준비가 기다리게 하고, {@code change}를 커밋하며 푼다. 바깥 트랜잭션이 잡은 잠금은 그대로다. */
	private void prepareWhile(ExecutorService executor, People people, Runnable change) {
		CompletableFuture<Void> preparing = new CompletableFuture<>();
		lockingStudy(people, () -> {
			preparing.completeAsync(() -> prepare(people), executor);
			awaitWaiters(1);
			change.run();
		});
		preparing.orTimeout(20, TimeUnit.SECONDS).join();
	}

	private @Nullable Void prepare(People people) {
		studySeasons.prepare(people.studyId());
		return null;
	}

	private void lockingStudy(People people, Runnable whileLocked) {
		inNewTransaction(() -> {
			jdbc.sql("select id from studybot.studies where id = :id for no key update")
				.param("id", people.studyId())
				.query(Long.class)
				.single();
			whileLocked.run();
		});
	}

	private void inNewTransaction(Runnable work) {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		transaction.executeWithoutResult(status -> work.run());
	}

	private void awaitWaiters(int count) {
		await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("") == count);
	}

}
