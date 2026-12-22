package com.duskafka.studybot.appeal;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * 이의 결정과 정정 (S22 만들 것 3, 5.12, R10~R12, pseudocode '이의 결정', 3.5 판정 예시).
 * {@code POST /api/studies/{id}/appeals/{aid}/decision}.
 */
class AppealDecisionIntegrationTest extends AppealTestSupport {

	@Autowired
	private MeterRegistry meterRegistry;

	// --- 판정 정정 ---

	@Test
	@DisplayName("S22: 판정 정정을 인정하면 FAIL이 SUCCESS가 되고 CHARGE와 같은 금액의 REVERSAL이 한 줄 생긴다. 잔액은 원장 합이다 (R10, R12)")
	void acceptingAJudgmentAppealReversesTheCharge() {
		LedgerStudy study = study("s22-accept", "FINE");
		judge(study);
		Day before = day(study.studyId(), study.memberId());
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		clock.setInstant(JUDGED_AT.plus(Duration.ofHours(5)));
		double corrected = corrections("FAIL", "SUCCESS");

		JsonNode body = ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(body.get("status").asString()).isEqualTo("ACCEPTED");
		assertThat(body.get("resultBefore").asString()).isEqualTo("FAIL");
		assertThat(body.get("resultAfter").asString()).isEqualTo("SUCCESS");
		Day after = day(study.studyId(), study.memberId());
		assertThat(after.result()).isEqualTo("SUCCESS");
		assertThat(after.source()).isEqualTo("APPEAL");
		assertThat(after.judgedAt()).as("판정 시각은 처음 판정한 때 그대로다").isEqualTo(JUDGED_AT);
		assertThat(after.version()).isGreaterThan(before.version());
		List<Entry> entries = ledger.entries(study.studyId(), study.memberId());
		assertThat(entries).extracting(Entry::type).containsExactly("CHARGE", "REVERSAL");
		assertThat(entries).extracting(Entry::amount).containsExactly(FINE, FINE);
		assertThat(entries.getLast().key()).isEqualTo("APPEAL:" + appealId);
		assertThat(ledgerAppealId(entries.getLast())).isEqualTo(appealId);
		assertBalanceEqualsEntries(study, study.memberId());
		AppealRow row = appeal(appealId);
		assertThat(row.decidedBy()).isEqualTo(study.ownerId());
		assertThat(row.decidedAt()).isEqualTo(JUDGED_AT.plus(Duration.ofHours(5)));
		assertThat(corrections("FAIL", "SUCCESS")).isEqualTo(corrected + 1);
	}

	@Test
	@DisplayName("S22: 되돌릴 CHARGE가 없으면(벌금 방식 NONE) 판정만 고치고 원장 줄은 만들지 않는다")
	void noChargeMeansNoReversal() {
		LedgerStudy study = study("s22-none", "NONE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S22: 결정을 기다리는 사이 늦게 처리한 풀이가 이미 성공으로 고쳤으면, 인정해도 판정과 원장이 더 바뀌지 않는다")
	void acceptingAfterAutomaticCorrectionChangesNothingMore() {
		LedgerStudy study = study("s22-auto", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		push(study.memberId(), "1000", seoul(DAY, 23, 50));
		assertThat(day(study.studyId(), study.memberId()).source()).isEqualTo("LATE_SOLVE");

		JsonNode body = ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(body.get("resultBefore").asString()).isEqualTo("SUCCESS");
		assertThat(body.get("resultAfter").asString()).isEqualTo("SUCCESS");
		assertThat(day(study.studyId(), study.memberId()).source()).isEqualTo("LATE_SOLVE");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
	}

	@Test
	@DisplayName("S22: 이의로 성공이 된 날에 늦은 풀이가 더 들어와도 목표에 못 미친다고 다시 실패가 되지 않는다")
	void lateSolvesDoNotUndoAnAcceptedAppeal() {
		LedgerStudy study = study("s22-keep", "FINE");
		setGoal(study, 2);
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		push(study.memberId(), "1000", seoul(DAY, 23, 50));

		Day after = day(study.studyId(), study.memberId());
		assertThat(after.solvedCount()).isEqualTo(1);
		assertThat(after.result()).isEqualTo("SUCCESS");
		assertThat(after.source()).isEqualTo("APPEAL");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
	}

	@Test
	@DisplayName("S22: 정산이 확정된 기수의 날도 인정하면 판정과 원장을 고친다 (사람이 정함 2026-12-22)")
	void settledSeasonIsStillCorrected() {
		LedgerStudy study = study("s22-closed", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		jdbc.sql("update studybot.seasons set status = 'CLOSED', settling_started_at = :at where id = :id")
			.param("at", Timestamp.from(JUDGED_AT))
			.param("id", study.seasonId())
			.update();

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
		assertBalanceEqualsEntries(study, study.memberId());
	}

	// --- 수동 인증 반대: 판정 뒤 ---

	@Test
	@DisplayName("S22: 판정 뒤 반대를 인정하면 수동 인증은 REJECTED, 목표 미달이면 SUCCESS가 FAIL이 되고 CHARGE가 생긴다 (3.5, R10)")
	void acceptingAnObjectionAfterJudgmentCharges() {
		LedgerStudy study = study("s22-reject-report", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		JsonNode body = ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(body.get("resultBefore").asString()).isEqualTo("SUCCESS");
		assertThat(body.get("resultAfter").asString()).isEqualTo("FAIL");
		assertThat(body.get("replaced").asBoolean()).isFalse();
		assertThat(selfReportStatus(reportId)).isEqualTo("REJECTED");
		assertThat(jdbc.sql("select decided_by from studybot.self_reports where id = :id")
			.param("id", reportId)
			.query(Long.class)
			.single()).isEqualTo(study.ownerId());
		Day after = day(study.studyId(), study.memberId());
		assertThat(after.solvedCount()).isZero();
		assertThat(after.result()).isEqualTo("FAIL");
		assertThat(after.source()).isEqualTo("APPEAL");
		List<Entry> entries = ledger.entries(study.studyId(), study.memberId());
		assertThat(entries).extracting(Entry::type).containsExactly("CHARGE");
		assertThat(entries.getFirst().amount()).isEqualTo(FINE);
		assertThat(entries.getFirst().seasonId()).isEqualTo(study.seasonId());
		assertThat(entries.getFirst().key()).isEqualTo("APPEAL:" + appealId);
		assertThat(ledgerAppealId(entries.getFirst())).isEqualTo(appealId);
		assertBalanceEqualsEntries(study, study.memberId());
	}

	@Test
	@DisplayName("S22: 벌금 방식이 NONE이면 반대로 실패가 돼도 CHARGE를 만들지 않는다")
	void objectionWithoutPenaltyTypeDoesNotCharge() {
		LedgerStudy study = study("s22-none-objection", "NONE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S22: 반대를 인정해도 다른 풀이로 목표를 채웠으면 성공 그대로다")
	void objectionKeepsSuccessWhenTheGoalIsStillMet() {
		LedgerStudy study = study("s22-stillmet", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		push(study.memberId(), "2000", seoul(DAY, 11, 0));
		judge(study);
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		Day after = day(study.studyId(), study.memberId());
		assertThat(after.solvedCount()).isEqualTo(1);
		assertThat(after.result()).isEqualTo("SUCCESS");
		assertThat(after.source()).isEqualTo("BATCH");
		assertThat(ledger.entries(study.studyId(), study.memberId())).isEmpty();
	}

	@Test
	@DisplayName("S22: 면제권을 쓴 날이면 반대로 목표에 못 미쳐도 EXEMPT_TICKET이고 벌금이 없다 (R9, 사람이 정함 2026-12-22)")
	void objectionOnATicketDayFallsBackToTheTicket() {
		LedgerStudy study = study("s22-ticket", "FINE");
		assertThat(api.postJson(study.memberId(), "/api/studies/{id}/exemptions", "{\"studyDay\": \"" + DAY + "\"}",
				study.studyId()))
			.hasStatus2xxSuccessful();
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		JsonNode body = ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(body.get("resultAfter").asString()).isEqualTo("EXEMPT_TICKET");
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("EXEMPT_TICKET");
		assertThat(ledger.entries(study.studyId(), study.memberId())).isEmpty();
	}

	@Test
	@DisplayName("S22: 같은 문제의 GitHub 풀이를 그날 받았고 아직 세지 않았으면 그 풀이가 대신 센다. 판정은 그대로다 (사람이 정함 2026-12-22)")
	void samedayPushReplacesTheRejectedReport() {
		LedgerStudy study = study("s22-replace", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		long pushed = push(study.memberId(), "1000", seoul(DAY, 11, 0));
		judge(study);
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		JsonNode body = ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(body.get("replaced").asBoolean()).isTrue();
		assertThat(body.get("resultAfter").asString()).isEqualTo("SUCCESS");
		assertThat(selfReportStatus(reportId)).isEqualTo("REJECTED");
		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).singleElement()
			.satisfies(row -> assertThat(row.solveRecordId()).isEqualTo(pushed));
		assertThat(day(study.studyId(), study.memberId()).solvedCount()).isEqualTo(1);
		assertThat(ledger.entries(study.studyId(), study.memberId())).isEmpty();
	}

	@Test
	@DisplayName("S22: 같은 문제의 GitHub 풀이를 그날 유예 안에 받아 R5로 빠졌어도 대신 센다 (사람이 정함 2026-12-22)")
	void pushInGraceReplacesTheRejectedReport() {
		LedgerStudy study = study("s22-replace-grace", "FINE");
		setGoal(study, 2);
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		clock.setInstant(seoul(DAY.plusDays(1), 0, 10));
		push(study.memberId(), "1000", clock.instant());
		push(study.memberId(), "2000", clock.instant());
		judge(study);
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		JsonNode body = ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(body.get("replaced").asBoolean()).isTrue();
		assertThat(day(study.studyId(), study.memberId()).solvedCount()).isEqualTo(2);
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
	}

	@Test
	@DisplayName("S22: 이의로 성공이 된 날에 GitHub 풀이가 대신 세면 센 수가 그대로라 판정도 그대로다. 목표보다 적어도 실패와 벌금이 되지 않는다")
	void replacedReportDoesNotUndoAnAcceptedAppeal() {
		LedgerStudy study = study("s22-replace-appealed", "FINE");
		setGoal(study, 2);
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		push(study.memberId(), "1000", seoul(DAY, 11, 0));
		judge(study);
		ok(decide(study.ownerId(), study.studyId(), filedId(fileJudgment(study.memberId(), study.studyId(), DAY)), "ACCEPTED"));
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		List<Entry> entries = ledger.entries(study.studyId(), study.memberId());
		long objection = filedId(object(study.ownerId(), study.studyId(), reportId));

		JsonNode body = ok(decide(study.ownerId(), study.studyId(), objection, "ACCEPTED"));

		assertThat(body.get("replaced").asBoolean()).isTrue();
		assertThat(body.get("resultBefore").asString()).isEqualTo("SUCCESS");
		assertThat(body.get("resultAfter").asString()).isEqualTo("SUCCESS");
		assertThat(selfReportStatus(reportId)).isEqualTo("REJECTED");
		assertThat(day(study.studyId(), study.memberId()).solvedCount()).isEqualTo(1);
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).isEqualTo(entries);
	}

	@Test
	@DisplayName("S22: 이의로 실패가 된 날의 CHARGE도 늦게 처리한 풀이가 되돌린다 (결정 제안서 016 '다시 볼 것')")
	void lateSolveReversesAnAppealCharge() {
		LedgerStudy study = study("s22-016", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));
		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		push(study.memberId(), "2000", seoul(DAY, 23, 50));

		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		List<Entry> entries = ledger.entries(study.studyId(), study.memberId());
		assertThat(entries).extracting(Entry::type).containsExactly("CHARGE", "REVERSAL");
		assertThat(entries.getLast().key()).isEqualTo("LATE_SOLVE:" + entries.getFirst().id());
		assertBalanceEqualsEntries(study, study.memberId());
	}

	@Test
	@DisplayName("S22: 대상 멤버가 스터디를 나간 뒤에도 반대를 인정할 수 있다")
	void objectionStillWorksAfterTheTargetLeft() {
		LedgerStudy study = study("s22-left", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/members/me", study.studyId()))
			.hasStatus2xxSuccessful();
		assertThat(appeal(appealId).status()).as("스터디를 나가도 이의는 열려 있다").isEqualTo("OPEN");

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type).containsExactly("CHARGE");
	}

	// --- 수동 인증 반대: 판정 전 ---

	@Test
	@DisplayName("S22: 판정 전에 반대를 인정하면 수동 인증은 REJECTED, 센 수만 준다. 판정 결과와 원장 줄은 생기지 않는다")
	void acceptingAnObjectionBeforeJudgmentOnlyRecounts() {
		LedgerStudy study = study("s22-before", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		JsonNode body = ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(body.get("resultBefore").isNull()).isTrue();
		assertThat(body.get("resultAfter").isNull()).isTrue();
		assertThat(selfReportStatus(reportId)).isEqualTo("REJECTED");
		Day after = day(study.studyId(), study.memberId());
		assertThat(after.solvedCount()).isZero();
		assertThat(after.result()).isNull();
		assertThat(after.judgedAt()).isNull();
		assertThat(ledger.entries(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S22: 판정 전에 낸 반대를 판정 뒤에 인정하면 판정 뒤 흐름(SUCCESS → FAIL, CHARGE)을 따른다")
	void objectionFiledBeforeButDecidedAfterJudgment() {
		LedgerStudy study = study("s22-across", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));
		judge(study);

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type).containsExactly("CHARGE");
	}

	@Test
	@DisplayName("S22: 결정을 기다리는 사이 본인이 철회했으면 인정해도 더 바뀌지 않는다. 수동 인증은 WITHDRAWN 그대로다")
	void acceptingAfterWithdrawalChangesNothing() {
		LedgerStudy study = study("s22-withdrawn", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/self-reports/{rid}", study.studyId(), reportId))
			.hasStatus2xxSuccessful();

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(appeal(appealId).status()).isEqualTo("ACCEPTED");
		assertThat(selfReportStatus(reportId)).isEqualTo("WITHDRAWN");
	}

	// --- 기각, 거절 ---

	@Test
	@DisplayName("S22: 기각하면 멤버 일·수동 인증·원장은 그대로다")
	void rejectingChangesNothing() {
		LedgerStudy study = study("s22-reject", "FINE");
		long solver = addMember(study, "s22-reject-solver");
		long reportId = selfReport(study.studyId(), solver, "1000");
		judge(study);
		long judgment = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		long objection = filedId(object(study.memberId(), study.studyId(), reportId));
		Day memberBefore = day(study.studyId(), study.memberId());
		Day solverBefore = day(study.studyId(), solver);
		List<Entry> entriesBefore = ledger.entries(study.studyId());

		ok(decide(study.ownerId(), study.studyId(), judgment, "REJECTED"));
		ok(decide(study.ownerId(), study.studyId(), objection, "REJECTED"));

		assertThat(appeal(judgment).status()).isEqualTo("REJECTED");
		assertThat(appeal(objection).decidedBy()).isEqualTo(study.ownerId());
		assertThat(day(study.studyId(), study.memberId())).isEqualTo(memberBefore);
		assertThat(day(study.studyId(), solver)).isEqualTo(solverBefore);
		assertThat(selfReportStatus(reportId)).isEqualTo("ACCEPTED");
		assertThat(ledger.entries(study.studyId())).isEqualTo(entriesBefore);
	}

	@Test
	@DisplayName("S22: 방장이 아닌 멤버의 결정은 403이다")
	void onlyTheOwnerDecides() {
		LedgerStudy study = study("s22-403", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));

		assertThat(decide(study.memberId(), study.studyId(), appealId, "ACCEPTED")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(appeal(appealId).status()).isEqualTo("OPEN");
	}

	@Test
	@DisplayName("T19: 다른 스터디의 이의는 그 스터디의 방장이 아니면 404고, 내 스터디 경로로도 결정할 수 없다")
	void t19OtherStudyAppealIsNotFound() {
		LedgerStudy study = study("s22-t19-d", "FINE");
		LedgerStudy other = study("s22-t19-d2", "FINE");
		judge(study);
		judge(other);
		long appealId = filedId(fileJudgment(other.memberId(), other.studyId(), DAY));

		assertThat(decide(study.ownerId(), other.studyId(), appealId, "ACCEPTED")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(appeal(appealId).status()).isEqualTo("OPEN");
	}

	@Test
	@DisplayName("S22: 이미 결정한 이의를 다시 결정하면 409 APPEAL_CLOSED고 정정은 한 번이다")
	void decidingTwiceIsAConflict() {
		LedgerStudy study = study("s22-twice", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertConflict(decide(study.ownerId(), study.studyId(), appealId, "REJECTED"), "APPEAL_CLOSED");

		assertThat(appeal(appealId).status()).isEqualTo("ACCEPTED");
		assertThat(ledger.entries(study.studyId(), study.memberId())).hasSize(2);
	}

	@Test
	@DisplayName("S22: 신청하고 7일이 지나면 자동 기각 작업이 아직 돌지 않았어도 결정할 수 없다 (409 APPEAL_CLOSED)")
	void cannotDecideAfterSevenDays() {
		LedgerStudy study = study("s22-late", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		clock.setInstant(JUDGED_AT.plus(Duration.ofDays(7)));

		assertConflict(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"), "APPEAL_CLOSED");

		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("FAIL");
	}

	@ParameterizedTest
	@ValueSource(strings = { "{}", "{\"decision\": \"EXPIRED\"}", "{\"decision\": \"OPEN\"}" })
	@DisplayName("S22: 결정은 ACCEPTED나 REJECTED만 받는다")
	void onlyAcceptOrReject(String body) {
		LedgerStudy study = study("s22-decision-body", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));

		assertThat(api.postJson(study.ownerId(), "/api/studies/{id}/appeals/{aid}/decision", body, study.studyId(),
				appealId))
			.hasStatus(HttpStatus.BAD_REQUEST);
	}

	private long ledgerAppealId(Entry entry) {
		return jdbc.sql("select appeal_id from studybot.penalty_ledger where id = :id")
			.param("id", entry.id())
			.query(Long.class)
			.single();
	}

	private double corrections(String from, String to) {
		Counter counter = meterRegistry.find("studybot.judgment.corrected")
			.tags("source", "APPEAL", "from", from, "to", to)
			.counter();
		return counter == null ? 0 : counter.count();
	}

}
