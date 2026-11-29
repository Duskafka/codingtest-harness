package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * S15 관리자 도구: 특정 스터디·날짜 다시 판정 ({@code POST /admin/studies/{id}/days/{date}/rejudge}, 5.17 '결과 있는 행은 건너뜀').
 * 판정 배치가 이미 지나간 날(진행 지점 이하)에 결과가 비어 있는 멤버 일만 그날의 규칙으로 판정한다.
 */
@IntegrationTest
class AdminRejudgeIntegrationTest {

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	private StudyDayRows rows;

	private JudgmentRows judgments;

	private TestApi api;

	private long admin;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		judgments = new JudgmentRows(jdbc);
		api = new TestApi(mvc, jdbc);
		admin = AdminUsers.adminUserId(jdbc);
		clock.setInstant(seoul(NOV_21.plusDays(1), 12, 0));
	}

	@Test
	@DisplayName("S15: 다시 판정은 결과가 이미 있는 멤버 일을 바꾸지 않고, 결과가 빈 멤버 일(행이 없는 멤버 포함)만 판정한다")
	void rejudgeSkipsJudgedRowsAndJudgesTheRest() {
		long judged = rows.newUser("rejudge-judged");
		TestStudy study = rows.standardStudy(judged);
		long missed = rows.newUser("rejudge-missed");
		rows.join(study.studyId(), missed, NOV_1);
		long noRow = rows.newUser("rejudge-norow");
		rows.join(study.studyId(), noRow, NOV_1);
		rows.putMemberDay(study.studyId(), judged, NOV_20, 1, "FAIL", null);
		rows.putMemberDay(study.studyId(), missed, NOV_20, 1, null, null);
		judgments.setLastJudgedDay(study.studyId(), NOV_20);
		JudgmentRows.Judged before = judgments.judged(study.studyId(), judged, NOV_20).orElseThrow();
		long notificationsBefore = dailyResults(study.studyId());

		MvcTestResult result = rejudge(study.studyId(), NOV_20);

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("studyId").asLong()).isEqualTo(study.studyId());
		assertThat(body.get("studyDay").asString()).isEqualTo("2026-11-20");
		assertThat(body.get("judged").asInt()).isEqualTo(2);
		assertThat(body.get("alreadyJudged").asInt()).isEqualTo(1);
		assertThat(body.get("failed").asInt()).isZero();
		assertThat(judgments.judged(study.studyId(), judged, NOV_20)).as("결과가 있던 행은 그대로")
			.hasValue(before);
		JudgmentRows.Judged missedRow = judgments.judged(study.studyId(), missed, NOV_20).orElseThrow();
		assertThat(missedRow.result()).isEqualTo("SUCCESS");
		assertThat(missedRow.seasonId()).isEqualTo(study.seasonId());
		assertThat(missedRow.ruleId()).isNotNull();
		assertThat(judgments.result(study.studyId(), noRow, NOV_20)).as("행이 없던 멤버").isEqualTo("FAIL");
		assertThat(judgments.lastJudgedDay(study.studyId())).as("진행 지점은 그대로").isEqualTo(NOV_20);
		assertThat(dailyResults(study.studyId())).as("결과 알림을 다시 만들지 않는다").isEqualTo(notificationsBefore);
	}

	@Test
	@DisplayName("S15: 판정 배치가 아직 지나가지 않은 날(진행 지점 뒤)은 409(DAY_NOT_JUDGED_YET)이고 아무것도 바꾸지 않는다")
	void rejectsDaysAfterLastJudgedDay() {
		long member = rows.newUser("rejudge-future");
		TestStudy study = rows.standardStudy(member);
		judgments.setLastJudgedDay(study.studyId(), NOV_20);

		MvcTestResult result = rejudge(study.studyId(), NOV_21);

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo("DAY_NOT_JUDGED_YET");
		assertThat(judgments.judged(study.studyId(), member, NOV_21)).isEmpty();
	}

	@Test
	@DisplayName("S15: 한 번도 판정하지 않은 스터디는 409(DAY_NOT_JUDGED_YET)다")
	void rejectsStudiesNeverJudged() {
		long member = rows.newUser("rejudge-never");
		TestStudy study = rows.standardStudy(member);

		MvcTestResult result = rejudge(study.studyId(), NOV_20);

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo("DAY_NOT_JUDGED_YET");
	}

	@Test
	@DisplayName("S15: 날짜 형식이 틀리면 400이다")
	void rejectsMalformedDate() {
		long member = rows.newUser("rejudge-date");
		TestStudy study = rows.standardStudy(member);

		assertThat(api.postJson(admin, "/admin/studies/{id}/days/{day}/rejudge", "{}", study.studyId(), "20-11-2026"))
			.hasStatus(HttpStatus.BAD_REQUEST);
	}

	private MvcTestResult rejudge(long studyId, LocalDate day) {
		return api.postJson(admin, "/admin/studies/{id}/days/{day}/rejudge", "{}", studyId, day);
	}

	private long dailyResults(long studyId) {
		return jdbc.sql("select count(*) from studybot.notifications where study_id = :id and type = 'DAILY_RESULT'")
			.param("id", studyId)
			.query(Long.class)
			.single();
	}

}
