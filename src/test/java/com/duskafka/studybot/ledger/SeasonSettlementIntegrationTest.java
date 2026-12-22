package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.SettlementRows.Row;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
import tools.jackson.databind.JsonNode;

/**
 * 기수 정산 스냅샷 (S21 만들 것 1, R13, 5.13). 기수의 마지막 날을 판정해 정산 중이 된 뒤 72시간이 지나 정산이 확정될 때(종료) 남긴다.
 *
 * <p>1기는 11-01~11-28이다. 마지막 날의 판정 시각은 11-29 00:40이고, 그때 판정하면 확정은 12-02 00:40이다.
 */
@IntegrationTest
class SeasonSettlementIntegrationTest {

	private static final LocalDate NOV_29 = LocalDate.of(2026, 11, 29);

	private static final Instant LAST_DAY_JUDGED = seoul(NOV_29, 0, 40);

	private static final Instant CONFIRMED = seoul(LocalDate.of(2026, 12, 2), 0, 40);

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch judgment;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private LedgerRows ledger;

	private SettlementRows settlements;

	@BeforeEach
	void setUp() {
		ledger = new LedgerRows(jdbc);
		settlements = new SettlementRows(jdbc);
	}

	@Test
	@DisplayName("S21: 기수 스냅샷은 정산이 확정되기 전(이의 기간 72시간 안)에는 없고, 확정될 때 하나 만들어진다")
	void madeWhenTheSeasonIsConfirmed() {
		LedgerStudy study = studyOnLastDay("FINE");
		judgeAt(study, LAST_DAY_JUDGED);
		judgeAt(study, CONFIRMED.minusSeconds(1));
		assertThat(settlements.ofStudy(study.studyId())).isEmpty();

		judgeAt(study, CONFIRMED);
		judgeAt(study, CONFIRMED.plusSeconds(600));

		assertThat(settlements.ofStudy(study.studyId())).singleElement().satisfies(row -> {
			assertThat(row.periodType()).isEqualTo("SEASON");
			assertThat(row.periodStart()).isEqualTo(NOV_1);
			assertThat(row.periodEnd()).isEqualTo(NOV_28);
			assertThat(row.createdAt()).isEqualTo(CONFIRMED);
			assertThat(row.json().path("seasonSeq").asInt()).isEqualTo(1);
			assertThat(row.json().path("previousPeriodStart").isNull()).isTrue();
		});
	}

	@Test
	@DisplayName("S21: 기수 스냅샷에는 그 기수의 원장만 들어간다. 다음 기수의 벌금은 빠지고 변동은 없다")
	void onlyThatSeasonsLedger() {
		LedgerStudy study = studyOnLastDay("FINE");
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_1, 3000);

		// 11/28(1기 마지막 날)과 11/29~12/1(2기)을 판정한다. 아무도 풀지 않아 날마다 1,000원이다
		judgeAt(study, LAST_DAY_JUDGED);
		judgeAt(study, CONFIRMED);
		judgeAt(study, CONFIRMED.plusSeconds(600));

		Row row = settlements.ofStudy(study.studyId(), "SEASON").getFirst();
		JsonNode member = row.member(study.memberId());
		assertThat(member.path("amountOwed").asLong()).isEqualTo(4000);
		assertThat(member.path("amountRefundable").isNull()).isTrue();
		assertThat(member.path("change").isNull()).isTrue();
		assertThat(member.path("seasons")).hasSize(1);
		assertThat(row.member(study.ownerId()).path("amountOwed").asLong()).isEqualTo(1000);
	}

	@Test
	@DisplayName("S21: 확정과 겹친 벌금 되돌림은 확정이 기다렸다가 기수 스냅샷에 담는다. 빠진 채 남지 않는다 (R4, R10)")
	void waitsForAReversalInProgress() throws Exception {
		LedgerStudy study = studyOnLastDay("FINE");
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_1, 3000);
		judgeAt(study, LAST_DAY_JUDGED);
		clock.setInstant(CONFIRMED);

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<?> confirming = new TransactionTemplate(transactionManager).execute(status -> {
				// 늦은 풀이 정정이 하는 대로 기수 행을 FOR SHARE로 잡고 되돌린다 (SeasonRepository#lockSettled)
				jdbc.sql("select id from studybot.seasons where id = :id for share")
					.param("id", study.seasonId())
					.query(Long.class)
					.single();
				settlements.reverse(study.studyId(), study.seasonId(), study.memberId(), NOV_1, 3000);
				Future<?> run = executor.submit(() -> judgment.judgeStudy(study.studyId()));
				await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("update studybot.seasons") == 1);
				return run;
			});
			confirming.get(30, TimeUnit.SECONDS);
		}

		JsonNode member = settlements.ofStudy(study.studyId(), "SEASON").getFirst().member(study.memberId());
		assertThat(member.path("amountOwed").asLong()).as("11/28 하루치만 남는다").isEqualTo(1000);
		assertThat(member.path("seasons").path(0).path("reversed").asLong()).isEqualTo(3000);
	}

	@Test
	@DisplayName("S21: 보증금 기수는 돌려받을 돈을 남긴다")
	void depositSeason() {
		LedgerStudy study = studyOnLastDay("DEPOSIT_REFUND");
		judgeAt(study, LAST_DAY_JUDGED);
		judgeAt(study, CONFIRMED);

		JsonNode member = settlements.ofStudy(study.studyId(), "SEASON").getFirst().member(study.memberId());
		assertThat(member.path("amountRefundable").asLong()).isEqualTo(-1000);
		assertThat(member.path("amountOwed").isNull()).isTrue();
	}

	@Test
	@DisplayName("S21: 벌금 방식이 '없음'인 기수와 배포 전에 이미 확정된 기수는 스냅샷을 만들지 않는다 (사람이 정함 2026-12-22)")
	void noSnapshotForNoPenaltyOrAlreadyClosedSeason() {
		LedgerStudy none = studyOnLastDay("NONE");
		judgeAt(none, LAST_DAY_JUDGED);
		judgeAt(none, CONFIRMED);
		LedgerStudy closedBefore = studyOnLastDay("FINE");
		judgeAt(closedBefore, LAST_DAY_JUDGED);
		jdbc.sql("update studybot.seasons set status = 'CLOSED' where id = :id")
			.param("id", closedBefore.seasonId())
			.update();
		judgeAt(closedBefore, CONFIRMED);

		assertThat(settlements.ofStudy(none.studyId())).isEmpty();
		assertThat(settlements.ofStudy(closedBefore.studyId())).isEmpty();
	}

	/** 1기 마지막 날(11/28)만 남기고 모두 판정한 스터디. */
	private LedgerStudy studyOnLastDay(String penaltyType) {
		LedgerStudy study = ledger.study("s21-season", penaltyType, 1000);
		settlements.setLastJudgedDay(study.studyId(), NOV_28.minusDays(1));
		return study;
	}

	private void judgeAt(LedgerStudy study, Instant now) {
		clock.setInstant(now);
		judgment.judgeStudy(study.studyId());
	}

}
