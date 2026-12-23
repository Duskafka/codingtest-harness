package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 닫기를 예약한 스터디와 닫힌 스터디의 풀이 배정 (S23 만들 것 3, R4 '늦게 처리된 풀이', 사람이 정함 2026-12-23 S23 세션 "예약으로 닫힌 스터디는
 * 셈"). 닫히는 날은 11-20이고 판정 시각은 11-21 00:40이다.
 */
class StudyClosingAssignmentIntegrationTest extends StudyClosingTestSupport {

	private static final String BOJ_1000 = "{\"platform\": \"BOJ\", \"problemNo\": \"1000\"}";

	@Test
	@DisplayName("S23: 닫히는 날과 그 유예 안에 받은 풀이는 평소대로 닫히는 날에 센다")
	void solvesOnTheClosingDayCount() {
		LedgerStudy study = study("s23-day", "FINE");
		close(study);
		clock.setInstant(seoul(NOV_20, 23, 59));
		push(study.ownerId(), "1000", seoul(NOV_20, 23, 59));
		clock.setInstant(seoul(NOV_21, 0, 29));
		push(study.memberId(), "1000", seoul(NOV_21, 0, 29));

		judgeAt(study, JUDGE_AT);

		assertThat(daysOf(study.studyId(), study.ownerId(), "1000")).containsExactly(NOV_20);
		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_20);
		assertThat(judgments.result(study.studyId(), study.ownerId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("SUCCESS");
	}

	@Test
	@DisplayName("S23: 닫히는 날이 끝난 뒤의 풀이는 판정 전이어도 이 스터디의 어느 날에도 세지 않는다. 다른 스터디에는 센다")
	void solvesAfterTheClosingDayAreNotAssigned() {
		LedgerStudy study = study("s23-next-day", "FINE");
		LedgerStudy other = study("s23-next-day-other", "FINE");
		rows.join(other.studyId(), study.memberId(), NOV_1);
		close(study);
		clock.setInstant(seoul(NOV_21, 0, 35));
		push(study.memberId(), "1000", seoul(NOV_21, 0, 31));
		push(study.ownerId(), "1000", seoul(NOV_20, 9, 0));
		push(study.ownerId(), "1001", seoul(NOV_21, 0, 5));

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
		assertThat(rows.memberDay(study.studyId(), study.memberId(), NOV_21)).as("닫히는 날 뒤의 멤버 일을 만들지 않음").isEmpty();
		assertThat(daysOf(other.studyId(), study.memberId(), "1000")).containsExactly(NOV_21);
		assertThat(daysOf(study.studyId(), study.ownerId(), "1001")).as("전날 목표를 채운 뒤 유예 안에 받은 풀이").isEmpty();
	}

	@Test
	@DisplayName("S23: 닫힌 뒤에 받은 풀이는 세지 않고 멤버 일도 만들지 않는다")
	void solvesAfterClosingAreNotAssigned() {
		LedgerStudy study = closedStudy("s23-closed-day", "FINE");
		clock.setInstant(seoul(NOV_21, 10, 0));

		push(study.memberId(), "1000", seoul(NOV_21, 10, 0));

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
		assertThat(rows.memberDay(study.studyId(), study.memberId(), NOV_21)).isEmpty();
	}

	@Test
	@DisplayName("S23 (R4, R10): 닫히는 날에 받고 닫힌 뒤 처리한 풀이로 실패가 성공이 되고 벌금을 되돌린다")
	void lateSolveCorrectsTheClosingDay() {
		LedgerStudy study = closedStudy("s23-late", "FINE");
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("FAIL");
		clock.setInstant(seoul(NOV_22, 9, 0));

		push(study.memberId(), "1000", seoul(NOV_20, 23, 50));
		push(study.ownerId(), "1000", seoul(NOV_21, 0, 20));

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(judgments.result(study.studyId(), study.ownerId(), NOV_20)).as("유예 안에 받은 풀이도 닫히는 날로").isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
	}

	@Test
	@DisplayName("S23 (R4, R13): 닫힌 스터디의 정산이 확정된 뒤 처리한 풀이로는 판정을 고치지 않는다")
	void lateSolveAfterConfirmationIsNotCounted() {
		LedgerStudy study = closedStudy("s23-late-confirmed", "FINE");
		judgeAt(study, JUDGE_AT.plus(Duration.ofHours(72)));
		assertThat(season(study.studyId(), 1).status()).isEqualTo("CLOSED");

		push(study.memberId(), "1000", seoul(NOV_20, 23, 50));

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("FAIL");
	}

	@Test
	@DisplayName("S23 (R4): 예약 없이 닫힌 스터디(계정 삭제)에는 받은 뒤 닫혔어도 지금처럼 세지 않는다")
	void studyClosedWithoutScheduleIsStillSkipped() {
		LedgerStudy study = study("s23-late-deleted", "FINE");
		jdbc.sql("update studybot.studies set status = 'CLOSED' where id = :id").param("id", study.studyId()).update();

		push(study.memberId(), "1000", seoul(NOV_20, 9, 0));

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
	}

	@Test
	@DisplayName("S23 (R6): 확인 대기 풀이를 닫힌 뒤 지정하면, 닫히는 날의 풀이는 판정된 날이라 409이고 그 뒤의 풀이는 이 스터디에 세지 않는다")
	void identifyingAfterClosing() {
		LedgerStudy study = closedStudy("s23-identify", "FINE");
		clock.setInstant(seoul(NOV_21, 10, 0));
		long onClosingDay = rows.pendingSolve(study.memberId(), seoul(NOV_20, 20, 0), "a/Main.java");
		long nextDay = rows.pendingSolve(study.memberId(), seoul(NOV_21, 9, 0), "b/Main.java");

		assertConflict(api.patchJson(study.memberId(), "/api/me/solves/{id}", BOJ_1000, onClosingDay), "STUDY_DAY_JUDGED");
		assertThat(api.patchJson(study.memberId(), "/api/me/solves/{id}", BOJ_1000, nextDay)).hasStatus(HttpStatus.OK);

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
		assertThat(rows.memberDay(study.studyId(), study.memberId(), NOV_21)).isEmpty();
	}

	@Test
	@DisplayName("S23 (R7): 닫히는 날에는 수동 인증이 평소대로이고, 자정이 지나면 유예 안의 전날만 받는다. 오늘로 내면 409 STUDY_CLOSED다")
	void selfReportsUntilTheClosingDayEnds() {
		LedgerStudy study = study("s23-self-report", "FINE");
		close(study);
		assertThat(selfReport(study, study.memberId(), NOV_20.toString(), "1000")).hasStatus(HttpStatus.CREATED);
		clock.setInstant(seoul(NOV_21, 0, 10));

		assertThat(selfReport(study, study.ownerId(), NOV_20.toString(), "1000")).hasStatus(HttpStatus.CREATED);
		assertConflict(selfReport(study, study.memberId(), NOV_21.toString(), "1001"), "STUDY_CLOSED");

		judgeAt(study, JUDGE_AT);
		assertThat(judgments.result(study.studyId(), study.ownerId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("SUCCESS");
	}

	private MvcTestResult selfReport(LedgerStudy study, long userId,
			String day, String problemNo) {
		return api.postJson(userId, "/api/studies/{id}/self-reports",
				"{\"studyDay\": \"%s\", \"platform\": \"BOJ\", \"problemNo\": \"%s\"}".formatted(day, problemNo),
				study.studyId());
	}

}
