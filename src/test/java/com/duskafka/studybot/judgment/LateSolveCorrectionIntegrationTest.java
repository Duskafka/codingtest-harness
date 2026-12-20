package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.judgment.JudgmentRows.Judged;
import com.duskafka.studybot.progress.SolveToAssign;
import com.duskafka.studybot.progress.StudyDayAssignment;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.StudyDaySolveRow;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import com.duskafka.studybot.progress.persistence.MemberDayRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S18 수용 기준: 늦게 처리된 풀이의 자동 정정 (R4 '늦게 처리된 풀이', R9, R14, 5.5, 5.13, 사람이 정함 2026-12-17·18 PR #100).
 *
 * <p>워커·관리자 재처리가 부르는 push 배정({@link StudyDayAssignment#assign})을 판정 배치 뒤에 직접 부른다. 판정 배치는 실제 것을 돌려
 * {@code judged_at}이 판정 시각으로 남게 한다.
 *
 * <p>기본 스터디: 서울, 기준 시각 00:00, 유예 30분, 목표 1문제, 1기 11-01~11-28. 11-20의 판정 시각은 11-21 00:40이다.
 */
@IntegrationTest
class LateSolveCorrectionIntegrationTest {

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final Instant JUDGE_AT = seoul(NOV_21, 0, 40);

	private static final Instant PROCESSED_AT = seoul(NOV_21, 0, 50);

	private static final Instant IN_GRACE = seoul(NOV_21, 0, 29);

	private static final Instant LATE_EVENING = seoul(NOV_20, 23, 50);

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch batch;

	@Autowired
	private StudyDayAssignment assignment;

	@Autowired
	private MemberDayRepository memberDays;

	@Autowired
	private MeterRegistry meterRegistry;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private JudgmentRows judgments;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		judgments = new JudgmentRows(jdbc);
	}

	// --- 유예 안에 받은 풀이 ---

	@Test
	@DisplayName("S18: 유예 안에 받은 풀이를 전날 판정 뒤 처리할 때 전날이 성공으로 판정됐으면 오늘로 가고 전날은 그대로다")
	void graceSolveAfterPreviousDaySucceededGoesToToday() {
		Member member = member("s18-prev-success");
		long earlier = rows.solve(member.userId, "BOJ", "1001", seoul(NOV_20, 10, 0));
		assign(earlier, member.userId, "1001", seoul(NOV_20, 10, 0), seoul(NOV_20, 10, 0));
		judgeNov20(member);
		assertThat(result(member, NOV_20)).isEqualTo("SUCCESS");

		processLate(member, "1000", IN_GRACE);

		assertThat(daysOf(member, "1000")).containsExactly(NOV_21);
		Judged nov20 = judged(member, NOV_20);
		assertThat(nov20.result()).isEqualTo("SUCCESS");
		assertThat(nov20.resultSource()).isEqualTo("BATCH");
		assertThat(nov20.solvedCount()).isEqualTo(1);
	}

	@Test
	@DisplayName("S18: 유예 안에 받은 풀이를 전날 판정 뒤 처리할 때 전날이 면제권으로 면제됐으면 오늘로 가고 전날은 그대로다")
	void graceSolveAfterPreviousDayExemptedGoesToToday() {
		Member member = member("s18-prev-ticket");
		rows.putMemberDay(member.study.studyId(), member.userId, NOV_20, 0, null, seoul(NOV_20, 9, 0));
		judgeNov20(member);
		assertThat(result(member, NOV_20)).isEqualTo("EXEMPT_TICKET");

		processLate(member, "1000", IN_GRACE);

		assertThat(daysOf(member, "1000")).containsExactly(NOV_21);
		assertThat(judged(member, NOV_20).result()).isEqualTo("EXEMPT_TICKET");
		assertThat(judged(member, NOV_20).solvedCount()).isZero();
	}

	@Test
	@DisplayName("S18: 전날이 판정 대상이 아니면(가입한 다음 날부터 판정) 유예 안에 받은 늦은 풀이는 오늘로 간다")
	void graceSolveWhenPreviousDayIsNotJudgedGoesToToday() {
		long userId = rows.newUser("s18-prev-not-target");
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, NOV_1, NOV_28);
		rows.join(studyId, userId, seoul(NOV_20, 10, 0), NOV_21);
		judgments.setLastJudgedDay(studyId, NOV_19);
		clock.setInstant(JUDGE_AT);
		batch.judgeStudy(studyId);
		long solveId = rows.solve(userId, "BOJ", "1000", IN_GRACE);

		assign(solveId, userId, "1000", IN_GRACE, PROCESSED_AT);

		assertThat(rows.studyDaySolves(studyId, userId)).extracting(StudyDaySolveRow::studyDay).containsExactly(NOV_21);
	}

	// --- 다시 판정 ---

	@Test
	@DisplayName("S18: 면제권을 쓴 날 본 구간에 받은 풀이를 판정 뒤 처리하면 그날이 성공으로 바뀌고 면제권이 돌아온다")
	void lateSolveOnExemptedDayReturnsTheExemption() {
		Member member = member("s18-ticket-day");
		rows.putMemberDay(member.study.studyId(), member.userId, NOV_20, 0, null, seoul(NOV_20, 9, 0));
		judgeNov20(member);
		assertThat(result(member, NOV_20)).isEqualTo("EXEMPT_TICKET");
		assertThat(usedExemptions(member)).isEqualTo(1);

		processLate(member, "1000", LATE_EVENING);

		Judged nov20 = judged(member, NOV_20);
		assertThat(nov20.result()).isEqualTo("SUCCESS");
		assertThat(nov20.resultSource()).isEqualTo("LATE_SOLVE");
		assertThat(nov20.judgedAt()).isEqualTo(JUDGE_AT);
		assertThat(usedExemptions(member)).as("성공한 날의 면제권은 돌아온다 (R8)").isZero();
	}

	@Test
	@DisplayName("S18: 쉬는 날 본 구간에 받은 풀이를 판정 뒤 처리하면 그날로 세지만 결과는 쉬는 날 면제 그대로다")
	void lateSolveOnRestDayKeepsRestExemption() {
		long userId = rows.newUser("s18-rest-day");
		// 2026-11-20은 금요일이다.
		TestStudy study = rows.standardStudy(userId, SEOUL, LocalTime.MIDNIGHT, 30, "FRIDAY");
		Member member = new Member(userId, study);
		judgments.setLastJudgedDay(study.studyId(), NOV_19);
		judgeNov20(member);
		assertThat(result(member, NOV_20)).isEqualTo("EXEMPT_REST");

		processLate(member, "1000", LATE_EVENING);

		Judged nov20 = judged(member, NOV_20);
		assertThat(nov20.result()).isEqualTo("EXEMPT_REST");
		assertThat(nov20.resultSource()).isEqualTo("BATCH");
		assertThat(nov20.solvedCount()).isEqualTo(1);
		assertThat(daysOf(member, "1000")).containsExactly(NOV_20);
	}

	@Test
	@DisplayName("S18: 목표가 2문제인 날 늦은 풀이 1개로는 실패 그대로다 (센 수만 오른다)")
	void lateSolveBelowGoalKeepsFailure() {
		Member member = member("s18-goal-two");
		jdbc.sql("update studybot.study_rules set daily_goal = 2 where study_id = :studyId")
			.param("studyId", member.study.studyId())
			.update();
		judgeNov20(member);
		Judged judged = judged(member, NOV_20);
		assertThat(judged.result()).isEqualTo("FAIL");

		processLate(member, "1000", LATE_EVENING);

		Judged after = judged(member, NOV_20);
		assertThat(after.result()).isEqualTo("FAIL");
		assertThat(after.resultSource()).isEqualTo("BATCH");
		assertThat(after.solvedCount()).isEqualTo(1);
		assertThat(after.version()).isGreaterThan(judged.version());
	}

	@Test
	@DisplayName("S18: 자동 정정은 정정 지표에 출처 LATE_SOLVE로 센다 (판정 정정률에서 이의 정정과 나눠 보게, 10.1)")
	void correctionIsCountedBySource() {
		Member member = member("s18-metric");
		judgeNov20(member);
		double before = corrections("FAIL", "SUCCESS");

		processLate(member, "1000", LATE_EVENING);

		assertThat(corrections("FAIL", "SUCCESS") - before).isEqualTo(1.0);
	}

	// --- 정산 확정 기수 ---

	@Test
	@DisplayName("S18: 배정할 날이 정산이 확정된 기수의 날이면 판정은 그대로이고 풀이는 어느 날에도 세지 않는다 (기록은 남음)")
	void lateSolveInSettledSeasonIsNotCounted() {
		Member member = member("s18-settled");
		judgeNov20(member);
		Judged judged = judged(member, NOV_20);
		jdbc.sql("update studybot.seasons set status = 'CLOSED', settling_started_at = :settlingStartedAt where id = :id")
			.param("settlingStartedAt", java.sql.Timestamp.from(JUDGE_AT))
			.param("id", member.study.seasonId())
			.update();

		long solveId = processLate(member, "1000", IN_GRACE);

		Judged after = judged(member, NOV_20);
		assertThat(after.result()).isEqualTo("FAIL");
		assertThat(after.solvedCount()).isZero();
		assertThat(after.version()).isEqualTo(judged.version());
		assertThat(rows.studyDaySolves(member.study.studyId(), member.userId)).as("오늘로도 보내지 않는다").isEmpty();
		assertThat(rows.solveRecord(solveId).status()).isEqualTo("CONFIRMED");
	}

	@Test
	@DisplayName("S18: 배정이 기수 상태를 읽고 멤버 일 잠금을 기다리는 사이 정산이 확정되면 판정을 고치지 않고 세지 않는다")
	void seasonSettledWhileWaitingForMemberDayLockIsNotCorrected() throws Exception {
		Member member = member("s18-settled-race");
		judgeNov20(member);
		Judged judged = judged(member, NOV_20);
		long solveId = rows.solve(member.userId, "BOJ", "1000", IN_GRACE);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<?> blocker = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
				jdbc.sql("select id from studybot.member_days where id = :id for update")
					.param("id", judged.id())
					.query(Long.class)
					.single();
				locked.countDown();
				awaitQuietly(release);
			}));
			assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
			long waitingBefore = waitingOnLock();
			Future<?> late = executor.submit(() -> assign(solveId, member.userId, "1000", IN_GRACE, PROCESSED_AT));
			await().atMost(Duration.ofSeconds(10))
				.alias("늦은 풀이의 배정이 기수 상태를 읽은 뒤 전날 멤버 일 잠금을 기다린다")
				.until(() -> waitingOnLock() > waitingBefore);
			jdbc.sql("update studybot.seasons set status = 'CLOSED', settling_started_at = :settlingStartedAt where id = :id")
				.param("settlingStartedAt", java.sql.Timestamp.from(JUDGE_AT))
				.param("id", member.study.seasonId())
				.update();
			release.countDown();
			blocker.get(20, TimeUnit.SECONDS);
			late.get(20, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}

		Judged after = judged(member, NOV_20);
		assertThat(after.result()).isEqualTo("FAIL");
		assertThat(after.resultSource()).isEqualTo("BATCH");
		assertThat(after.solvedCount()).isZero();
		assertThat(after.version()).isEqualTo(judged.version());
		assertThat(rows.studyDaySolves(member.study.studyId(), member.userId)).as("오늘로도 보내지 않는다").isEmpty();
	}

	@Test
	@DisplayName("S18: 정산이 확정된 기수라도 판정하지 않는 날(가입 당일)에 받은 풀이는 늦게 처리해도 R4대로 그날 센다 (사람이 정함 2026-12-20)")
	void lateSolveOnUnjudgedDayInSettledSeasonIsCounted() {
		long userId = rows.newUser("s18-settled-joining-day");
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		long seasonId = rows.addSeason(studyId, 1, NOV_1, NOV_28);
		rows.join(studyId, userId, seoul(NOV_20, 10, 0), NOV_21);
		jdbc.sql("update studybot.seasons set status = 'CLOSED', settling_started_at = :settlingStartedAt where id = :id")
			.param("settlingStartedAt", java.sql.Timestamp.from(seoul(NOV_28.plusDays(1), 0, 40)))
			.param("id", seasonId)
			.update();
		Instant receivedAt = seoul(NOV_20, 15, 0);
		long solveId = rows.solve(userId, "BOJ", "1000", receivedAt);

		assign(solveId, userId, "1000", receivedAt, seoul(NOV_28.plusDays(5), 12, 0));

		assertThat(rows.studyDaySolves(studyId, userId)).extracting(StudyDaySolveRow::studyDay).containsExactly(NOV_20);
		assertThat(rows.solvedCount(studyId, userId, NOV_20)).isEqualTo(1);
		assertThat(judgments.judged(studyId, userId, NOV_20).orElseThrow().result()).as("판정하지 않는 날").isNull();
	}

	// --- 받은 시각의 멤버십 ---

	@Test
	@DisplayName("S18: 받은 뒤 처리하기 전에 탈퇴했어도 받은 시각에 멤버였으면 센다. 그 사이 판정이 있었으면 그날을 다시 판정한다")
	void memberWhoLeftAfterReceiptIsCorrected() {
		Member member = member("s18-left-judged");
		rows.leave(member.study.membershipId(), seoul(NOV_20, 23, 55));
		judgeNov20(member);
		assertThat(result(member, NOV_20)).as("탈퇴한 날까지 판정한다 (R14)").isEqualTo("FAIL");

		processLate(member, "1000", LATE_EVENING);

		assertThat(daysOf(member, "1000")).containsExactly(NOV_20);
		assertThat(judged(member, NOV_20).result()).isEqualTo("SUCCESS");
		assertThat(judged(member, NOV_20).resultSource()).isEqualTo("LATE_SOLVE");
	}

	@Test
	@DisplayName("S18: 받은 뒤 처리하기 전에 탈퇴했고 그 사이 판정이 없었으면 그날로 세고, 판정 때 센다")
	void memberWhoLeftAfterReceiptIsCountedAtJudgment() {
		Member member = member("s18-left-unjudged");
		Instant receivedAt = seoul(NOV_20, 15, 0);
		rows.leave(member.study.membershipId(), seoul(NOV_20, 16, 0));
		long solveId = rows.solve(member.userId, "BOJ", "1000", receivedAt);

		assign(solveId, member.userId, "1000", receivedAt, seoul(NOV_20, 16, 5));

		assertThat(daysOf(member, "1000")).containsExactly(NOV_20);
		assertThat(rows.solvedCount(member.study.studyId(), member.userId, NOV_20)).isEqualTo(1);
		judgeNov20(member);
		assertThat(result(member, NOV_20)).isEqualTo("SUCCESS");
		assertThat(judged(member, NOV_20).resultSource()).isEqualTo("BATCH");
	}

	@Test
	@DisplayName("S18: 받은 시각에는 멤버가 아니었으면(받은 뒤 가입) 처리할 때 멤버여도 세지 않는다")
	void memberWhoJoinedAfterReceiptIsNotCounted() {
		long userId = rows.newUser("s18-joined-later");
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, NOV_1, NOV_28);
		Instant receivedAt = seoul(NOV_20, 15, 0);
		rows.join(studyId, userId, seoul(NOV_20, 15, 30), NOV_21);
		long solveId = rows.solve(userId, "BOJ", "1000", receivedAt);

		assign(solveId, userId, "1000", receivedAt, seoul(NOV_20, 16, 0));

		assertThat(rows.studyDaySolves(studyId, userId)).isEmpty();
	}

	// --- 도우미 ---

	private Member member(String login) {
		long userId = rows.newUser(login);
		TestStudy study = rows.standardStudy(userId);
		judgments.setLastJudgedDay(study.studyId(), NOV_19);
		return new Member(userId, study);
	}

	private void judgeNov20(Member member) {
		clock.setInstant(JUDGE_AT);
		batch.judgeStudy(member.study.studyId());
	}

	/** 그 시각에 받은 풀이를 판정 뒤({@link #PROCESSED_AT})에 배정한다. 풀이 기록 ID를 돌려준다. */
	private long processLate(Member member, String problemNo, Instant receivedAt) {
		long solveId = rows.solve(member.userId, "BOJ", problemNo, receivedAt);
		assign(solveId, member.userId, problemNo, receivedAt, PROCESSED_AT);
		return solveId;
	}

	private void assign(long solveId, long userId, String problemNo, Instant receivedAt, Instant processedAt) {
		clock.setInstant(processedAt);
		new TransactionTemplate(transactionManager).executeWithoutResult(
				status -> assignment.assign(new SolveToAssign(solveId, userId, "BOJ", problemNo, receivedAt)));
	}

	private List<LocalDate> daysOf(Member member, String problemNo) {
		return rows.studyDaySolves(member.study.studyId(), member.userId)
			.stream()
			.filter(row -> row.problemNo().equals(problemNo))
			.map(StudyDaySolveRow::studyDay)
			.toList();
	}

	private Judged judged(Member member, LocalDate day) {
		return judgments.judged(member.study.studyId(), member.userId, day).orElseThrow();
	}

	private String result(Member member, LocalDate day) {
		return judgments.result(member.study.studyId(), member.userId, day);
	}

	private long usedExemptions(Member member) {
		return memberDays.countUsedExemptions(member.study.studyId(), member.userId, NOV_1, NOV_28);
	}

	private double corrections(String from, String to) {
		Counter counter = meterRegistry.find("studybot.judgment.corrected")
			.tags("source", "LATE_SOLVE", "from", from, "to", to)
			.counter();
		return counter == null ? 0 : counter.count();
	}

	/** 행 잠금을 기다리는 연결 수 (pg_stat_activity). */
	private long waitingOnLock() {
		return jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and wait_event_type = 'Lock'
				""").query(Long.class).single();
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("잠금을 풀라는 신호가 오지 않았다");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private record Member(long userId, TestStudy study) {
	}

}
