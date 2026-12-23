package com.duskafka.studybot.progress;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * S26 수용 기준: 스트릭과 기록·통계 ({@code GET /api/studies/{id}/stats}, domain-rules 3.1 '스트릭', api.md 4.4).
 *
 * <p>기본 스터디: 서울, 기준 시각 00:00, 유예 30분, 목표 1문제, 1기 11-01~11-28 ({@link StudyDayRows#standardStudy}). 스터디를 만든 날은
 * 2026-10-01이고 지금은 2026-11-20 12:00이다. 판정이 실제로 바뀌는 흐름(R4·R11)은 {@code appeal.StatsCorrectionIntegrationTest}가 본다.
 */
@IntegrationTest
class MemberStatsIntegrationTest {

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final String SUCCESS = "SUCCESS";

	private static final String FAIL = "FAIL";

	private static final String REST = "EXEMPT_REST";

	private static final String TICKET = "EXEMPT_TICKET";

	/** 판정 전인 날의 표시 (결과도 까닭도 없음). */
	private static final String PENDING = "(판정 전)";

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

	private StudyDayRows rows;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		api = new TestApi(mvc, jdbc);
		clock.setInstant(seoul(NOV_20, 12, 0));
	}

	// --- 스트릭 ---

	@Test
	@DisplayName("S26: 성공, 쉬는 날, 성공, 면제권, 성공이면 3이다. 그 뒤 실패하면 지금 스트릭은 0이고 가장 긴 스트릭은 그대로다")
	void exemptDaysAreSkippedAndFailureBreaks() {
		long alice = rows.newUser("s26-example");
		TestStudy study = rows.standardStudy(alice);
		judged(study.studyId(), alice, NOV_1, SUCCESS, REST, SUCCESS, TICKET, SUCCESS);

		assertStreaks(stats(alice, study.studyId()), 3, 3);

		judged(study.studyId(), alice, NOV_1.plusDays(5), FAIL);

		assertStreaks(stats(alice, study.studyId()), 0, 3);
	}

	@Test
	@DisplayName("S26: 실패 앞뒤로 나뉜 날들에서 지금 스트릭은 마지막 실패 뒤의 성공 수, 가장 긴 스트릭은 가장 많이 이어진 성공 수다")
	void longestIsTheLongestRunBetweenFailures() {
		long alice = rows.newUser("s26-longest");
		TestStudy study = rows.standardStudy(alice);
		// 1 | 4 (면제 둘을 건너뜀) | 0 | 2
		judged(study.studyId(), alice, NOV_1, SUCCESS, FAIL, SUCCESS, SUCCESS, REST, SUCCESS, TICKET, SUCCESS, FAIL, FAIL,
				SUCCESS, SUCCESS);

		assertStreaks(stats(alice, study.studyId()), 2, 4);
	}

	@Test
	@DisplayName("S26: 성공·실패·쉬는 날·면제권·기수 밖·판정 전 오늘이 모두 섞여도 지금 스트릭과 가장 긴 스트릭이 손으로 센 값과 같다")
	void everyKindOfDayMatchesHandCount() {
		long alice = rows.newUser("s26-mixed");
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, NOV_1, nov(10));
		// 11-11, 11-12는 기수 밖이다.
		rows.addSeason(studyId, 2, nov(13), NOV_28);
		rows.join(studyId, alice, NOV_1);
		judged(studyId, alice, NOV_1, SUCCESS, FAIL, SUCCESS, REST, SUCCESS, TICKET, SUCCESS, SUCCESS, SUCCESS, SUCCESS);
		judged(studyId, alice, nov(13), SUCCESS, FAIL, SUCCESS, REST, SUCCESS, TICKET, SUCCESS);
		rows.putMemberDay(studyId, alice, NOV_20, 1, null, null);

		// 가장 긴 것: 11-3, 5, 7, 8, 9, 10, 13. 지금: 11-15, 17, 19
		assertStreaks(stats(alice, studyId), 3, 7);
	}

	@Test
	@DisplayName("S26: 판정 전인 오늘은 목표를 채웠어도, 아직 못 풀었어도 지금 스트릭을 늘리지도 끊지도 않는다")
	void todayBeforeJudgmentIsSkipped() {
		long solved = rows.newUser("s26-today-solved");
		TestStudy study = rows.standardStudy(solved);
		long unsolved = rows.newUser("s26-today-unsolved");
		rows.join(study.studyId(), unsolved, NOV_1);
		judged(study.studyId(), solved, NOV_20.minusDays(2), SUCCESS, SUCCESS);
		judged(study.studyId(), unsolved, NOV_20.minusDays(2), SUCCESS, SUCCESS);
		rows.putMemberDay(study.studyId(), solved, NOV_20, 1, null, null);

		assertStreaks(stats(solved, study.studyId()), 2, 2);
		assertStreaks(stats(unsolved, study.studyId()), 2, 2);
	}

	@Test
	@DisplayName("S26: 스트릭은 기수 경계와 기수 밖인 날을 넘어 이어진다")
	void streakContinuesAcrossSeasons() {
		long alice = rows.newUser("s26-seasons");
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, NOV_1, nov(10));
		// 11-11, 11-12는 기수 밖이다.
		rows.addSeason(studyId, 2, nov(13), NOV_28);
		rows.join(studyId, alice, NOV_1);
		judged(studyId, alice, nov(9), SUCCESS, SUCCESS);
		judged(studyId, alice, nov(13), SUCCESS);

		assertStreaks(stats(alice, studyId), 3, 3);
	}

	@Test
	@DisplayName("S26: 탈퇴한 뒤 다시 가입하면 지금 스트릭도 가장 긴 스트릭도 다시 가입한 뒤의 날로만 센다")
	void rejoiningStartsOver() {
		long alice = rows.newUser("s26-rejoin");
		TestStudy study = rows.standardStudy(alice);
		judged(study.studyId(), alice, nov(5), SUCCESS, SUCCESS, SUCCESS, SUCCESS, SUCCESS);
		rows.leave(study.membershipId(), seoul(nov(9), 12, 0));
		rows.join(study.studyId(), alice, seoul(nov(12), 10, 0), nov(13));

		assertStreaks(stats(alice, study.studyId()), 0, 0);

		judged(study.studyId(), alice, nov(13), SUCCESS, SUCCESS, FAIL, SUCCESS);

		assertStreaks(stats(alice, study.studyId()), 1, 2);
	}

	@Test
	@DisplayName("S26: 탈퇴한 날 바로 다시 가입해도 처음부터 센다. 앞 멤버십으로 판정한 그날은 세지 않는다")
	void rejoiningOnTheSameDayStartsOver() {
		long alice = rows.newUser("s26-rejoin-same-day");
		TestStudy study = rows.standardStudy(alice);
		rows.leave(study.membershipId(), seoul(nov(10), 12, 0));
		rows.join(study.studyId(), alice, seoul(nov(10), 13, 0), nov(11));
		judged(study.studyId(), alice, nov(8), SUCCESS, SUCCESS, SUCCESS, SUCCESS, SUCCESS);

		assertStreaks(stats(alice, study.studyId()), 2, 2);
	}

	// --- 달력 ---

	@Test
	@DisplayName("S26: 달력은 이번 달 1일부터 오늘까지 판정한 날의 결과와 판정하지 않는 날의 까닭(가입 전, 탈퇴 뒤, 기수 밖)을 가른다")
	void calendarSeparatesResultsFromDaysNotJudged() {
		long alice = rows.newUser("s26-calendar");
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, NOV_1, nov(16));
		// 11-17은 기수 밖이다.
		rows.addSeason(studyId, 2, nov(18), NOV_28);
		long first = rows.join(studyId, alice, seoul(nov(3), 10, 0), nov(4));
		rows.leave(first, seoul(nov(10), 12, 0));
		rows.join(studyId, alice, seoul(nov(13), 10, 0), nov(14));
		judged(studyId, alice, nov(4), SUCCESS, FAIL, REST, TICKET, SUCCESS, SUCCESS, SUCCESS);
		judged(studyId, alice, nov(14), SUCCESS, FAIL, SUCCESS);
		judged(studyId, alice, nov(18), SUCCESS);

		JsonNode calendar = stats(alice, studyId).get("calendar");

		assertThat(calendar.get("month").asString()).isEqualTo("2026-11");
		assertThat(calendar.get("firstMonth").asString()).as("스터디를 만든 달").isEqualTo("2026-10");
		assertThat(calendar.get("today").asString()).isEqualTo("2026-11-20");
		Map<LocalDate, String> expected = new TreeMap<>();
		put(expected, nov(1), "BEFORE_JUDGING", "BEFORE_JUDGING", "BEFORE_JUDGING");
		put(expected, nov(4), SUCCESS, FAIL, REST, TICKET, SUCCESS, SUCCESS, SUCCESS);
		put(expected, nov(11), "AFTER_LEAVING", "AFTER_LEAVING", "BEFORE_JUDGING");
		put(expected, nov(14), SUCCESS, FAIL, SUCCESS, "OUTSIDE_SEASON", SUCCESS);
		// 11-19는 배치가 아직 판정하지 않았고 11-20은 오늘이다.
		put(expected, nov(19), PENDING, PENDING);
		assertThat(daysOf(calendar)).containsExactlyEntriesOf(expected);
	}

	@Test
	@DisplayName("S26: 1기를 시작하기 전에 가입하면 가입한 날부터 1기 전날까지는 기수 밖이고, 그 앞만 가입 전이다")
	void joiningBeforeTheFirstSeasonIsOutsideSeason() {
		long alice = rows.newUser("s26-before-season");
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, nov(6), 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, nov(6), NOV_28);
		rows.join(studyId, alice, seoul(nov(3), 10, 0), nov(6));
		judged(studyId, alice, nov(6), SUCCESS);

		Map<LocalDate, String> expected = new TreeMap<>();
		put(expected, nov(1), "BEFORE_JUDGING", "BEFORE_JUDGING", "OUTSIDE_SEASON", "OUTSIDE_SEASON", "OUTSIDE_SEASON",
				SUCCESS);
		assertThat(daysOf(stats(alice, studyId).get("calendar"))).containsAllEntriesOf(expected);
	}

	@Test
	@DisplayName("S26: 판정 결과가 있는 날은 지금 기수·멤버십으로 보면 판정하지 않을 날이어도 결과를 보인다")
	void resultWinsOverReason() {
		long alice = rows.newUser("s26-result-first");
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, NOV_1, nov(10));
		rows.join(studyId, alice, NOV_1);
		judged(studyId, alice, nov(11), SUCCESS);

		assertThat(daysOf(stats(alice, studyId).get("calendar"))).containsEntry(nov(11), SUCCESS)
			.containsEntry(nov(12), "OUTSIDE_SEASON");
	}

	@Test
	@DisplayName("S26: 지난 달을 고르면 그 달 1일부터 말일까지 준다. 스트릭은 고른 달과 상관없다")
	void pastMonthIsWhole() {
		long alice = rows.newUser("s26-past-month");
		TestStudy study = rows.standardStudy(alice);
		rows.addSeason(study.studyId(), 2, NOV_28.plusDays(1), LocalDate.of(2026, 12, 26));
		judged(study.studyId(), alice, NOV_28, SUCCESS, SUCCESS, SUCCESS, SUCCESS);
		clock.setInstant(seoul(LocalDate.of(2026, 12, 3), 12, 0));

		JsonNode november = stats(alice, study.studyId(), "month", "2026-11");

		Map<LocalDate, String> days = daysOf(november.get("calendar"));
		assertThat(days).hasSize(30).containsEntry(LocalDate.of(2026, 11, 30), SUCCESS).containsEntry(nov(27), PENDING);
		assertThat(november.get("calendar").get("today").asString()).isEqualTo("2026-12-03");
		assertStreaks(november, 4, 4);
		assertThat(daysOf(stats(alice, study.studyId()).get("calendar"))).as("이번 달은 오늘까지")
			.hasSize(3)
			.containsEntry(LocalDate.of(2026, 12, 1), SUCCESS);
	}

	@Test
	@DisplayName("S26: 이번 달과 오늘은 하루 기준 시각으로 센 스터디 일이다. 12-01 02:00이라도 기준 시각이 04:00이면 11월이다")
	void monthFollowsTheStudyDay() {
		long alice = rows.newUser("s26-boundary");
		TestStudy study = rows.standardStudy(alice, SEOUL, LocalTime.of(4, 0), 30, "");
		clock.setInstant(seoul(LocalDate.of(2026, 12, 1), 2, 0));

		JsonNode calendar = stats(alice, study.studyId()).get("calendar");

		assertThat(calendar.get("month").asString()).isEqualTo("2026-11");
		assertThat(calendar.get("today").asString()).isEqualTo("2026-11-30");
		assertThat(daysOf(calendar)).hasSize(30).containsEntry(LocalDate.of(2026, 11, 29), "OUTSIDE_SEASON");
		assertThat(statsResult(alice, study.studyId(), "month", "2026-12")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@ParameterizedTest(name = "month={0}")
	@ValueSource(strings = { "2026-13", "2026-11-20", "11월", "2026-12", "2026-09" })
	@DisplayName("S26: 형식이 틀린 달, 아직 오지 않은 달, 스터디가 생기기 전 달은 400이다")
	void unacceptableMonthIsBadRequest(String month) {
		long alice = rows.newUser("s26-bad-month");
		TestStudy study = rows.standardStudy(alice);

		assertThat(statsResult(alice, study.studyId(), "month", month)).hasStatus(HttpStatus.BAD_REQUEST);
	}

	// --- 플랫폼 분포 ---

	@Test
	@DisplayName("S26: 플랫폼 분포는 이 스터디에서 센 풀이를 달과 상관없이 모두, 많은 것부터 센다. 수동 인증은 넣고 확인 대기, 다른 스터디, 다른 멤버의 풀이는 뺀다")
	void platformsCountSolvesCountedInThisStudy() {
		long alice = rows.newUser("s26-platforms");
		TestStudy study = rows.standardStudy(alice);
		long bob = rows.newUser("s26-platforms-other");
		rows.join(study.studyId(), bob, NOV_1);
		clock.setInstant(seoul(nov(2), 12, 0));
		assignSolve(rows.githubSolve(alice, "PROGRAMMERS", "42576", "완주하지 못한 선수", clock.instant()), alice, "PROGRAMMERS",
				"42576");
		assignSolve(rows.githubSolve(alice, "PROGRAMMERS", "42577", "전화번호 목록", clock.instant()), alice, "PROGRAMMERS",
				"42577");
		assignSolve(rows.githubSolve(alice, "LEETCODE", "1", "Two Sum", clock.instant()), alice, "LEETCODE", "1");
		assignSolve(rows.githubSolve(bob, "LEETCODE", "2", "Add Two Numbers", clock.instant()), bob, "LEETCODE", "2");
		clock.setInstant(seoul(nov(3), 12, 0));
		// 수동 인증도 센 풀이다
		assignSolve(rows.solve(alice, "BOJ", "1001", clock.instant()), alice, "BOJ", "1001");
		rows.pendingSolve(alice, clock.instant(), "solutions/unknown/Main.java");
		// 이 뒤에 가입한 스터디의 풀이는 이 스터디 분포에 두 번 세지 않는다.
		TestStudy other = rows.standardStudy(alice);
		clock.setInstant(seoul(LocalDate.of(2026, 12, 1), 12, 0));

		assertThat(platformsOf(stats(alice, study.studyId()))).containsExactly("PROGRAMMERS 2", "BOJ 1", "LEETCODE 1");
		assertThat(platformsOf(stats(alice, study.studyId(), "month", "2026-10"))).as("고른 달과 상관없이 누적")
			.containsExactly("PROGRAMMERS 2", "BOJ 1", "LEETCODE 1");
		assertThat(platformsOf(stats(alice, other.studyId()))).isEmpty();
		assertThat(platformsOf(stats(alice, study.studyId(), "userId", Long.toString(bob)))).containsExactly("LEETCODE 1");
	}

	// --- 다른 멤버의 통계와 권한 ---

	@Test
	@DisplayName("S26: 멤버는 같은 스터디 다른 멤버의 통계를 본다. 응답은 그 사람 것뿐이고 순위가 없다")
	void memberSeesAnotherMembersStats() {
		long alice = rows.newUser("s26-viewed");
		TestStudy study = rows.standardStudy(alice);
		long bob = rows.newUser("s26-viewer");
		rows.join(study.studyId(), bob, NOV_1);
		judged(study.studyId(), alice, nov(18), SUCCESS, SUCCESS);
		judged(study.studyId(), bob, nov(18), FAIL, FAIL);

		JsonNode body = stats(bob, study.studyId(), "userId", Long.toString(alice));

		assertThat(body.get("studyId").asLong()).isEqualTo(study.studyId());
		assertThat(body.get("userId").asLong()).isEqualTo(alice);
		assertThat(body.get("login").asString()).startsWith("s26-viewed-");
		assertStreaks(body, 2, 2);
		assertThat(daysOf(body.get("calendar"))).containsEntry(nov(18), SUCCESS);
		assertThat(body.propertyNames()).containsExactlyInAnyOrder("studyId", "userId", "login", "avatarUrl",
				"currentStreak", "longestStreak", "platforms", "calendar");
		assertThat(stats(bob, study.studyId()).get("userId").asLong()).as("userId가 없으면 나").isEqualTo(bob);
	}

	@Test
	@DisplayName("S26: 지금 멤버가 아닌 사람(나간 멤버, 다른 스터디 멤버, 없는 사용자)의 통계는 404다")
	void statsOfSomeoneNotInTheStudyIsNotFound() {
		long alice = rows.newUser("s26-target-viewer");
		TestStudy study = rows.standardStudy(alice);
		long left = rows.newUser("s26-target-left");
		rows.leave(rows.join(study.studyId(), left, NOV_1), seoul(nov(19), 12, 0));
		judged(study.studyId(), left, nov(18), SUCCESS);
		long stranger = rows.newUser("s26-target-stranger");
		rows.standardStudy(stranger);

		for (long target : List.of(left, stranger, Long.MAX_VALUE)) {
			assertThat(statsResult(alice, study.studyId(), "userId", Long.toString(target))).as("대상 " + target)
				.hasStatus(HttpStatus.NOT_FOUND);
		}
	}

	@Test
	@DisplayName("T19: 멤버가 아닌 스터디의 통계는 404다. 나간 멤버와 내보내진 멤버도 404이고, 로그인하지 않으면 401이다")
	void statsAreForMembersOnly() {
		long alice = rows.newUser("s26-t19-member");
		TestStudy study = rows.standardStudy(alice);
		long stranger = rows.newUser("s26-t19-stranger");
		rows.standardStudy(stranger);
		long left = rows.newUser("s26-t19-left");
		rows.leave(rows.join(study.studyId(), left, NOV_1), seoul(NOV_20, 11, 0));
		long removed = rows.newUser("s26-t19-removed");
		long removedMembership = rows.join(study.studyId(), removed, NOV_1);
		rows.leave(removedMembership, seoul(NOV_20, 11, 0));
		jdbc.sql("update studybot.memberships set removed = true where id = :id").param("id", removedMembership).update();

		for (long outsider : List.of(stranger, left, removed)) {
			assertThat(statsResult(outsider, study.studyId())).hasStatus(HttpStatus.NOT_FOUND);
			assertThat(statsResult(outsider, study.studyId(), "userId", Long.toString(alice)))
				.hasStatus(HttpStatus.NOT_FOUND);
		}
		assertThat(api.getAnonymous("/api/studies/{id}/stats", study.studyId())).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	// --- 도우미 ---

	private static LocalDate nov(int day) {
		return LocalDate.of(2026, 11, day);
	}

	/** {@code from}부터 하루씩 판정 결과를 넣는다. */
	private void judged(long studyId, long userId, LocalDate from, String... results) {
		for (int i = 0; i < results.length; i++) {
			rows.markJudged(studyId, userId, from.plusDays(i), results[i]);
		}
	}

	private static void put(Map<LocalDate, String> days, LocalDate from, String... values) {
		for (int i = 0; i < values.length; i++) {
			days.put(from.plusDays(i), values[i]);
		}
	}

	/** 지금 시각에 받은 풀이를 실제 배정에 맡긴다. */
	private void assignSolve(long solveId, long userId, String platform, String problemNo) {
		Instant receivedAt = clock.instant();
		new TransactionTemplate(transactionManager).executeWithoutResult(
				status -> assignment.assign(new SolveToAssign(solveId, userId, platform, problemNo, receivedAt)));
	}

	private MvcTestResult statsResult(long userId, long studyId, String... params) {
		return api.getWithParams(userId, "/api/studies/" + studyId + "/stats", params);
	}

	private JsonNode stats(long userId, long studyId, String... params) {
		MvcTestResult result = statsResult(userId, studyId, params);
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result);
	}

	private static void assertStreaks(JsonNode stats, int current, int longest) {
		assertThat(stats.get("currentStreak").asInt()).as("지금 스트릭").isEqualTo(current);
		assertThat(stats.get("longestStreak").asInt()).as("가장 긴 스트릭").isEqualTo(longest);
	}

	/** 날마다 결과나 판정하지 않은 까닭. 둘 다 없으면 {@link #PENDING}, 둘 다 있으면 실패한다. */
	private static Map<LocalDate, String> daysOf(JsonNode calendar) {
		Map<LocalDate, String> days = new TreeMap<>();
		for (JsonNode day : calendar.get("days")) {
			String result = day.get("result").asString(null);
			String reason = day.get("notJudgedReason").asString(null);
			assertThat(result == null || reason == null).as("결과와 까닭은 함께 있지 않다: " + day).isTrue();
			String value = result != null ? result : reason != null ? reason : PENDING;
			days.put(LocalDate.parse(day.get("studyDay").asString()), value);
		}
		return days;
	}

	private static List<String> platformsOf(JsonNode stats) {
		return stats.get("platforms")
			.valueStream()
			.map(row -> row.get("platform").asString() + " " + row.get("count").asLong())
			.toList();
	}

}
