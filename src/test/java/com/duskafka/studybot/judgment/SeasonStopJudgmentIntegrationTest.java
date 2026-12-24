package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.JudgmentRows.Judged;
import com.duskafka.studybot.judgment.JudgmentRows.SeasonRow;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 이어가기에서 그만한 멤버와 이어가는 멤버의 판정 (S27 만들 것 3, R13, R14 '이어가기에서 그만한 멤버', 5.13 '주의할 것'). 마지막 날은 11-28, 다음 기수
 * 첫날은 11-29다.
 */
class SeasonStopJudgmentIntegrationTest extends SeasonStopTestSupport {

	@Test
	@DisplayName("S27 (R14): 그만한 멤버는 마지막 날까지 판정되고 다음 기수 첫날의 판정 결과가 없다. 원장은 남는다")
	void judgedThroughTheLastDay() {
		LedgerStudy study = stoppedStudy("s27-last-day");

		judgeAt(study, JUDGE_LAST_DAY);
		judgeAt(study, JUDGE_NEXT_FIRST_DAY);

		assertStoppedAfterTheLastDay(study);
	}

	@Test
	@DisplayName("S27 (5.13): 다음 기수 첫날이 시작된 뒤 기수 시작 처리와 판정이 하루 넘게 늦게 돌아도 결과가 같다")
	void lateBatchGivesTheSameResult() {
		LedgerStudy study = stoppedStudy("s27-late-batch");

		judgeAt(study, JUDGE_NEXT_FIRST_DAY.plus(Duration.ofHours(9)));

		assertStoppedAfterTheLastDay(study);
	}

	@Test
	@DisplayName("S27 (R14): 마지막 날에 풀었으면 그날은 성공이고 벌금이 없다")
	void solvesOnTheLastDayCount() {
		LedgerStudy study = stoppedStudy("s27-solved");
		push(study.memberId(), "1000", seoul(NOV_28, 11, 0));

		judgeAt(study, JUDGE_NEXT_FIRST_DAY);

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("SUCCESS");
		assertThat(judgments.judged(study.studyId(), study.memberId(), NOV_29)).isEmpty();
		assertThat(ledger.entries(study.studyId(), study.memberId())).isEmpty();
	}

	@Test
	@DisplayName("S27 (R13): 답하지 않은 멤버와 이어가기로 답한 멤버는 다음 기수에도 판정된다")
	void silentAndContinuingMembersAreJudgedInTheNextSeason() {
		LedgerStudy study = lastDayStudy("s27-continue");
		long yes = rows.newUser("s27-continue-yes");
		rows.join(study.studyId(), yes, NOV_1);
		assertThat(answer(study, yes, "CONTINUE")).hasStatus(HttpStatus.OK);

		judgeAt(study, JUDGE_NEXT_FIRST_DAY);

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_29)).as("답하지 않음").isEqualTo("FAIL");
		assertThat(judgments.result(study.studyId(), yes, NOV_29)).as("이어가기로 답함").isEqualTo("FAIL");
	}

	@Test
	@DisplayName("S27 (R13): 방장 말고 모든 멤버가 그만한 그룹 스터디는 닫히지 않고, 다음 기수에 방장 혼자 판정된다")
	void ownerContinuesAlone() {
		LedgerStudy study = lastDayStudy("s27-alone");
		long second = rows.newUser("s27-alone-second");
		rows.join(study.studyId(), second, NOV_1);
		stop(study, study.memberId());
		stop(study, second);

		judgeAt(study, JUDGE_LAST_DAY);
		judgeAt(study, JUDGE_NEXT_FIRST_DAY);

		assertThat(status(study.studyId())).isEqualTo("ACTIVE");
		assertThat(mode(study.studyId())).isEqualTo("GROUP");
		assertThat(season(study.studyId(), 2).status()).isEqualTo("ACTIVE");
		assertThat(judgments.result(study.studyId(), study.ownerId(), NOV_29)).isEqualTo("FAIL");
		assertThat(judgments.judged(study.studyId(), study.memberId(), NOV_29)).isEmpty();
		assertThat(judgments.judged(study.studyId(), second, NOV_29)).isEmpty();
		assertThat(notifications.ofStudy(study.studyId(), "DAILY_RESULT")).as("방장 혼자여도 그날 판정이 끝났다").isNotEmpty();
	}

	@Test
	@DisplayName("S27 (R14): 그날 상세에서 그만한 멤버는 마지막 날에는 나간 사람으로 있고, 다음 기수 첫날에는 없다")
	void rosterEndsWithTheLastDay() {
		LedgerStudy study = stoppedStudy("s27-roster");
		assertThat(member(study, NOV_28, study.memberId()).get("active").asBoolean()).as("마지막 날에는 아직 멤버").isTrue();
		clock.setInstant(LEAVES_AT);

		assertThat(member(study, NOV_28, study.memberId()).get("active").asBoolean()).isFalse();
		assertThat(memberIds(study, NOV_29)).containsExactly(study.ownerId());
	}

	@Test
	@DisplayName("S27 (R11, api.md 이의): 그만해 탈퇴한 멤버의 이의 신청은 멤버가 아닌 사람처럼 404다. 마지막 날도 같다")
	void stoppedMemberCannotAppeal() {
		LedgerStudy study = stoppedStudy("s27-appeal");
		judgeAt(study, JUDGE_LAST_DAY);
		String body = """
				{"type": "JUDGMENT", "studyDay": "2026-11-28", "reason": "23:59에 push했어요",
				 "evidenceUrl": "https://example.com/commit"}
				""";

		MvcTestResult result = api.postJson(study.memberId(), "/api/studies/{id}/appeals", body, study.studyId());

		assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.get(study.memberId(), "/api/studies/{id}/ledger", study.studyId())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.postJson(study.ownerId(), "/api/studies/{id}/appeals", body, study.studyId())).as("남은 멤버는 낼 수 있다")
			.hasStatus(HttpStatus.CREATED);
	}

	@Test
	@DisplayName("S27 (R14): 마지막 날이 끝나는 순간 스스로 나간 멤버는 그만한 멤버와 달리 그날(다음 기수 첫날)까지 판정한다")
	void leavingAtTheSameInstantIsNotStopping() {
		LedgerStudy study = lastDayStudy("s27-same-instant");
		clock.setInstant(LEAVES_AT);
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/members/me", study.studyId()))
			.hasStatus(HttpStatus.NO_CONTENT);

		judgeAt(study, JUDGE_NEXT_FIRST_DAY);

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_29)).isEqualTo("FAIL");
	}

	@Test
	@DisplayName("S27 (R14): 그만한 뒤 다음 기수 첫날에 다시 가입하면 그날은 판정하지 않고 그다음 날부터 판정한다")
	void rejoiningStartsFromTheNextDay() {
		LedgerStudy study = stoppedStudy("s27-rejoin");
		judgeAt(study, JUDGE_LAST_DAY);
		clock.setInstant(seoul(NOV_29, 12, 0));
		joinAgain(study, study.memberId());

		judgeAt(study, JUDGE_NEXT_FIRST_DAY);
		judgeAt(study, seoul(DEC_1, 0, 40));

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_28)).isEqualTo("FAIL");
		assertThat(judgments.judged(study.studyId(), study.memberId(), NOV_29)).isEmpty();
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_30)).isEqualTo("FAIL");
	}

	private void assertStoppedAfterTheLastDay(LedgerStudy study) {
		assertThat(judgments.seasons(study.studyId())).extracting(SeasonRow::seq, SeasonRow::status)
			.containsExactly(tuple(1, "SETTLING"), tuple(2, "ACTIVE"), tuple(3, "SCHEDULED"));
		assertThat(judgments.judgedRows(study.studyId(), study.memberId())).extracting(Judged::studyDay, Judged::result)
			.containsExactly(tuple(NOV_28, "FAIL"));
		assertThat(judgments.judgedRows(study.studyId(), study.ownerId())).extracting(Judged::studyDay, Judged::result)
			.containsExactly(tuple(NOV_28, "FAIL"), tuple(NOV_29, "FAIL"));
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type, Entry::amount)
			.containsExactly(tuple("CHARGE", FINE));
		assertThat(jdbc.sql("select left_at from studybot.memberships where id = :id")
			.param("id", study.membershipId())
			.query(Timestamp.class)
			.single()
			.toInstant()).isEqualTo(LEAVES_AT);
	}

	private JsonNode member(LedgerStudy study, LocalDate day, long userId) {
		return day(study, day).valueStream()
			.filter(row -> row.get("userId").asLong() == userId)
			.findFirst()
			.orElseThrow(() -> new AssertionError("그날 멤버에 없다: " + userId));
	}

	private List<Long> memberIds(LedgerStudy study, LocalDate day) {
		return day(study, day).valueStream().map(row -> row.get("userId").asLong()).toList();
	}

	private JsonNode day(LedgerStudy study, LocalDate day) {
		MvcTestResult result = api.get(study.ownerId(), "/api/studies/{id}/days/{day}", study.studyId(), day.toString());
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result).get("members");
	}

	private String mode(long studyId) {
		return jdbc.sql("select mode from studybot.studies where id = :id")
			.param("id", studyId)
			.query(String.class)
			.single();
	}

}
