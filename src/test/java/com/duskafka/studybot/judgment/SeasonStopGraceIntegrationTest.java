package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 이어가기에서 그만한 멤버의 마지막 날 유예 (S27 만들 것 3, R4, R7, R14 '이어가기에서 그만한 멤버', 사람이 정함 2026-12-23 PR #136 "유예 풀이는 셈,
 * 이의는 지금대로", 2026-12-24 S27 세션 "'내 풀이'에서 고르게"). 마지막 날은 11-28, 탈퇴는 11-29 00:00, 유예는 00:30까지, 판정은 00:40이다.
 *
 * <p>확인 대기 풀이를 탈퇴한 뒤 지정하면 그날이 판정되기 전까지 남아 있는 멤버처럼 세고, 판정된 뒤면 나간 스터디만 뺀다 (R6, 사람이 정함 2026-12-24
 * PR #139 열린 질문 "판정 전까지는 세기", "나간 스터디만 빼기").
 */
class SeasonStopGraceIntegrationTest extends SeasonStopTestSupport {

	private static final String BOJ_1000 = "{\"platform\": \"BOJ\", \"problemNo\": \"1000\"}";

	private static final String GRACE_STUDIES = "/api/me/grace-studies";

	/** 1기 첫날(11-01)의 전날. 기수 밖이다. */
	private static final LocalDate OCT_31 = LocalDate.of(2026, 10, 31);

	/** 서울 11-28 23:50. 아직 멤버이고 마지막 날의 본 구간이다. */
	private static final Instant BEFORE_MIDNIGHT = seoul(NOV_28, 23, 50);

	/** 서울 11-29 00:10. 탈퇴한 뒤이고 마지막 날의 유예 안이다. */
	private static final Instant IN_GRACE = seoul(NOV_29, 0, 10);

	@Test
	@DisplayName("S27 (R4, R14): 탈퇴한 뒤 유예 안에 받은 풀이는 마지막 날에 세서 판정에 들어간다")
	void graceSolveCountsForTheLastDay() {
		LedgerStudy study = stoppedStudy("s27-grace");
		clock.setInstant(IN_GRACE);

		push(study.memberId(), "1000", IN_GRACE);

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		judgeAt(study, JUDGE_LAST_DAY);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).isEmpty();
	}

	@Test
	@DisplayName("S27 (R14): 유예 뒤에 받은 풀이와, 목표를 채워 R4가 전날로 보내지 않는 유예 풀이는 이 스터디에 세지 않고 다음 기수 첫날의 멤버 일도 없다")
	void otherSolvesOfTheNextFirstDayAreNotCounted() {
		LedgerStudy study = stoppedStudy("s27-not-counted");
		LedgerStudy other = otherStudyOf(study, "s27-not-counted-other");
		push(study.memberId(), "1000", seoul(NOV_28, 11, 0));
		clock.setInstant(IN_GRACE);
		push(study.memberId(), "1001", IN_GRACE);
		clock.setInstant(seoul(NOV_29, 0, 30));

		push(study.memberId(), "1002", seoul(NOV_29, 0, 30));

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).hasSize(1);
		assertThat(rows.memberDay(study.studyId(), study.memberId(), NOV_29)).isEmpty();
		assertThat(daysOf(other.studyId(), study.memberId(), "1001")).as("계속하는 스터디에는 그날 센다").containsExactly(NOV_29);
		assertThat(daysOf(other.studyId(), study.memberId(), "1002")).containsExactly(NOV_29);
	}

	@Test
	@DisplayName("S27 (R4): 마지막 날이 쉬는 날이면 유예 풀이도 전날로 가지 않아 이 스터디에 세지 않는다")
	void restDayTakesNoGraceSolves() {
		LedgerStudy study = lastDayStudy("s27-rest");
		jdbc.sql("update studybot.study_rules set rest_days = 'SATURDAY' where study_id = :id")
			.param("id", study.studyId())
			.update();
		stop(study, study.memberId());
		clock.setInstant(IN_GRACE);

		push(study.memberId(), "1000", IN_GRACE);

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
		assertThat(rows.memberDay(study.studyId(), study.memberId(), NOV_29)).isEmpty();
	}

	@Test
	@DisplayName("S27 (R2, R4): 다음 기수부터 유예가 바뀌면 다른 멤버처럼 바뀐 유예로 본다")
	void graceFollowsTheRuleOfTheNextFirstDay() {
		LedgerStudy study = lastDayStudy("s27-new-grace");
		rows.addRule(study.studyId(), NOV_29, 1, LocalTime.MIDNIGHT, 60, "");
		stop(study, study.memberId());
		Instant receivedAt = seoul(NOV_29, 0, 59);
		clock.setInstant(receivedAt);

		push(study.memberId(), "1000", receivedAt);
		push(study.ownerId(), "1000", receivedAt);
		clock.setInstant(seoul(NOV_29, 1, 0));
		push(study.memberId(), "1001", seoul(NOV_29, 1, 0));

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		assertThat(daysOf(study.studyId(), study.ownerId(), "1000")).containsExactly(NOV_28);
		assertThat(daysOf(study.studyId(), study.memberId(), "1001")).isEmpty();
	}

	@Test
	@DisplayName("S27 (R4 '늦게 처리된 풀이'): 유예 안에 받고 판정 뒤에 처리한 풀이는 실패를 성공으로 고치고 벌금을 되돌린다")
	void lateProcessedGraceSolveCorrectsTheLastDay() {
		LedgerStudy study = stoppedStudy("s27-late-solve");
		judgeAt(study, JUDGE_LAST_DAY);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("FAIL");
		clock.setInstant(seoul(NOV_29, 9, 0));

		push(study.memberId(), "1000", IN_GRACE);

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
	}

	@Test
	@DisplayName("S27 (R7, R14): 탈퇴한 뒤에도 유예 동안 마지막 날의 수동 인증을 내고 철회할 수 있다")
	void selfReportForTheLastDayDuringGrace() {
		LedgerStudy study = stoppedStudy("s27-self-report");
		clock.setInstant(IN_GRACE);

		MvcTestResult first = selfReport(study, study.memberId(), NOV_28, "1000");
		assertThat(first).hasStatus(HttpStatus.CREATED);
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/self-reports/{reportId}", study.studyId(),
				TestApi.json(first).get("id").asLong()))
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).as("철회하면 빠진다").isEmpty();
		assertThat(selfReport(study, study.memberId(), NOV_28, "1001")).hasStatus(HttpStatus.CREATED);

		judgeAt(study, JUDGE_LAST_DAY);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
	}

	@Test
	@DisplayName("S27 (R7, R14): 유예 중이어도 다음 기수 첫날의 수동 인증은 404이고, 유예가 끝나면 마지막 날의 제출과 철회도 404다")
	void otherSelfReportsAreNotFound() {
		LedgerStudy study = stoppedStudy("s27-self-report-404");
		clock.setInstant(IN_GRACE);
		MvcTestResult counted = selfReport(study, study.memberId(), NOV_28, "1000");
		assertThat(counted).hasStatus(HttpStatus.CREATED);

		assertThat(selfReport(study, study.memberId(), NOV_29, "1001")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(selfReport(study, study.memberId(), NOV_27, "1001")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.postJson(study.memberId(), "/api/studies/{id}/exemptions", "{\"studyDay\": \"2026-11-29\"}",
				study.studyId())).as("면제권은 멤버만").hasStatus(HttpStatus.NOT_FOUND);
		clock.setInstant(seoul(NOV_29, 0, 30));
		assertThat(selfReport(study, study.memberId(), NOV_28, "1001")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/self-reports/{reportId}", study.studyId(),
				TestApi.json(counted).get("id").asLong()))
			.hasStatus(HttpStatus.NOT_FOUND);

		assertThat(rows.solvedCount(study.studyId(), study.memberId(), NOV_28)).isEqualTo(1);
		assertThat(rows.memberDay(study.studyId(), study.memberId(), NOV_29)).isEmpty();
	}

	@Test
	@DisplayName("S27 (R6, R7, R14): 스스로 나간 멤버의 유예 풀이와 수동 인증, 나간 뒤 지정한 확인 대기 풀이는 지금처럼 세지 않는다")
	void membersWhoLeftOnTheirOwnHaveNoException() {
		LedgerStudy study = lastDayStudy("s27-left");
		long beforeLeaving = rows.pendingSolve(study.memberId(), seoul(NOV_28, 9, 50), "a/Main.java");
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/members/me", study.studyId()))
			.hasStatus(HttpStatus.NO_CONTENT);
		clock.setInstant(IN_GRACE);

		push(study.memberId(), "1000", IN_GRACE);
		assertThat(identify(study.memberId(), beforeLeaving, "1002")).hasStatus(HttpStatus.OK);

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
		assertThat(selfReport(study, study.memberId(), NOV_28, "1001")).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S27 (R6, R14): 마지막 날에 받은 확인 대기 풀이는 유예 안에 받았든 본 구간에 받았든, 탈퇴한 뒤 지정해도 마지막 날에 세서 판정에 들어간다")
	void identifyingAfterLeaving() {
		LedgerStudy study = stoppedStudy("s27-identify");
		long inGrace = rows.pendingSolve(study.memberId(), IN_GRACE, "a/Main.java");
		long beforeMidnight = rows.pendingSolve(study.memberId(), BEFORE_MIDNIGHT, "b/Main.java");
		clock.setInstant(seoul(NOV_29, 0, 20));

		assertThat(identify(study.memberId(), inGrace, "1000")).hasStatus(HttpStatus.OK);
		assertThat(identify(study.memberId(), beforeMidnight, "1001")).hasStatus(HttpStatus.OK);

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		assertThat(daysOf(study.studyId(), study.memberId(), "1001")).containsExactly(NOV_28);
		assertThat(rows.memberDay(study.studyId(), study.memberId(), NOV_29)).isEmpty();
		judgeAt(study, JUDGE_LAST_DAY);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).isEmpty();
	}

	@ParameterizedTest(name = "지정: 11-29 {0}")
	@ValueSource(strings = { "00:00", "00:35", "09:00" })
	@DisplayName("S27 (R6, R14): 마지막 날 23:50에 받은 확인 대기 풀이는 유예가 끝났거나 판정이 늦었어도, 판정되기 전에 지정하면 마지막 날에 센다")
	void identifyingBeforeTheLastDayIsJudged(LocalTime identifiedAt) {
		LedgerStudy study = stoppedStudy("s27-identify-before-" + identifiedAt.toSecondOfDay());
		long beforeMidnight = rows.pendingSolve(study.memberId(), BEFORE_MIDNIGHT, "a/Main.java");
		clock.setInstant(seoul(NOV_29, identifiedAt.getHour(), identifiedAt.getMinute()));

		assertThat(identify(study.memberId(), beforeMidnight, "1000")).hasStatus(HttpStatus.OK);

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		judgeAt(study, seoul(NOV_29, 9, 0));
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
	}

	@Test
	@DisplayName("S27 (R6, R14): 판정이 하루 넘게 밀려 마지막 날의 전날도 판정 전이면, 그날에 받은 확인 대기 풀이도 탈퇴한 뒤 지정하면 그날에 센다")
	void identifyingADayWhoseJudgmentIsOverdue() {
		LedgerStudy study = stoppedStudy("s27-identify-overdue");
		judgments.setLastJudgedDay(study.studyId(), NOV_27.minusDays(1));
		long overdue = rows.pendingSolve(study.memberId(), seoul(NOV_27, 21, 0), "a/Main.java");
		clock.setInstant(seoul(NOV_29, 0, 20));

		assertThat(identify(study.memberId(), overdue, "1000")).hasStatus(HttpStatus.OK);

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_27);
		judgeAt(study, JUDGE_LAST_DAY);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_27)).isEqualTo("SUCCESS");
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("FAIL");
	}

	@Test
	@DisplayName("S27 (R6, R14): 탈퇴한 뒤 지정한 풀이 중 그 스터디에서 판정받지 않는 날(가입하기 전과 가입한 날)에 받은 것은 세지 않고, 그날의 멤버 일도 만들지 않는다")
	void identifyingADayNeverJudgedAfterLeaving() {
		LedgerStudy study = lastDayStudy("s27-identify-joined-late");
		long joinedLate = rows.newUser("s27-identify-joined-late-member");
		rows.join(study.studyId(), joinedLate, seoul(NOV_20, 9, 0), NOV_21);
		stop(study, joinedLate);
		long beforeJoining = rows.pendingSolve(joinedLate, seoul(NOV_19, 9, 0), "a/Main.java");
		long onTheJoinDay = rows.pendingSolve(joinedLate, seoul(NOV_20, 21, 0), "b/Main.java");
		clock.setInstant(seoul(NOV_29, 0, 20));

		assertThat(identify(joinedLate, beforeJoining, "1000")).hasStatus(HttpStatus.OK);
		assertThat(identify(joinedLate, onTheJoinDay, "1001")).hasStatus(HttpStatus.OK);

		assertThat(rows.studyDaySolves(study.studyId(), joinedLate)).isEmpty();
		assertThat(rows.memberDay(study.studyId(), joinedLate, NOV_19)).isEmpty();
		assertThat(rows.memberDay(study.studyId(), joinedLate, NOV_20)).isEmpty();
	}

	@Test
	@DisplayName("S27 (R6, R9, R14): 1기가 시작하기 전에 가입한 멤버도 같다. 탈퇴한 뒤 지정하면 1기 첫날이 시작하기 전에 받은 풀이는 세지 않고 그날의 멤버 일도 만들지 않으며, 첫날의 풀이부터 센다")
	void identifyingADayBeforeTheFirstSeasonAfterLeaving() {
		LedgerStudy study = lastDayStudy("s27-identify-joined-early");
		long joinedEarly = rows.newUser("s27-identify-joined-early-member");
		rows.join(study.studyId(), joinedEarly, seoul(OCT_31.minusDays(6), 9, 0), OCT_31.minusDays(5));
		stop(study, joinedEarly);
		long beforeTheSeason = rows.pendingSolve(joinedEarly, seoul(NOV_1, 0, 0).minusSeconds(1), "a/Main.java");
		long onTheFirstDay = rows.pendingSolve(joinedEarly, seoul(NOV_1, 0, 0), "b/Main.java");
		clock.setInstant(seoul(NOV_29, 0, 20));

		assertThat(identify(joinedEarly, beforeTheSeason, "1000")).hasStatus(HttpStatus.OK);
		assertThat(identify(joinedEarly, onTheFirstDay, "1001")).hasStatus(HttpStatus.OK);

		assertThat(daysOf(study.studyId(), joinedEarly, "1000")).isEmpty();
		assertThat(rows.memberDay(study.studyId(), joinedEarly, OCT_31)).isEmpty();
		assertThat(daysOf(study.studyId(), joinedEarly, "1001")).containsExactly(NOV_1);
	}

	@Test
	@DisplayName("S27 (R6, R11): 마지막 날의 전날로 갔을 풀이인데 그날이 실패로 판정됐으면, 마지막 날이 판정 전이어도 그 스터디만 빼고 계속하는 스터디에는 센다")
	void identifyingADayBeforeTheLastDayAfterItFailed() {
		LedgerStudy study = lastDayStudy("s27-identify-failed-before");
		LedgerStudy other = otherStudyOf(study, "s27-identify-failed-before-other");
		judgments.setLastJudgedDay(other.studyId(), NOV_27.minusDays(1));
		clock.setInstant(seoul(NOV_27, 21, 0));
		assertThat(selfReport(other, study.memberId(), NOV_27, "999")).hasStatus(HttpStatus.CREATED);
		long inGraceOfTheDayBefore = failTheDayBeforeTheLastDay(study);
		judgeAt(other, seoul(NOV_28, 0, 40));
		clock.setInstant(seoul(NOV_28, 10, 0));
		stop(study, study.memberId());
		clock.setInstant(seoul(NOV_29, 0, 20));

		assertThat(identify(study.memberId(), inGraceOfTheDayBefore, "1000")).hasStatus(HttpStatus.OK);

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).isEmpty();
		assertThat(daysOf(other.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
	}

	@Test
	@DisplayName("S27 (R6, R11): 마지막 날이 판정된 뒤 지정하면 마지막 날에 받은 풀이도 세지 않는다. 409로 막지 않고, 실패와 벌금은 그대로다")
	void identifyingTheLastDaySolveAfterItIsJudged() {
		LedgerStudy study = stoppedStudy("s27-identify-too-late");
		long beforeMidnight = rows.pendingSolve(study.memberId(), BEFORE_MIDNIGHT, "a/Main.java");
		judgeAt(study, JUDGE_LAST_DAY);

		assertThat(identify(study.memberId(), beforeMidnight, "1000")).hasStatus(HttpStatus.OK);

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type).containsExactly("CHARGE");
	}

	@Test
	@DisplayName("S27 (R6, R11): 마지막 날이 판정된 뒤 지정하면 이의를 낼 수 없는 그 스터디만 빼고, 계속하는 스터디에는 센다 (409로 막지 않음)")
	void identifyingAfterTheLastDayIsJudged() {
		LedgerStudy study = stoppedStudy("s27-identify-judged");
		LedgerStudy other = otherStudyOf(study, "s27-identify-judged-other");
		push(study.memberId(), "999", seoul(NOV_28, 11, 0));
		// 계속하는 스터디의 11-28은 목표를 채워서 유예 풀이가 그날(11-29)로 간다. 그만한 스터디는 실패로 판정한다
		jdbc.sql("delete from studybot.study_day_solves where study_id = :id and user_id = :userId")
			.param("id", study.studyId())
			.param("userId", study.memberId())
			.update();
		jdbc.sql("update studybot.member_days set solved_count = 0 where study_id = :id and user_id = :userId")
			.param("id", study.studyId())
			.param("userId", study.memberId())
			.update();
		long inGrace = rows.pendingSolve(study.memberId(), IN_GRACE, "b/Main.java");
		judgeAt(study, JUDGE_LAST_DAY);
		judgeAt(other, JUDGE_LAST_DAY);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("FAIL");
		assertThat(judgments.result(other.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
		clock.setInstant(seoul(NOV_29, 9, 0));

		assertThat(identify(study.memberId(), inGrace, "1000")).hasStatus(HttpStatus.OK);

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
		assertThat(rows.memberDay(study.studyId(), study.memberId(), NOV_29)).isEmpty();
		assertThat(daysOf(other.studyId(), study.memberId(), "1000")).containsExactly(NOV_29);
	}

	@Test
	@DisplayName("S27 (R14): 유예 중에 다시 가입하면 유예 풀이는 먼저 마지막 날에 세고, 남은 풀이는 오늘 풀이로 센다. 한 풀이를 두 번 세지 않는다")
	void rejoiningDuringGraceKeepsTheException() {
		LedgerStudy study = stoppedStudy("s27-grace-rejoin");
		clock.setInstant(seoul(NOV_29, 0, 5));
		joinAgain(study, study.memberId());
		clock.setInstant(seoul(NOV_29, 0, 12));

		push(study.memberId(), "1000", IN_GRACE);
		push(study.memberId(), "1001", seoul(NOV_29, 0, 12));

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		assertThat(daysOf(study.studyId(), study.memberId(), "1001")).containsExactly(NOV_29);
		judgeAt(study, JUDGE_LAST_DAY);
		judgeAt(study, JUDGE_NEXT_FIRST_DAY);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_29)).as("다시 가입한 날은 판정하지 않는다").isNull();
	}

	@Test
	@DisplayName("S27 (R6, R14): 유예 중에 다시 가입한 뒤 지정해도 마지막 날에 받은 확인 대기 풀이는 마지막 날에 한 번만 센다")
	void identifyingAfterRejoiningDuringGrace() {
		LedgerStudy study = stoppedStudy("s27-identify-rejoin");
		long beforeMidnight = rows.pendingSolve(study.memberId(), BEFORE_MIDNIGHT, "a/Main.java");
		clock.setInstant(seoul(NOV_29, 0, 5));
		joinAgain(study, study.memberId());
		clock.setInstant(seoul(NOV_29, 0, 20));

		assertThat(identify(study.memberId(), beforeMidnight, "1000")).hasStatus(HttpStatus.OK);

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).hasSize(1);
		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		assertThat(rows.memberDay(study.studyId(), study.memberId(), NOV_29)).isEmpty();
	}

	@Test
	@DisplayName("S27 (R14 '늦게 배정하는 풀이'): 유예 중에 다시 가입한 뒤 지정하면, 탈퇴하기 전에 받은 풀이는 다시 가입한 멤버십으로 가린다. 받은 날의 전날이 실패로 판정됐어도 409가 아니라 받은 날에 센다")
	void identifyingAfterRejoiningFollowsTheNewMembership() {
		LedgerStudy study = lastDayStudy("s27-identify-rejoin-before");
		long inGraceOfTheDayBefore = failTheDayBeforeTheLastDay(study);
		clock.setInstant(seoul(NOV_28, 10, 0));
		stop(study, study.memberId());
		clock.setInstant(seoul(NOV_29, 0, 5));
		joinAgain(study, study.memberId());
		clock.setInstant(seoul(NOV_29, 0, 20));

		assertThat(identify(study.memberId(), inGraceOfTheDayBefore, "1000")).hasStatus(HttpStatus.OK);

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		judgeAt(study, JUDGE_LAST_DAY);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
	}

	@Test
	@DisplayName("S27 (R7, R14): 유예 중에 다시 가입한 멤버는 전날(마지막 날)과 오늘의 수동 인증을 모두 낼 수 있다")
	void rejoinedMemberReportsBothDays() {
		LedgerStudy study = stoppedStudy("s27-rejoin-report");
		clock.setInstant(seoul(NOV_29, 0, 5));
		joinAgain(study, study.memberId());

		assertThat(selfReport(study, study.memberId(), NOV_28, "1000")).hasStatus(HttpStatus.CREATED);
		assertThat(selfReport(study, study.memberId(), NOV_29, "1001")).hasStatus(HttpStatus.CREATED);

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		assertThat(daysOf(study.studyId(), study.memberId(), "1001")).containsExactly(NOV_29);
	}

	@ParameterizedTest(name = "내보냄: {0}")
	@ValueSource(booleans = { false, true })
	@DisplayName("S27 (R4, R14): 유예 중에 다시 가입했다가 또 나가거나 내보내져도 유예 안에 받은 풀이는 마지막 날에 센다. 그날은 그만한 멤버십이 판정받는 날이다 (CodeRabbit 리뷰)")
	void graceSolveCountsAfterLeavingAgain(boolean removed) {
		LedgerStudy study = leftAgainStudy("s27-grace-left-again-" + removed, removed);
		clock.setInstant(IN_GRACE);

		push(study.memberId(), "1000", IN_GRACE);

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_28);
		judgeAt(study, JUDGE_LAST_DAY);
		judgeAt(study, JUDGE_NEXT_FIRST_DAY);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_29)).as("다시 가입한 날은 판정하지 않는다").isNull();
	}

	@ParameterizedTest(name = "내보냄: {0}")
	@ValueSource(booleans = { false, true })
	@DisplayName("S27 (R7, R14): 유예 중에 다시 가입했다가 또 나가거나 내보내져도 마지막 날의 수동 인증은 유예가 끝날 때까지 낸다. 다시 가입했던 날로는 404고, 유예가 끝나면 제출도 철회도 404다 (CodeRabbit 리뷰)")
	void selfReportsStayOpenAfterLeavingAgain(boolean removed) {
		LedgerStudy study = leftAgainStudy("s27-report-left-again-" + removed, removed);
		clock.setInstant(seoul(NOV_29, 0, 30).minusSeconds(1));

		assertThat(graceStudies(study.memberId())).hasSize(1);
		assertThat(selfReport(study, study.memberId(), NOV_29, "1001")).as("다시 가입했던 날").hasStatus(HttpStatus.NOT_FOUND);
		MvcTestResult counted = selfReport(study, study.memberId(), NOV_28, "1000");
		assertThat(counted).hasStatus(HttpStatus.CREATED);
		clock.setInstant(seoul(NOV_29, 0, 30));

		assertThat(graceStudies(study.memberId())).isEmpty();
		assertThat(selfReport(study, study.memberId(), NOV_28, "1001")).as("유예 뒤 제출").hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/self-reports/{reportId}", study.studyId(),
				TestApi.json(counted).get("id").asLong()))
			.as("유예 뒤 철회")
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(rows.solvedCount(study.studyId(), study.memberId(), NOV_28)).isEqualTo(1);
	}

	/** 그만한 멤버가 유예 중인 00:05에 다시 가입했다가 00:08에 또 나갔거나 방장이 내보낸 스터디. */
	private LedgerStudy leftAgainStudy(String prefix, boolean removed) {
		LedgerStudy study = stoppedStudy(prefix);
		clock.setInstant(seoul(NOV_29, 0, 5));
		joinAgain(study, study.memberId());
		clock.setInstant(seoul(NOV_29, 0, 8));
		assertThat(removed ? api.delete(study.ownerId(), "/api/studies/{id}/members/{userId}", study.studyId(), study.memberId())
				: api.delete(study.memberId(), "/api/studies/{id}/members/me", study.studyId()))
			.hasStatus(HttpStatus.NO_CONTENT);
		return study;
	}

	@Test
	@DisplayName("S27: 유예 동안 '내 풀이'가 고를 수 있게 그만한 스터디와 마지막 날, 유예가 끝나는 시각을 준다. 유예 밖이거나 다시 가입했으면 비어 있다")
	void graceStudiesAreListedOnlyDuringGrace() {
		LedgerStudy study = stoppedStudy("s27-grace-list");
		assertThat(graceStudies(study.memberId())).as("아직 멤버").isEmpty();
		clock.setInstant(LEAVES_AT);

		List<JsonNode> listed = graceStudies(study.memberId());

		assertThat(listed).hasSize(1);
		assertThat(listed.getFirst().get("id").asLong()).isEqualTo(study.studyId());
		assertThat(listed.getFirst().get("name").asString()).isEqualTo("S09 스터디");
		assertThat(listed.getFirst().get("studyDay").asString()).isEqualTo("2026-11-28");
		assertThat(Instant.parse(listed.getFirst().get("graceEndsAt").asString())).isEqualTo(seoul(NOV_29, 0, 30));
		assertThat(listed.getFirst().get("timezone").asString()).as("화면이 24:30으로 적는다 (product.md 2.6 마감 표기)")
			.isEqualTo("Asia/Seoul");
		joinAgain(study, study.memberId());
		assertThat(graceStudies(study.memberId())).as("다시 가입하면 내 스터디 목록에서 고른다").isEmpty();
	}

	@Test
	@DisplayName("S27: 유예가 끝났거나 스스로 나간 스터디는 유예 중인 스터디 목록에 없다")
	void graceStudiesLeaveOutOthers() {
		LedgerStudy stopped = stoppedStudy("s27-grace-over");
		LedgerStudy left = lastDayStudy("s27-grace-left");
		clock.setInstant(LEAVES_AT);
		assertThat(api.delete(left.memberId(), "/api/studies/{id}/members/me", left.studyId()))
			.hasStatus(HttpStatus.NO_CONTENT);
		clock.setInstant(IN_GRACE);
		assertThat(graceStudies(left.memberId())).isEmpty();
		clock.setInstant(seoul(NOV_29, 0, 30));

		assertThat(graceStudies(stopped.memberId())).isEmpty();
	}

	@Test
	@DisplayName("T19: 유예 중인 스터디 목록에는 내 것만 있다. 그 스터디의 방장에게도, 다른 스터디에서 그만한 사람에게도 보이지 않는다")
	void t19GraceStudiesAreMine() {
		LedgerStudy mine = stoppedStudy("s27-grace-t19-a");
		LedgerStudy others = stoppedStudy("s27-grace-t19-b");
		clock.setInstant(IN_GRACE);

		assertThat(graceStudies(mine.memberId())).extracting(row -> row.get("id").asLong()).containsExactly(mine.studyId());
		assertThat(graceStudies(others.memberId())).extracting(row -> row.get("id").asLong())
			.containsExactly(others.studyId());
		assertThat(graceStudies(mine.ownerId())).isEmpty();
		assertThat(api.getAnonymous(GRACE_STUDIES)).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	@DisplayName("S27: 유예 중인 스터디 목록도 페이지로 나누고, 범위 밖의 page와 size는 400이다 (api.md 4.4 '목록 API는 전부 페이지네이션해요')")
	void graceStudiesArePaged() {
		LedgerStudy first = stoppedStudy("s27-grace-page-a");
		LedgerStudy second = otherStudyOf(first, "s27-grace-page-b");
		stop(second, first.memberId());
		clock.setInstant(IN_GRACE);
		assertThat(graceStudies(first.memberId())).extracting(row -> row.get("id").asLong())
			.containsExactly(first.studyId(), second.studyId());

		JsonNode secondPage = TestApi
			.json(api.getWithParams(first.memberId(), GRACE_STUDIES, "page", "1", "size", "1"));
		JsonNode beyond = TestApi.json(api.getWithParams(first.memberId(), GRACE_STUDIES, "page", "2", "size", "1"));

		assertThat(secondPage.get("content").valueStream().map(row -> row.get("id").asLong()))
			.containsExactly(second.studyId());
		assertThat(secondPage.get("page").get("totalElements").asInt()).isEqualTo(2);
		assertThat(secondPage.get("page").get("totalPages").asInt()).isEqualTo(2);
		assertThat(beyond.get("content")).isEmpty();
		assertThat(beyond.get("page").get("totalElements").asInt()).isEqualTo(2);
		for (String[] invalid : List.of(new String[] { "page", "-1" }, new String[] { "size", "0" },
				new String[] { "size", "51" })) {
			assertThat(api.getWithParams(first.memberId(), GRACE_STUDIES, invalid)).as(String.join("=", invalid))
				.hasStatus(HttpStatus.BAD_REQUEST);
		}
	}

	@Test
	@DisplayName("S27 (R4 '닫힌 스터디', R14): 모두 그만한 뒤 방장이 유예 중에 계정을 삭제해 바로 닫힌 스터디에는 마지막 날의 풀이도 수동 인증도 받지 않고, 목록에도 없다")
	void studyClosedByAccountDeletionDuringGrace() {
		LedgerStudy study = stoppedStudy("s27-grace-closed");
		long beforeMidnight = rows.pendingSolve(study.memberId(), BEFORE_MIDNIGHT, "a/Main.java");
		clock.setInstant(IN_GRACE);
		MvcTestResult counted = selfReport(study, study.memberId(), NOV_28, "1000");
		assertThat(counted).hasStatus(HttpStatus.CREATED);
		assertThat(graceStudies(study.memberId())).hasSize(1);

		assertThat(api.delete(study.ownerId(), "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(graceStudies(study.memberId())).isEmpty();
		assertThat(selfReport(study, study.memberId(), NOV_28, "1001")).as("내기").hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/self-reports/{reportId}", study.studyId(),
				TestApi.json(counted).get("id").asLong()))
			.as("철회")
			.hasStatus(HttpStatus.NOT_FOUND);
		push(study.memberId(), "1002", IN_GRACE);
		assertThat(identify(study.memberId(), beforeMidnight, "1003")).hasStatus(HttpStatus.OK);
		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).as("닫히기 전에 센 하나").hasSize(1);
	}

	/** 마지막 날의 전날(11-27)을 실패로 판정하고, 그 유예 안(11-28 00:10)에 받은 확인 대기 풀이의 ID를 준다. */
	private long failTheDayBeforeTheLastDay(LedgerStudy study) {
		judgments.setLastJudgedDay(study.studyId(), NOV_27.minusDays(1));
		judgeAt(study, seoul(NOV_28, 0, 40));
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_27)).isEqualTo("FAIL");
		return rows.pendingSolve(study.memberId(), seoul(NOV_28, 0, 10), "a/Main.java");
	}

	private MvcTestResult identify(long userId, long solveId, String problemNo) {
		return api.patchJson(userId, "/api/me/solves/{id}", BOJ_1000.replace("1000", problemNo), solveId);
	}

	private List<JsonNode> graceStudies(long userId) {
		MvcTestResult result = api.get(userId, GRACE_STUDIES);
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result).get("content").valueStream().toList();
	}

}
