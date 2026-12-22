package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.settlement.WeeklySettlementBatch;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.LocalDate;
import java.util.List;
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
import tools.jackson.databind.JsonNode;

/**
 * 정산 조회 {@code GET /api/studies/{id}/settlements?period=} (S21 만들 것 2, api.md 4.4 "주간·기수 정산, 멤버", T19).
 */
@IntegrationTest
class SettlementApiIntegrationTest {

	/** 1기(11/1~11/28) 안의 일요일 셋. 다음 날 월요일 09:00에 그 주의 정산을 만든다. */
	private static final List<LocalDate> SUNDAYS = List.of(LocalDate.of(2026, 11, 8), LocalDate.of(2026, 11, 15),
			LocalDate.of(2026, 11, 22));

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private WeeklySettlementBatch batch;

	@Autowired
	private DailyJudgmentBatch judgment;

	private TestApi api;

	private SettlementRows settlements;

	private LedgerStudy study;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		settlements = new SettlementRows(jdbc);
		study = new LedgerRows(jdbc).study("s21-api", "FINE", 1000);
	}

	@Test
	@DisplayName("S21: 주간 정산을 최근 것부터 멤버 이름·잔액·변동과 함께 준다")
	void weeklySettlementsNewestFirst() {
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_1.plusDays(1), 1000);
		settleWeeks(2);

		MvcTestResult result = settlements(study.memberId(), study.studyId(), "WEEK");

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode json = TestApi.json(result);
		assertThat(json.path("studyId").asLong()).isEqualTo(study.studyId());
		assertThat(json.path("period").asString()).isEqualTo("WEEK");
		JsonNode content = json.path("settlements").path("content");
		assertThat(content).hasSize(2);
		assertThat(json.path("settlements").path("page").path("totalElements").asLong()).isEqualTo(2);
		JsonNode latest = content.path(0);
		assertThat(latest.path("periodStart").asString()).isEqualTo("2026-11-09");
		assertThat(latest.path("periodEnd").asString()).isEqualTo("2026-11-15");
		assertThat(latest.path("createdAt").asString()).isEqualTo("2026-11-16T00:00:00Z");
		assertThat(latest.path("previousPeriodStart").asString()).isEqualTo("2026-11-02");
		assertThat(latest.path("seasonSeq").isNull()).isTrue();
		JsonNode member = member(content.path(1), study.memberId());
		assertThat(member.path("login").asString()).isEqualTo(loginOf(study.memberId()));
		assertThat(member.path("active").asBoolean()).isTrue();
		assertThat(member.path("deleted").asBoolean()).isFalse();
		assertThat(member.path("amountOwed").asLong()).isEqualTo(1000);
		assertThat(member.path("amountRefundable").isNull()).isTrue();
		assertThat(member.path("change").path("owed").asLong()).isEqualTo(1000);
		assertThat(member(latest, study.memberId()).path("change").path("owed").asLong()).isZero();
	}

	@Test
	@DisplayName("S21: 기수 정산은 period=SEASON으로 따로 준다")
	void seasonSettlements() {
		settlements.setLastJudgedDay(study.studyId(), LocalDate.of(2026, 11, 27));
		clock.setInstant(seoul(LocalDate.of(2026, 11, 29), 0, 40));
		judgment.judgeStudy(study.studyId());
		clock.setInstant(seoul(LocalDate.of(2026, 12, 2), 0, 40));
		judgment.judgeStudy(study.studyId());

		JsonNode season = TestApi.json(settlements(study.ownerId(), study.studyId(), "SEASON"))
			.path("settlements")
			.path("content");

		assertThat(season).hasSize(1);
		assertThat(season.path(0).path("seasonSeq").asInt()).isEqualTo(1);
		assertThat(member(season.path(0), study.memberId()).path("change").isNull()).isTrue();
		assertThat(member(season.path(0), study.memberId()).path("amountOwed").asLong()).isEqualTo(1000);
		assertThat(TestApi.json(settlements(study.ownerId(), study.studyId(), "WEEK")).path("settlements").path("content"))
			.isEmpty();
	}

	@Test
	@DisplayName("S21: 페이지로 나눈다. 기본 크기는 20, 최대 50이고 범위 밖이면 400이다")
	void paged() {
		settleWeeks(3);

		MvcTestResult second = api.getWithParams(study.memberId(), "/api/studies/" + study.studyId() + "/settlements",
				"period", "WEEK", "page", "1", "size", "2");

		JsonNode page = TestApi.json(second).path("settlements");
		assertThat(page.path("content")).hasSize(1);
		assertThat(page.path("content").path(0).path("periodStart").asString()).isEqualTo("2026-11-02");
		assertThat(page.path("page").path("totalPages").asInt()).isEqualTo(2);
		assertThat(TestApi.json(settlements(study.memberId(), study.studyId(), "WEEK"))
			.path("settlements")
			.path("page")
			.path("size")
			.asInt()).isEqualTo(20);
		for (String[] params : List.of(new String[] { "period", "WEEK", "size", "51" },
				new String[] { "period", "WEEK", "size", "0" }, new String[] { "period", "WEEK", "page", "-1" })) {
			assertThat(api.getWithParams(study.memberId(), "/api/studies/" + study.studyId() + "/settlements", params))
				.hasStatus(HttpStatus.BAD_REQUEST);
		}
	}

	@ParameterizedTest(name = "period={0}")
	@ValueSource(strings = { "MONTH", "week", "" })
	@DisplayName("S21: period가 없거나 WEEK·SEASON이 아니면 400이다")
	void unknownPeriodIsBadRequest(String period) {
		assertThat(settlements(study.memberId(), study.studyId(), period)).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(api.get(study.memberId(), "/api/studies/{id}/settlements", study.studyId()))
			.hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	@DisplayName("T19: 다른 스터디의 정산은 404이고, 내 스터디의 정산에 섞이지 않는다. 로그인하지 않으면 401이다")
	void t19OtherStudiesAreNotVisible() {
		LedgerStudy other = new LedgerRows(jdbc).study("s21-api-other", "FINE", 1000);
		settlements.setLastJudgedDay(other.studyId(), SUNDAYS.getFirst());
		settleWeeks(1);
		assertThat(batch.settleStudy(other.studyId())).isTrue();
		StudyDayRows rows = new StudyDayRows(jdbc);
		long leaver = rows.newUser("s21-api-leaver");
		rows.leave(rows.join(study.studyId(), leaver, NOV_1), seoul(LocalDate.of(2026, 11, 3), 12, 0));

		assertThat(settlements(other.memberId(), study.studyId(), "WEEK")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(settlements(leaver, study.studyId(), "WEEK")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(settlements(study.memberId(), Long.MAX_VALUE, "WEEK")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.getAnonymous("/api/studies/{id}/settlements?period=WEEK", study.studyId()))
			.hasStatus(HttpStatus.UNAUTHORIZED);
		MvcTestResult mine = settlements(study.memberId(), study.studyId(), "WEEK");
		assertThat(TestApi.json(mine).path("settlements").path("content")).hasSize(1);
		assertThat(mine).bodyText().doesNotContain(loginOf(other.memberId()));
	}

	@Test
	@DisplayName("S21: 계정을 삭제하면 지난 정산에서도 이름이 익명이고 금액은 남는다 (R14, 5.16)")
	void deletedAccountIsAnonymousInPastSettlements() {
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_1.plusDays(1), 1000);
		settleWeeks(1);
		String login = loginOf(study.memberId());
		assertThat(api.delete(study.memberId(), "/api/me")).hasStatus(HttpStatus.OK);

		MvcTestResult result = settlements(study.ownerId(), study.studyId(), "WEEK");

		assertThat(result).bodyText().doesNotContain(login);
		JsonNode member = member(TestApi.json(result).path("settlements").path("content").path(0), study.memberId());
		assertThat(member.path("deleted").asBoolean()).isTrue();
		assertThat(member.path("active").asBoolean()).isFalse();
		assertThat(member.path("amountOwed").asLong()).isEqualTo(1000);
	}

	/** 첫 주부터 차례로 주간 정산을 만든다. */
	private void settleWeeks(int weeks) {
		for (LocalDate sunday : SUNDAYS.subList(0, weeks)) {
			settlements.setLastJudgedDay(study.studyId(), sunday);
			clock.setInstant(seoul(sunday.plusDays(1), 9, 0));
			assertThat(batch.settleStudy(study.studyId())).isTrue();
		}
	}

	private MvcTestResult settlements(long userId, long studyId, String period) {
		return api.getWithParams(userId, "/api/studies/" + studyId + "/settlements", "period", period);
	}

	private String loginOf(long userId) {
		return new NotificationRows(jdbc).loginOf(userId);
	}

	private static JsonNode member(JsonNode settlement, long userId) {
		return settlement.path("members")
			.valueStream()
			.filter(member -> member.path("userId").asLong() == userId)
			.findFirst()
			.orElseThrow(() -> new AssertionError("정산에 멤버가 없어요: " + userId));
	}

}
