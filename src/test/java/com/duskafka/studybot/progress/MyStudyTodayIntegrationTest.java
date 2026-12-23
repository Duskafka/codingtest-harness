package com.duskafka.studybot.progress;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * 내 스터디 목록의 오늘 내 상태 ({@code GET /api/studies}의 {@code today}, api.md 4.4, S16 PR #44 스펙 변경 제안 1, 사람이 정함
 * 2026-12-01). 화면 2가 카드마다 오늘 현황을 부르지 않게 목록이 오늘 내 멤버 일을 준다. 값의 뜻은 오늘 현황의 같은 이름과 같다.
 *
 * <p>기본 스터디: 서울, 기준 시각 00:00, 유예 30분, 목표 1문제, 1기 11-01~11-28 ({@link StudyDayRows#standardStudy}).
 */
@IntegrationTest
class MyStudyTodayIntegrationTest {

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	/** 금요일. */
	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final LocalDate NOV_29 = LocalDate.of(2026, 11, 29);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private StudyDayAssignment assignment;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private StudyDayRows rows;

	private TestApi api;

	private Statistics statistics;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		api = new TestApi(mvc, jdbc);
		statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		clock.setInstant(seoul(NOV_20, 12, 0));
	}

	@AfterEach
	void disableStatistics() {
		statistics.setStatisticsEnabled(false);
		statistics.clear();
	}

	private void solveAndAssign(long userId, String problemNo, Instant receivedAt) {
		long solveId = rows.solve(userId, "BOJ", problemNo, receivedAt);
		new TransactionTemplate(transactionManager).executeWithoutResult(
				status -> assignment.assign(new SolveToAssign(solveId, userId, "BOJ", problemNo, receivedAt)));
	}

	private JsonNode list(long userId) {
		MvcTestResult result = api.getWithParams(userId, "/api/studies", "size", "50");
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result);
	}

	/** 목록에서 그 스터디 줄의 {@code today}. */
	private JsonNode todayOf(long userId, long studyId) {
		for (JsonNode item : list(userId).get("content")) {
			if (item.get("id").asLong() == studyId) {
				return item.get("today");
			}
		}
		throw new AssertionError("목록에 스터디가 없다: " + studyId);
	}

	@Test
	@DisplayName("S16: 목록의 today는 오늘 내 멤버 일이다. 판정 전 남음, 센 수, 하루 목표, 마감(그날이 끝나는 시각)")
	void todayIsMyMemberDay() {
		long alice = rows.newUser("s16-list-remaining");
		TestStudy study = rows.standardStudy(alice);

		JsonNode today = todayOf(alice, study.studyId());

		assertThat(today.get("studyDay").asString()).isEqualTo("2026-11-20");
		assertThat(today.get("status").asString()).isEqualTo("REMAINING");
		assertThat(today.get("solvedCount").asInt()).isZero();
		assertThat(today.get("dailyGoal").asInt()).isEqualTo(1);
		assertThat(Instant.parse(today.get("endsAt").asString())).isEqualTo(seoul(NOV_21, 0, 0));
		assertThat(today.get("result").isNull()).isTrue();
		assertThat(today.get("exemptReason").isNull()).isTrue();
	}

	@Test
	@DisplayName("S16: 목표를 채우면 완료이고 센 수가 늘어난다")
	void goalMetIsDone() {
		long alice = rows.newUser("s16-list-done");
		TestStudy study = rows.standardStudy(alice);
		solveAndAssign(alice, "1000", seoul(NOV_20, 10, 0));

		JsonNode today = todayOf(alice, study.studyId());

		assertThat(today.get("status").asString()).isEqualTo("DONE");
		assertThat(today.get("solvedCount").asInt()).isEqualTo(1);
	}

	@Test
	@DisplayName("S16: 면제권을 쓴 날은 면제(면제권), 쉬는 날은 면제(쉬는 날)")
	void exemptReasonIsGiven() {
		long alice = rows.newUser("s16-list-exempt");
		TestStudy ticket = rows.standardStudy(alice);
		rows.putMemberDay(ticket.studyId(), alice, NOV_20, 0, null, seoul(NOV_20, 9, 0));
		TestStudy restDay = rows.standardStudy(alice, SEOUL, LocalTime.MIDNIGHT, 30, "FRIDAY");

		JsonNode ticketDay = todayOf(alice, ticket.studyId());
		JsonNode rest = todayOf(alice, restDay.studyId());

		assertThat(ticketDay.get("status").asString()).isEqualTo("EXEMPT");
		assertThat(ticketDay.get("exemptReason").asString()).isEqualTo("TICKET");
		assertThat(rest.get("status").asString()).isEqualTo("EXEMPT");
		assertThat(rest.get("exemptReason").asString()).isEqualTo("REST_DAY");
	}

	@Test
	@DisplayName("S16: 가입한 날과 기수 밖인 날은 판정하지 않는 날이다")
	void joinedDayAndOutsideSeasonAreNotJudged() {
		long carol = rows.newUser("s16-list-joined");
		TestStudy joined = rows.standardStudy(rows.newUser("s16-list-owner"));
		rows.join(joined.studyId(), carol, seoul(NOV_20, 10, 0), NOV_21);
		long dave = rows.newUser("s16-list-outside");
		TestStudy outside = rows.standardStudy(dave);

		JsonNode joinedDay = todayOf(carol, joined.studyId());
		clock.setInstant(seoul(NOV_29, 12, 0));
		JsonNode afterSeason = todayOf(dave, outside.studyId());

		assertThat(joinedDay.get("status").asString()).isEqualTo("NOT_JUDGED");
		assertThat(afterSeason.get("studyDay").asString()).isEqualTo("2026-11-29");
		assertThat(afterSeason.get("status").asString()).isEqualTo("NOT_JUDGED");
	}

	@Test
	@DisplayName("S16: 탈퇴한 날 다시 가입하면 오늘 현황처럼 그날도 판정한다 (R14)")
	void rejoinedOnTheSameDayIsJudgedLikeTheStatusScreen() {
		long alice = rows.newUser("s16-list-rejoin");
		TestStudy study = rows.standardStudy(alice);
		rows.leave(study.membershipId(), seoul(NOV_20, 9, 0));
		rows.join(study.studyId(), alice, seoul(NOV_20, 10, 0), NOV_21);

		JsonNode today = todayOf(alice, study.studyId());
		JsonNode status = TestApi.json(api.get(alice, "/api/studies/{studyId}/today", study.studyId()));

		assertThat(today.get("status").asString()).isEqualTo("REMAINING");
		assertThat(status.get("members").get(0).get("status").asString()).isEqualTo("REMAINING");
	}

	@Test
	@DisplayName("S16: 판정된 날이면 판정 결과를 준다")
	void judgedDayHasResult() {
		long alice = rows.newUser("s16-list-judged");
		TestStudy study = rows.standardStudy(alice);
		rows.markJudged(study.studyId(), alice, NOV_20, "FAIL");

		JsonNode today = todayOf(alice, study.studyId());

		assertThat(today.get("result").asString()).isEqualTo("FAIL");
	}

	@Test
	@DisplayName("S16: 목록의 today에는 같은 스터디의 다른 멤버가 푼 수가 섞이지 않는다")
	void todayHasOnlyMyMemberDay() {
		long alice = rows.newUser("s16-list-t19-a");
		long bob = rows.newUser("s16-list-t19-b");
		TestStudy study = rows.standardStudy(alice);
		rows.join(study.studyId(), bob, NOV_1);
		solveAndAssign(bob, "1000", seoul(NOV_20, 10, 0));

		JsonNode aliceToday = todayOf(alice, study.studyId());
		JsonNode bobToday = todayOf(bob, study.studyId());

		assertThat(aliceToday.get("status").asString()).isEqualTo("REMAINING");
		assertThat(aliceToday.get("solvedCount").asInt()).isZero();
		assertThat(bobToday.get("status").asString()).isEqualTo("DONE");
	}

	@Test
	@DisplayName("S16: 오늘이 서로 다른 두 스터디는 각자 그 스터디의 오늘 멤버 일로 정한다 (다른 날·다른 스터디 행이 섞이지 않음)")
	void eachStudyUsesItsOwnTodayRow() {
		long alice = rows.newUser("s16-list-two-days");
		// 기준 00:00 스터디는 11/20 03:00이 11/20, 기준 06:00 스터디는 같은 시각이 아직 11/19다
		TestStudy midnight = rows.standardStudy(alice);
		TestStudy sixAm = rows.standardStudy(alice, SEOUL, LocalTime.of(6, 0), 30, "");
		rows.putMemberDay(midnight.studyId(), alice, NOV_19, 0, null, seoul(NOV_19, 9, 0));
		rows.putMemberDay(midnight.studyId(), alice, NOV_20, 1, null, null);
		rows.putMemberDay(sixAm.studyId(), alice, NOV_19, 0, null, seoul(NOV_19, 9, 0));
		rows.putMemberDay(sixAm.studyId(), alice, NOV_20, 1, null, null);
		clock.setInstant(seoul(NOV_20, 3, 0));

		JsonNode midnightToday = todayOf(alice, midnight.studyId());
		JsonNode sixAmToday = todayOf(alice, sixAm.studyId());

		assertThat(midnightToday.get("studyDay").asString()).isEqualTo("2026-11-20");
		assertThat(midnightToday.get("status").asString()).isEqualTo("DONE");
		assertThat(midnightToday.get("solvedCount").asInt()).isEqualTo(1);
		assertThat(sixAmToday.get("studyDay").asString()).isEqualTo("2026-11-19");
		assertThat(sixAmToday.get("status").asString()).isEqualTo("EXEMPT");
		assertThat(sixAmToday.get("exemptReason").asString()).isEqualTo("TICKET");
		assertThat(sixAmToday.get("solvedCount").asInt()).isZero();
	}

	@Test
	@DisplayName("S16: 목록의 쿼리 수는 스터디 2개와 6개에서 같다 (architecture.md 6장 ⑤)")
	void queryCountDoesNotGrowWithStudies() {
		long few = rows.newUser("s16-list-q2");
		for (int i = 0; i < 2; i++) {
			rows.standardStudy(few);
		}
		long many = rows.newUser("s16-list-q6");
		for (int i = 0; i < 6; i++) {
			TestStudy study = rows.standardStudy(many);
			if (i % 2 == 0) {
				rows.putMemberDay(study.studyId(), many, NOV_20, 0, null, seoul(NOV_20, 9, 0));
			}
		}

		long forFew = statementsForList(few, 2);
		long forMany = statementsForList(many, 6);

		assertThat(forMany).isEqualTo(forFew);
	}

	@Test
	@DisplayName("S26: 목록의 한 줄에 그 스터디에서 요청한 사람의 지금 스트릭이 있다. 다른 멤버의 값은 없고, 판정한 날이 없으면 0이다")
	void currentStreakIsMineInEachStudy() {
		long alice = rows.newUser("s26-list-alice");
		TestStudy first = rows.standardStudy(alice);
		TestStudy second = rows.standardStudy(alice);
		TestStudy third = rows.standardStudy(alice);
		TestStudy rejoined = rows.standardStudy(alice);
		long bob = rows.newUser("s26-list-bob");
		rows.join(first.studyId(), bob, NOV_1);
		for (LocalDate day = NOV_1; !day.isAfter(NOV_19); day = day.plusDays(1)) {
			rows.markJudged(first.studyId(), bob, day, "SUCCESS");
			rows.markJudged(rejoined.studyId(), alice, day, "SUCCESS");
		}
		rows.markJudged(first.studyId(), alice, NOV_1, "FAIL");
		rows.markJudged(first.studyId(), alice, NOV_19.minusDays(1), "SUCCESS");
		rows.markJudged(first.studyId(), alice, NOV_19, "SUCCESS");
		rows.markJudged(second.studyId(), alice, NOV_19.minusDays(1), "SUCCESS");
		rows.markJudged(second.studyId(), alice, NOV_19, "FAIL");
		rows.leave(rejoined.membershipId(), seoul(NOV_19.minusDays(2), 12, 0));
		rows.join(rejoined.studyId(), alice, seoul(NOV_19.minusDays(1), 12, 0), NOV_19);

		assertThat(streakOf(alice, first.studyId())).as("실패 뒤 성공 이틀").isEqualTo(2);
		assertThat(streakOf(alice, second.studyId())).as("어제 실패").isZero();
		assertThat(streakOf(alice, third.studyId())).as("판정한 날이 없음").isZero();
		assertThat(streakOf(alice, rejoined.studyId())).as("다시 가입한 뒤 하루").isEqualTo(1);
		assertThat(streakOf(bob, first.studyId())).isEqualTo(19);
		for (JsonNode item : list(alice).get("content")) {
			assertThat(item.propertyNames()).as("다른 멤버의 스트릭이나 순위가 없다")
				.containsExactlyInAnyOrder("id", "name", "mode", "myRole", "timezone", "today", "closingDay",
						"currentStreak");
		}
	}

	private int streakOf(long userId, long studyId) {
		return list(userId).get("content")
			.valueStream()
			.filter(item -> item.get("id").asLong() == studyId)
			.findFirst()
			.orElseThrow()
			.get("currentStreak")
			.asInt();
	}

	private long statementsForList(long userId, int expectedStudies) {
		statistics.clear();
		statistics.setStatisticsEnabled(true);
		JsonNode body = list(userId);
		statistics.setStatisticsEnabled(false);
		assertThat(body.get("content").size()).isEqualTo(expectedStudies);
		return statistics.getPrepareStatementCount();
	}

}
