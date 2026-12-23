package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.duskafka.studybot.judgment.JudgmentRows.SeasonRow;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.SettlementRows.Row;
import com.duskafka.studybot.ledger.settlement.WeeklySettlementBatch;
import com.duskafka.studybot.study.JudgingDays;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

/**
 * 닫히는 날의 판정과 기수·정산 (S23 만들 것 3, R13, R14, 5.10, 5.13, 사람이 정함 2026-12-17 PR #100, 2026-12-23 S23 세션).
 */
class StudyClosingJudgmentIntegrationTest extends StudyClosingTestSupport {

	/** 닫힌 뒤 72시간. */
	private static final Instant CONFIRMED = JUDGE_AT.plus(Duration.ofHours(72));

	@Autowired
	private JudgingDays judgingDays;

	@Autowired
	private WeeklySettlementBatch weeklySettlement;

	@Test
	@DisplayName("S23: 닫히는 날의 판정 시각까지는 ACTIVE이고, 그날을 판정하면 CLOSED가 된다. 기수는 그날을 마지막 날로 정산 중이 된다")
	void closesWhenTheClosingDayIsJudged() {
		LedgerStudy study = study("s23-close", "FINE");
		push(study.ownerId(), "1000", seoul(NOV_20, 9, 0));
		close(study);

		judgeAt(study, JUDGE_AT.minusSeconds(1));
		assertThat(status(study.studyId())).isEqualTo("ACTIVE");
		assertThat(judgments.lastJudgedDay(study.studyId())).isEqualTo(NOV_19);

		judgeAt(study, JUDGE_AT);
		assertThat(status(study.studyId())).isEqualTo("CLOSED");
		assertThat(judgments.lastJudgedDay(study.studyId())).isEqualTo(NOV_20);
		assertThat(judgments.result(study.studyId(), study.ownerId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("FAIL");
		assertThat(judgments.seasons(study.studyId()))
			.extracting(SeasonRow::seq, SeasonRow::startDay, SeasonRow::endDay, SeasonRow::status,
					SeasonRow::settlingStartedAt)
			.containsExactly(tuple(1, NOV_1, NOV_20, "SETTLING", JUDGE_AT), tuple(2, NOV_29, DEC_26, "CANCELLED", null));
	}

	@Test
	@DisplayName("S23: 닫힌 다음 날부터는 판정하지 않고, 취소한 다음 기수의 시작일이 지나도 시작하지 않는다")
	void nothingIsJudgedAfterClosing() {
		LedgerStudy study = closedStudy("s23-after-close", "FINE");
		long charges = ledger.entries(study.studyId()).size();

		judgeAt(study, seoul(NOV_22, 0, 40));
		judgeAt(study, seoul(DEC_26, 12, 0));

		assertThat(judgments.lastJudgedDay(study.studyId())).isEqualTo(NOV_20);
		assertThat(judgments.judged(study.studyId(), study.memberId(), NOV_21)).isEmpty();
		assertThat(ledger.entries(study.studyId())).hasSize((int) charges);
		assertThat(judgments.seasons(study.studyId())).extracting(SeasonRow::seq, SeasonRow::status)
			.containsExactly(tuple(1, "CLOSED"), tuple(2, "CANCELLED"));
	}

	@Test
	@DisplayName("S23: 판정 배치를 두 번 돌려도 닫기·기수 전환·벌금·결과 알림은 한 번이다")
	void runningTwiceClosesOnce() {
		LedgerStudy study = closedStudy("s23-twice", "FINE");
		var seasons = judgments.seasons(study.studyId());
		var entries = ledger.entries(study.studyId());

		judgeAt(study, JUDGE_AT.plusSeconds(600));

		assertThat(status(study.studyId())).isEqualTo("CLOSED");
		assertThat(judgments.seasons(study.studyId())).as("정산을 시작한 시각도 그대로").isEqualTo(seasons);
		assertThat(ledger.entries(study.studyId())).isEqualTo(entries).hasSize(2);
		assertThat(notifications.ofStudy(study.studyId(), "DAILY_RESULT")).hasSize(1);
	}

	@Test
	@DisplayName("S23 (R13): 닫힌 스터디의 기수도 72시간 뒤에 확정되고 기수 정산이 한 번 남는다. 확정될 때까지만 배치 목록에 있다")
	void seasonIsConfirmedAfterClosing() {
		LedgerStudy study = closedStudy("s23-confirm", "FINE");
		assertThat(judgingDays.activeStudyIds()).contains(study.studyId());

		judgeAt(study, CONFIRMED.minusSeconds(1));
		assertThat(season(study.studyId(), 1).status()).isEqualTo("SETTLING");
		assertThat(settlements.ofStudy(study.studyId(), "SEASON")).isEmpty();

		judgeAt(study, CONFIRMED);
		judgeAt(study, CONFIRMED.plusSeconds(600));

		assertThat(season(study.studyId(), 1).status()).isEqualTo("CLOSED");
		assertThat(settlements.ofStudy(study.studyId(), "SEASON")).singleElement().satisfies(row -> {
			assertThat(row.periodStart()).isEqualTo(NOV_1);
			assertThat(row.periodEnd()).isEqualTo(NOV_20);
			assertThat(row.member(study.memberId()).path("amountOwed").asLong()).isEqualTo(FINE);
		});
		assertThat(judgingDays.activeStudyIds()).doesNotContain(study.studyId());
	}

	@Test
	@DisplayName("S23: 배치 전체 실행({@code run})도 닫힌 스터디의 기수를 확정한다")
	void fullRunConfirmsClosedStudies() {
		LedgerStudy study = closedStudy("s23-full-run", "FINE");
		clock.setInstant(CONFIRMED);

		// 오류 수는 보지 않는다. 전체 실행은 같은 DB에 다른 테스트가 규칙 없이 남긴 스터디까지 센다.
		batch.run();

		assertThat(season(study.studyId(), 1).status()).isEqualTo("CLOSED");
	}

	@Test
	@DisplayName("S23: 기수 마지막 날에 닫으면 기수의 끝 날짜는 그대로이고 다음 기수만 시작하지 않는다")
	void closingOnTheLastDayOfTheSeason() {
		LedgerStudy study = study("s23-last-day", "NONE");
		judgments.setLastJudgedDay(study.studyId(), NOV_28.minusDays(1));
		clock.setInstant(seoul(NOV_28, 20, 0));
		close(study);

		judgeAt(study, seoul(NOV_29, 0, 40));

		assertThat(status(study.studyId())).isEqualTo("CLOSED");
		assertThat(judgments.seasons(study.studyId())).extracting(SeasonRow::seq, SeasonRow::endDay, SeasonRow::status)
			.containsExactly(tuple(1, NOV_28, "SETTLING"), tuple(2, DEC_26, "CANCELLED"));
	}

	@Test
	@DisplayName("S23: 1기가 시작하기 전에 닫으면 아무도 판정하지 않고 닫힌다. 1기 시작일이 지나도 판정하지 않는다")
	void closingBeforeTheFirstSeason() {
		LedgerStudy study = study("s23-before-first", "FINE");
		judgments.setLastJudgedDay(study.studyId(), null);
		jdbc.sql("update studybot.seasons set start_day = :start, status = 'SCHEDULED' where id = :id")
			.param("start", NOV_22)
			.param("id", study.seasonId())
			.update();
		close(study);

		judgeAt(study, JUDGE_AT);
		assertThat(status(study.studyId())).isEqualTo("CLOSED");
		judgeAt(study, seoul(NOV_22.plusDays(2), 0, 40));

		assertThat(judgments.judgedRows(study.studyId(), study.memberId())).isEmpty();
		assertThat(judgments.seasons(study.studyId())).extracting(SeasonRow::seq, SeasonRow::status)
			.containsExactly(tuple(1, "CANCELLED"));
		assertThat(judgingDays.activeStudyIds()).doesNotContain(study.studyId());
	}

	@Test
	@DisplayName("S23 (5.10): 배치가 며칠 멈췄다 돌아도 닫히는 날까지만 차례로 판정하고 닫는다")
	void catchUpStopsAtTheClosingDay() {
		LedgerStudy study = study("s23-catch-up", "FINE");
		judgments.setLastJudgedDay(study.studyId(), NOV_19.minusDays(1));
		close(study);

		judgeAt(study, seoul(NOV_22.plusDays(3), 1, 0));

		assertThat(status(study.studyId())).isEqualTo("CLOSED");
		assertThat(judgments.lastJudgedDay(study.studyId())).isEqualTo(NOV_20);
		assertThat(judgments.judgedRows(study.studyId(), study.memberId())).extracting(JudgmentRows.Judged::studyDay)
			.containsExactly(NOV_19, NOV_20);
	}

	@Test
	@DisplayName("S23 (5.13): 서버가 오래 꺼져 기수 행이 오늘까지 없을 때 닫아도 오늘을 담은 기수가 오늘 끝난다")
	void closingWhenSeasonRowsAreBehind() {
		LedgerStudy study = study("s23-behind", "FINE");
		LocalDate dec1 = LocalDate.of(2026, 12, 1);
		clock.setInstant(seoul(dec1, 10, 0));
		close(study);

		judgeAt(study, seoul(dec1.plusDays(1), 0, 40));

		assertThat(status(study.studyId())).isEqualTo("CLOSED");
		assertThat(judgments.result(study.studyId(), study.memberId(), dec1)).isEqualTo("FAIL");
		assertThat(judgments.seasons(study.studyId()))
			.extracting(SeasonRow::seq, SeasonRow::startDay, SeasonRow::endDay, SeasonRow::status)
			.containsExactly(tuple(1, NOV_1, NOV_28, "SETTLING"), tuple(2, NOV_29, dec1, "SETTLING"),
					tuple(3, DEC_26.plusDays(1), LocalDate.of(2027, 1, 23), "CANCELLED"));
	}

	@Test
	@DisplayName("S23: 예약을 취소하면 그날을 판정해도 닫히지 않고 다음 날과 다음 기수로 이어진다")
	void cancelledClosingKeepsTheStudyRunning() {
		LedgerStudy study = study("s23-cancel", "FINE");
		close(study);
		judgeAt(study, seoul(NOV_20, 12, 0));
		assertThat(api.delete(study.ownerId(), "/api/studies/{id}/closing", study.studyId())).hasStatus(HttpStatus.OK);

		judgeAt(study, seoul(NOV_22, 0, 40));

		assertThat(status(study.studyId())).isEqualTo("ACTIVE");
		assertThat(judgments.lastJudgedDay(study.studyId())).isEqualTo(NOV_21);
		assertThat(judgments.seasons(study.studyId())).extracting(SeasonRow::seq, SeasonRow::endDay, SeasonRow::status)
			.containsExactly(tuple(1, NOV_28, "ACTIVE"), tuple(2, DEC_26, "SCHEDULED"));
		judgeAt(study, seoul(NOV_29, 0, 40));
		assertThat(season(study.studyId(), 2).status()).isEqualTo("ACTIVE");
	}

	@Test
	@DisplayName("S23 (5.11): 닫힌 다음 월요일 09:00에 마지막 주의 주간 정산을 한 번 만들고 알린다. 그다음 주부터는 만들지 않는다 (사람이 정함 2026-12-23)")
	void lastWeekIsSettled() {
		LedgerStudy study = closedStudy("s23-week", "FINE");
		clock.setInstant(seoul(LocalDate.of(2026, 11, 23), 8, 59));
		assertThat(weeklySettlement.settleStudy(study.studyId())).as("11-15가 끝난 주는 닫히기 전 주라 지금 만들어도 된다").isTrue();

		clock.setInstant(seoul(LocalDate.of(2026, 11, 23), 9, 0));
		weeklySettlement.run();
		assertThat(weeklySettlement.settleStudy(study.studyId())).isFalse();

		Row last = settlements.ofStudy(study.studyId(), "WEEK").getLast();
		assertThat(settlements.ofStudy(study.studyId(), "WEEK")).hasSize(2);
		assertThat(last.periodStart()).isEqualTo(LocalDate.of(2026, 11, 16));
		assertThat(last.periodEnd()).isEqualTo(NOV_22);
		assertThat(last.member(study.memberId()).path("amountOwed").asLong()).isEqualTo(FINE);
		assertThat(notifications.ofStudy(study.studyId(), "WEEKLY_SETTLEMENT")).hasSize(2);

		clock.setInstant(seoul(LocalDate.of(2026, 11, 30), 9, 0));
		weeklySettlement.run();
		assertThat(weeklySettlement.settleStudy(study.studyId())).isFalse();
		assertThat(settlements.ofStudy(study.studyId(), "WEEK")).hasSize(2);
	}

	@Test
	@DisplayName("S23: 1기가 시작하기 전에 닫힌 스터디는 주간 정산이 없다")
	void neverStartedStudyHasNoWeeklySettlement() {
		LedgerStudy study = study("s23-week-none", "FINE");
		judgments.setLastJudgedDay(study.studyId(), null);
		jdbc.sql("update studybot.seasons set start_day = :start, status = 'SCHEDULED' where id = :id")
			.param("start", NOV_22)
			.param("id", study.seasonId())
			.update();
		close(study);
		judgeAt(study, JUDGE_AT);

		clock.setInstant(seoul(LocalDate.of(2026, 11, 23), 9, 0));

		assertThat(weeklySettlement.settleStudy(study.studyId())).isFalse();
	}

	@Test
	@DisplayName("S23 (R14 예외, 5.16): 닫기를 예약한 혼자 남은 방장이 계정을 삭제하면 바로 닫히고 남은 날은 판정하지 않는다. 예약으로 닫힌 것과 섞이지 않는다")
	void accountDeletionDuringScheduleClosesAtOnce() {
		LedgerStudy study = study("s23-delete", "FINE");
		rows.leave(study.membershipId(), seoul(NOV_19, 12, 0));
		close(study);

		assertThat(api.delete(study.ownerId(), "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(status(study.studyId())).isEqualTo("CLOSED");
		assertThat(closingDay(study.studyId())).isNull();
		judgeAt(study, JUDGE_AT);
		assertThat(judgments.lastJudgedDay(study.studyId())).isEqualTo(NOV_19);
		assertThat(judgingDays.activeStudyIds()).doesNotContain(study.studyId());
	}

	@Test
	@DisplayName("S23 (5.16): 예약으로 닫힌 뒤 방장이 계정을 삭제해도 기수는 72시간 뒤에 확정되고, 탈퇴한 방장에게 주간 정산을 알리지 않는다")
	void accountDeletionAfterClosingKeepsTheSettlement() {
		LedgerStudy study = closedStudy("s23-delete-later", "FINE");
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/members/me", study.studyId()))
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(api.delete(study.ownerId(), "/api/me")).hasStatus(HttpStatus.OK);

		clock.setInstant(seoul(LocalDate.of(2026, 11, 23), 9, 0));
		assertThat(weeklySettlement.settleStudy(study.studyId())).isFalse();
		judgeAt(study, CONFIRMED);

		assertThat(closingDay(study.studyId())).isEqualTo(NOV_20);
		assertThat(season(study.studyId(), 1).status()).isEqualTo("CLOSED");
		assertThat(settlements.ofStudy(study.studyId(), "SEASON")).hasSize(1);
		assertThat(notifications.ofStudy(study.studyId(), "WEEKLY_SETTLEMENT")).isEmpty();
	}

}
