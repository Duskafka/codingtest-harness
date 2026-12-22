package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.JudgmentRows.Judged;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.progress.SolveToAssign;
import com.duskafka.studybot.progress.StudyDayAssignment;
import com.duskafka.studybot.progress.StudyDayRows;
import java.sql.Timestamp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.time.LocalTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 판정이 원장에 남기는 줄 (S20 만들 것 2·10, R10, 5.11): 실패의 CHARGE와 늦게 처리한 풀이의 자동 정정 REVERSAL.
 *
 * <p>기본 스터디: 서울, 기준 시각 00:00, 유예 30분, 목표 1문제, 1기 11-01~11-28, 방장과 멤버 한 명. 날 D의 판정 시각은 D+1 00:40이다.
 */
@IntegrationTest
class LedgerChargeIntegrationTest {

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final LocalDate NOV_27 = LocalDate.of(2026, 11, 27);

	private static final LocalDate NOV_29 = LocalDate.of(2026, 11, 29);

	private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);

	/** 11-20의 판정 시각. */
	private static final Instant JUDGE_NOV_20 = seoul(NOV_21, 0, 40);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch batch;

	@Autowired
	private StudyDayAssignment assignment;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private JudgmentRows judgments;

	private LedgerRows ledger;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		judgments = new JudgmentRows(jdbc);
		ledger = new LedgerRows(jdbc);
		api = new TestApi(mvc, jdbc);
	}

	// --- 판정의 CHARGE ---

	@Test
	@DisplayName("S20: 실패로 판정하면 그날 규칙의 금액으로 CHARGE가 한 줄 생기고, 성공한 사람에게는 생기지 않는다")
	void failureIsCharged() {
		LedgerStudy study = ledger.study("s20-charge", "FINE", 1500);
		rows.putMemberDay(study.studyId(), study.ownerId(), NOV_20, 1, null, null);

		judgeNov20(study);

		Judged failed = judgments.judged(study.studyId(), study.memberId(), NOV_20).orElseThrow();
		assertThat(failed.result()).isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId())).singleElement().satisfies(entry -> {
			assertThat(entry.userId()).isEqualTo(study.memberId());
			assertThat(entry.seasonId()).isEqualTo(study.seasonId());
			assertThat(entry.type()).isEqualTo("CHARGE");
			assertThat(entry.amount()).isEqualTo(1500);
			assertThat(entry.memberDayId()).isEqualTo(failed.id());
			assertThat(entry.createdBy()).as("서비스가 남긴 줄").isNull();
			assertThat(entry.createdAt()).isEqualTo(JUDGE_NOV_20);
			assertThat(entry.key()).isEqualTo("JUDGE:" + failed.id());
		});
	}

	@Test
	@DisplayName("S20: 보증금 환급 방식의 실패도 CHARGE로 남는다")
	void depositFailureIsCharged() {
		LedgerStudy study = ledger.study("s20-charge-deposit", "DEPOSIT_REFUND", 700);

		judgeNov20(study);

		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type, Entry::amount)
			.containsExactly(tuple("CHARGE", 700));
	}

	@Test
	@DisplayName("T9: 판정 배치를 두 번 실행해도, 관리자가 다시 판정해도 CHARGE는 멤버 일마다 하나다")
	void t9JudgingTwiceChargesOnce() {
		LedgerStudy study = ledger.study("s20-t9", "FINE", 1000);
		judgeNov20(study);
		assertThat(ledger.entries(study.studyId())).as("방장과 멤버").hasSize(2);

		batch.judgeStudy(study.studyId());
		judgments.setLastJudgedDay(study.studyId(), NOV_19);
		batch.judgeStudy(study.studyId());
		assertThat(rejudge(study)).isEqualTo(HttpStatus.OK.value());

		assertThat(ledger.entries(study.studyId())).as("다시 돌려도 그대로").hasSize(2);
	}

	@Test
	@DisplayName("S20: 관리자가 다시 판정해 실패가 되면 같은 규칙으로 CHARGE가 생긴다")
	void rejudgedFailureIsCharged() {
		LedgerStudy study = ledger.study("s20-rejudge", "FINE", 1200);
		judgments.setLastJudgedDay(study.studyId(), NOV_20);
		clock.setInstant(seoul(NOV_21, 12, 0));

		assertThat(rejudge(study)).isEqualTo(HttpStatus.OK.value());

		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type, Entry::amount)
			.containsExactly(tuple("CHARGE", 1200));
	}

	@Test
	@DisplayName("S20: 벌금 방식이 NONE인 날의 실패에는 CHARGE가 없다")
	void noPenaltyMeansNoCharge() {
		LedgerStudy study = ledger.study("s20-none", "NONE", 1000);

		judgeNov20(study);

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S20·R2: 기수 경계에서 규칙이 바뀌면 CHARGE는 날마다 그날 규칙의 방식·금액과 그날의 기수를 따른다")
	void chargeFollowsTheRuleOfTheDayAcrossSeasons() {
		LedgerStudy study = ledger.study("s20-boundary", "FINE", 1000);
		long secondRule = rows.addRule(study.studyId(), NOV_29, 1, LocalTime.MIDNIGHT, 30, "");
		ledger.setRulePenalty(secondRule, "DEPOSIT_REFUND", 3000);
		long secondSeason = rows.addSeason(study.studyId(), 2, NOV_29, NOV_29.plusDays(27));
		judgments.setLastJudgedDay(study.studyId(), NOV_27);
		clock.setInstant(seoul(NOV_30, 0, 40));

		batch.judgeStudy(study.studyId());

		long nov28 = judgments.judged(study.studyId(), study.memberId(), NOV_28).orElseThrow().id();
		long nov29 = judgments.judged(study.studyId(), study.memberId(), NOV_29).orElseThrow().id();
		assertThat(ledger.entries(study.studyId(), study.memberId()))
			.extracting(Entry::memberDayId, Entry::seasonId, Entry::type, Entry::amount)
			.containsExactly(tuple(nov28, study.seasonId(), "CHARGE", 1000), tuple(nov29, secondSeason, "CHARGE", 3000));
	}

	@Test
	@DisplayName("S20·R2: 벌금이 다음 기수부터 생기면 지난 기수의 실패에는 CHARGE가 없다")
	void penaltyStartingNextSeasonDoesNotChargeTheLastSeason() {
		LedgerStudy study = ledger.study("s20-boundary-none", "NONE", 1000);
		long secondRule = rows.addRule(study.studyId(), NOV_29, 1, LocalTime.MIDNIGHT, 30, "");
		ledger.setRulePenalty(secondRule, "FINE", 2000);
		long secondSeason = rows.addSeason(study.studyId(), 2, NOV_29, NOV_29.plusDays(27));
		judgments.setLastJudgedDay(study.studyId(), NOV_27);
		clock.setInstant(seoul(NOV_30, 0, 40));

		batch.judgeStudy(study.studyId());

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::seasonId, Entry::amount)
			.containsExactly(tuple(secondSeason, 2000));
	}

	// --- 자동 정정의 REVERSAL ---

	@Test
	@DisplayName("S20: S20 이전 버전으로 되돌린 동안 성공으로 정정돼 되돌림이 빠진 날은, 배포 문서의 SQL이 앱과 같은 REVERSAL을 한 번만 채운다")
	void missedReversalsAreFilledByTheRollbackSql() throws IOException {
		LedgerStudy study = ledger.study("s20-rollback", "FINE", 1300);
		judgeNov20(study);
		Entry charge = ledger.entries(study.studyId(), study.memberId()).getFirst();
		// 옛 버전은 판정만 고치고 원장을 모른다.
		jdbc.sql("""
				update studybot.member_days set result = 'SUCCESS', result_source = 'LATE_SOLVE'
				where id = :id
				""").param("id", charge.memberDayId()).update();
		List<Entry> ownerBefore = ledger.entries(study.studyId(), study.ownerId());

		String sql = Files.readString(Path.of("deploy", "db", "ledger-fill-reversals.sql"));
		jdbc.sql(sql).update();
		jdbc.sql(sql).update();

		assertThat(ledger.entries(study.studyId(), study.memberId())).hasSize(2).last().satisfies(reversal -> {
			assertThat(reversal.type()).isEqualTo("REVERSAL");
			assertThat(reversal.amount()).isEqualTo(1300);
			assertThat(reversal.seasonId()).isEqualTo(charge.seasonId());
			assertThat(reversal.memberDayId()).isEqualTo(charge.memberDayId());
			assertThat(reversal.key()).isEqualTo("LATE_SOLVE:" + charge.id());
		});
		assertThat(ledger.entries(study.studyId(), study.ownerId())).as("실패로 남은 날은 그대로").isEqualTo(ownerBefore);
	}

	@Test
	@DisplayName("S20: 확정 전에 성공으로 정정된 날은 그 뒤 기수의 정산이 확정됐어도 배포 문서의 SQL이 벌금을 되돌린다")
	void missedReversalsAreFilledAfterTheSeasonSettled() throws IOException {
		LedgerStudy study = ledger.study("s20-rollback-settled", "FINE", 1300);
		judgeNov20(study);
		Entry charge = ledger.entries(study.studyId(), study.memberId()).getFirst();
		jdbc.sql("update studybot.member_days set result = 'SUCCESS', result_source = 'LATE_SOLVE' where id = :id")
			.param("id", charge.memberDayId())
			.update();
		jdbc.sql("update studybot.seasons set status = 'CLOSED', settling_started_at = :at where id = :id")
			.param("at", Timestamp.from(JUDGE_NOV_20))
			.param("id", study.seasonId())
			.update();

		jdbc.sql(Files.readString(Path.of("deploy", "db", "ledger-fill-reversals.sql"))).update();

		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type, Entry::amount)
			.containsExactly(tuple("CHARGE", 1300), tuple("REVERSAL", 1300));
	}

	@Test
	@DisplayName("S20: 늦게 처리한 풀이로 실패가 성공이 되면 그 CHARGE와 같은 금액의 REVERSAL이 하나 생기고, 다시 처리해도 늘지 않는다")
	void lateSolveReversesTheCharge() {
		LedgerStudy study = ledger.study("s20-reversal", "FINE", 1300);
		judgeNov20(study);
		Entry charge = ledger.entries(study.studyId(), study.memberId()).getFirst();
		// CHARGE의 금액을 따르는지 보려고 판정 뒤 규칙 금액을 바꾼다 (운영에서는 바뀌지 않는다, R2).
		ledger.setPenalty(study.studyId(), "FINE", 9000);
		Instant processedAt = seoul(NOV_21, 0, 50);
		long solveId = rows.solve(study.memberId(), "BOJ", "1000", seoul(NOV_20, 23, 50));

		assign(study, solveId, "1000", processedAt);

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).hasSize(2).last().satisfies(reversal -> {
			assertThat(reversal.type()).isEqualTo("REVERSAL");
			assertThat(reversal.amount()).isEqualTo(1300);
			assertThat(reversal.seasonId()).isEqualTo(charge.seasonId());
			assertThat(reversal.memberDayId()).isEqualTo(charge.memberDayId());
			assertThat(reversal.createdAt()).isEqualTo(processedAt);
			assertThat(reversal.key()).isEqualTo("LATE_SOLVE:" + charge.id());
		});

		assign(study, solveId, "1000", processedAt);
		long another = rows.solve(study.memberId(), "BOJ", "1001", seoul(NOV_20, 23, 55));
		assign(study, another, "1001", processedAt);
		assertThat(rejudge(study)).isEqualTo(HttpStatus.OK.value());

		assertThat(ledger.entries(study.studyId(), study.memberId())).as("다시 돌려도 그대로").hasSize(2);
	}

	@Test
	@DisplayName("S20: 되돌릴 CHARGE가 없으면(벌금 방식 NONE, 면제권을 쓴 날) 정정해도 원장 줄이 생기지 않는다")
	void lateSolveWithoutChargeAddsNothing() {
		LedgerStudy none = ledger.study("s20-reversal-none", "NONE", 1000);
		judgeNov20(none);
		long noneSolve = rows.solve(none.memberId(), "BOJ", "1000", seoul(NOV_20, 23, 50));
		assign(none, noneSolve, "1000", seoul(NOV_21, 0, 50));
		assertThat(judgments.result(none.studyId(), none.memberId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(ledger.entries(none.studyId())).isEmpty();

		LedgerStudy exempt = ledger.study("s20-reversal-exempt", "FINE", 1000);
		rows.putMemberDay(exempt.studyId(), exempt.memberId(), NOV_20, 0, null, seoul(NOV_20, 9, 0));
		judgeNov20(exempt);
		assertThat(judgments.result(exempt.studyId(), exempt.memberId(), NOV_20)).isEqualTo("EXEMPT_TICKET");
		long exemptSolve = rows.solve(exempt.memberId(), "BOJ", "1000", seoul(NOV_20, 23, 50));
		assign(exempt, exemptSolve, "1000", seoul(NOV_21, 0, 50));
		assertThat(judgments.result(exempt.studyId(), exempt.memberId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(ledger.entries(exempt.studyId(), exempt.memberId())).isEmpty();
	}

	@Test
	@DisplayName("S20·R4: 정산이 확정된 기수의 날에는 늦게 처리한 풀이가 와도 원장 줄이 생기지 않는다")
	void settledSeasonGetsNoReversal() {
		LedgerStudy study = ledger.study("s20-reversal-settled", "FINE", 1000);
		judgeNov20(study);
		jdbc.sql("update studybot.seasons set status = 'CLOSED', settling_started_at = :at where id = :id")
			.param("at", Timestamp.from(JUDGE_NOV_20))
			.param("id", study.seasonId())
			.update();
		long solveId = rows.solve(study.memberId(), "BOJ", "1000", seoul(NOV_20, 23, 50));

		assign(study, solveId, "1000", seoul(NOV_21, 0, 50));

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type).containsExactly("CHARGE");
	}

	/** 11-20만 판정한다 (진행 지점을 11-19로 두고 11-21 00:40에 배치를 돌린다). */
	private void judgeNov20(LedgerStudy study) {
		judgments.setLastJudgedDay(study.studyId(), NOV_19);
		clock.setInstant(JUDGE_NOV_20);
		batch.judgeStudy(study.studyId());
	}

	/** 11-20 밤에 받은 풀이를 {@code processedAt}에 처리한다 (수신함 워커의 배정). */
	private void assign(LedgerStudy study, long solveId, String problemNo, Instant processedAt) {
		clock.setInstant(processedAt);
		Instant receivedAt = jdbc.sql("select received_at from studybot.solve_records where id = :id")
			.param("id", solveId)
			.query((rs, rowNum) -> rs.getTimestamp("received_at").toInstant())
			.single();
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> assignment
			.assign(new SolveToAssign(solveId, study.memberId(), "BOJ", problemNo, receivedAt)));
	}

	private int rejudge(LedgerStudy study) {
		return api
			.postJson(AdminUsers.adminUserId(jdbc), "/admin/studies/{id}/days/{day}/rejudge", "{}", study.studyId(), NOV_20)
			.getResponse()
			.getStatus();
	}

}
