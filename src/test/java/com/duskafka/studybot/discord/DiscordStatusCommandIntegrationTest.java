package com.duskafka.studybot.discord;

import static com.duskafka.studybot.discord.DiscordInteractions.dataOf;
import static com.duskafka.studybot.discord.DiscordInteractions.newDiscordUserId;
import static com.duskafka.studybot.discord.DiscordInteractions.textOf;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.SolveToAssign;
import com.duskafka.studybot.progress.StudyDayAssignment;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Locale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * S30 수용 기준: {@code /현황}의 값은 같은 시각 오늘 현황(화면 6, {@code GET /api/studies/{id}/today})과 같고, 부른 사람에게만 보인다 (5.15).
 * 부른 사람에게만 보이는지({@code flags})는 {@link DiscordInteractions#textOf}가 답을 읽을 때마다 본다.
 *
 * <p>지금은 11-20(금) 10:00이다.
 */
@IntegrationTest
class DiscordStatusCommandIntegrationTest {

	private static final LocalDate NOV_18 = LocalDate.of(2026, 11, 18);

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final Instant NOW = seoul(NOV_20, 10, 0);

	private static final String NOT_FOUND = "스터디를 찾을 수 없어요.";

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

	private DiscordInteractions discord;

	private DiscordRows links;

	private StudyDayRows rows;

	private TestApi api;

	@BeforeEach
	void setUp() {
		clock.setInstant(NOW);
		discord = new DiscordInteractions(mvc, clock);
		links = new DiscordRows(jdbc);
		rows = new StudyDayRows(jdbc);
		api = new TestApi(mvc, jdbc);
	}

	// --- 화면 6과 같은 값 ---

	@Test
	@DisplayName("S30: 멤버마다 상태, 푼 수, 면제권 사용, 실패와 금액이 오늘 현황 API의 값과 같다. 방장이 부르면 수동 인증 비율도 있다")
	void ownerSeesTheSameValuesAsTheScreen() {
		Fixture fixture = fixture();

		String text = textOf(discord.command(links.link(fixture.owner()), "현황"));

		assertMatchesTheScreen(text, fixture.owner(), fixture.studyId());
		assertThat(text).as("센 풀이 셋 중 둘이 수동 인증이다").contains("수동 인증 67%");
	}

	@Test
	@DisplayName("S30: 방장이 아닌 멤버가 부르면 같은 값이지만 수동 인증 비율(selfReportRatio)은 없다")
	void membersDoNotSeeTheSelfReportRatio() {
		Fixture fixture = fixture();

		String text = textOf(discord.command(links.link(fixture.done()), "현황"));

		assertMatchesTheScreen(text, fixture.done(), fixture.studyId());
		assertThat(text).doesNotContain("수동 인증");
	}

	@Test
	@DisplayName("S30: 제목은 스터디 이름과 날짜이고 누르면 오늘 현황이 열린다. 마감은 화면과 같은 표기에 남은 시간을 더한다")
	void titleLinksToTheScreen() {
		Fixture fixture = fixture();

		JsonNode embed = dataOf(discord.command(links.link(fixture.owner()), "현황")).path("embeds").get(0);

		assertThat(embed.path("title").asString()).isEqualTo("[S09 스터디] 11/20 인증 현황");
		assertThat(embed.path("url").asString())
			.isEqualTo("https://studybot.example.invalid/studies/" + fixture.studyId() + "/today");
		assertThat(embed.path("description").asString()).startsWith(
				"마감 24:00 (<t:" + seoul(NOV_21, 0, 0).getEpochSecond() + ":R>)\n완료 2명 · 남음 1명 · 면제 1명\n내 남은 면제권 4/4개\n");
	}

	/**
	 * 답의 줄들을 오늘 현황 API의 응답으로 다시 만들어 비교한다. 문구는 화면 6({@code StudyDayPage.tsx}, {@code myDay.ts})을 따른다.
	 */
	private void assertMatchesTheScreen(String text, long viewer, long studyId) {
		MvcTestResult result = api.get(viewer, "/api/studies/{id}/today", studyId);
		assertThat(result).hasStatus(200);
		JsonNode screen = TestApi.json(result);
		JsonNode summary = screen.path("summary");
		assertThat(text).contains("완료 %d명 · 남음 %d명 · 면제 %d명".formatted(summary.path("done").asInt(),
				summary.path("remaining").asInt(), summary.path("exempt").asInt()));
		for (JsonNode member : screen.path("members")) {
			boolean me = member.path("userId").asLong() == viewer;
			assertThat(text.lines()).as("%s의 줄", member.path("login").asString())
				.contains(memberLine(member, me, screen.path("dailyGoal").asInt()));
			if (me) {
				assertThat(text).contains("내 남은 면제권 %d/4개".formatted(member.path("exemptionsRemaining").asInt()));
			}
		}
		assertThat(text.lines().filter(line -> line.startsWith("**"))).hasSize(screen.path("members").size());
	}

	private static String memberLine(JsonNode member, boolean me, int dailyGoal) {
		StringBuilder line = new StringBuilder("**").append(member.path("login").asString()).append("**");
		boolean owner = member.path("role").asString().equals("OWNER");
		if (me || owner) {
			line.append(" (").append(me && owner ? "나, 방장" : me ? "나" : "방장").append(")");
		}
		String label = label(member);
		line.append(" ").append(label);
		if (!label.equals("쉬는 날") && !label.equals("판정하지 않는 날")) {
			line.append(" · ").append(member.path("solvedCount").asInt()).append("/").append(dailyGoal).append("문제");
		}
		if (member.path("exemptionUsed").asBoolean() && !label.equals("면제권 사용")) {
			line.append(" · 면제권 사용");
		}
		if (!member.path("failCount").isNull()) {
			line.append(" · 실패 ").append(member.path("failCount").asInt()).append("번 · ")
				.append(NumberFormat.getIntegerInstance(Locale.KOREA).format(member.path("fineTotal").asInt())).append("원");
		}
		if (!member.path("selfReportRatio").isNull()) {
			line.append(" · 수동 인증 ").append(Math.round(member.path("selfReportRatio").asDouble() * 100)).append("%");
		}
		return line.toString();
	}

	private static String label(JsonNode member) {
		return switch (member.path("status").asString()) {
			case "DONE" -> "완료";
			case "REMAINING" -> "남음";
			case "EXEMPT" -> member.path("exemptReason").asString().equals("REST_DAY") ? "쉬는 날" : "면제권 사용";
			case "NOT_JUDGED" -> "판정하지 않는 날";
			default -> throw new AssertionError(member.toString());
		};
	}

	/** 하루 목표 2문제, 1회 벌금 1,000원. 화면 6에 나올 수 있는 멤버가 하나씩 있다. */
	private Fixture fixture() {
		long done = rows.newUser("s30-done");
		TestStudy study = rows.standardStudy(done);
		long studyId = study.studyId();
		jdbc.sql("""
				update studybot.study_rules set daily_goal = 2, penalty_type = 'FINE', fine_amount = 1000
				where study_id = :id
				""").param("id", studyId).update();
		solveOnGithub(done, "1000");
		for (String problemNo : new String[] { "1001", "1002" }) {
			assertThat(api.postJson(done, "/api/studies/{id}/self-reports",
					"{\"studyDay\": \"2026-11-20\", \"platform\": \"BOJ\", \"problemNo\": \"%s\"}".formatted(problemNo),
					studyId)).hasStatus(201);
		}
		rows.putMemberDay(studyId, done, NOV_18, 0, "FAIL", null);
		long owner = rows.newUser("s30-owner");
		rows.joinAsOwner(studyId, owner, NOV_1);
		rows.putMemberDay(studyId, owner, NOV_18, 0, "FAIL", null);
		rows.putMemberDay(studyId, owner, NOV_19, 0, "FAIL", null);
		long exempt = rows.newUser("s30-exempt");
		rows.join(studyId, exempt, NOV_1);
		rows.putMemberDay(studyId, exempt, NOV_20, 1, null, seoul(NOV_20, 9, 0));
		long doneWithTicket = rows.newUser("s30-done-ticket");
		rows.join(studyId, doneWithTicket, NOV_1);
		rows.putMemberDay(studyId, doneWithTicket, NOV_20, 2, null, seoul(NOV_20, 9, 0));
		rows.join(studyId, rows.newUser("s30-joined-today"), seoul(NOV_20, 9, 0), NOV_21);
		return new Fixture(studyId, owner, done);
	}

	private void solveOnGithub(long userId, String problemNo) {
		long solveId = rows.githubSolve(userId, "BOJ", problemNo, "문제", NOW);
		new TransactionTemplate(transactionManager).executeWithoutResult(
				status -> assignment.assign(new SolveToAssign(solveId, userId, "BOJ", problemNo, NOW)));
	}

	private record Fixture(long studyId, long owner, long done) {
	}

	@Test
	@DisplayName("S30: 보증금 환급 방식이면 화면처럼 보증금에서 깎일 금액으로 쓰고, 금액이 있으면 돈을 받거나 보내지 않는다고 알린다 (D6)")
	void depositAndMoneyNotice() {
		long user = rows.newUser("s30-deposit");
		TestStudy study = rows.standardStudy(user);
		long discordUser = links.link(user);
		assertThat(textOf(discord.command(discordUser, "현황"))).doesNotContain("실패", "서비스는 돈을");

		jdbc.sql("update studybot.study_rules set penalty_type = 'DEPOSIT_REFUND', fine_amount = 1500 where study_id = :id")
			.param("id", study.studyId())
			.update();
		rows.putMemberDay(study.studyId(), user, NOV_18, 0, "FAIL", null);

		assertThat(textOf(discord.command(discordUser, "현황"))).contains("실패 1번 · 보증금에서 1,500원")
			.endsWith("서비스는 돈을 받거나 보내지 않아요");
	}

	@Test
	@DisplayName("S30: 이미 판정한 날이면 판정 결과를 먼저 보여 준다")
	void judgedResultComesFirst() {
		long user = rows.newUser("s30-judged");
		TestStudy study = rows.standardStudy(user);
		rows.putMemberDay(study.studyId(), user, NOV_20, 0, "FAIL", null);

		assertThat(textOf(discord.command(links.link(user), "현황"))).contains(" (나) 실패 · 0/1문제");
	}

	@Test
	@DisplayName("S30: 쉬는 날과 기수 밖의 날에는 화면과 같은 안내가 있다")
	void restDayAndOutsideSeasonAreExplained() {
		long user = rows.newUser("s30-rest");
		rows.standardStudy(user, StudyDayRows.SEOUL, LocalTime.MIDNIGHT, 30, "FRIDAY");
		long discordUser = links.link(user);

		assertThat(textOf(discord.command(discordUser, "현황"))).contains("쉬는 날이에요. 이날은 아무도 실패로 판정하지 않아요.")
			.contains(" (나) 쉬는 날");

		clock.setInstant(seoul(LocalDate.of(2026, 12, 1), 10, 0));
		assertThat(textOf(discord.command(discordUser, "현황"))).contains("기수 밖의 날이라 아무도 판정하지 않아요.")
			.contains(" (나) 판정하지 않는 날")
			.doesNotContain("남은 면제권");
	}

	/** 화면 6에 면제권 칸이 없는 날. */
	enum NoTicketDay {

		REST_DAY, JOINED_TODAY, ALREADY_JUDGED, OUTSIDE_SEASON, CLOSED_STUDY

	}

	@ParameterizedTest
	@EnumSource(NoTicketDay.class)
	@DisplayName("S30: 쉬는 날, 가입한 날, 이미 판정한 날, 기수 밖, 닫힌 뒤에는 면제권을 쓸 일이 없어 화면처럼 남은 면제권이 없다 (R8)")
	void ticketsAreHiddenWhenTheScreenHidesThem(NoTicketDay day) {
		long user = rows.newUser("s30-no-ticket");
		switch (day) {
			case REST_DAY -> rows.standardStudy(user, StudyDayRows.SEOUL, LocalTime.MIDNIGHT, 30, "FRIDAY");
			case JOINED_TODAY -> rows.join(rows.standardStudy(rows.newUser("s30-no-ticket-other")).studyId(), user,
					seoul(NOV_20, 9, 0), NOV_21);
			case ALREADY_JUDGED -> rows.putMemberDay(rows.standardStudy(user).studyId(), user, NOV_20, 0, "FAIL", null);
			case OUTSIDE_SEASON -> {
				rows.standardStudy(user);
				clock.setInstant(seoul(LocalDate.of(2026, 12, 1), 10, 0));
			}
			case CLOSED_STUDY -> close(rows.standardStudy(user).studyId(), NOV_19);
		}

		assertThat(textOf(discord.command(links.link(user), "현황"))).contains("인증 현황").doesNotContain("남은 면제권");
	}

	@Test
	@DisplayName("S30: 다 쓴 면제권은 0개로 보이고, 기수당 면제권이 0개인 스터디는 화면처럼 면제권이 없다고 알린다")
	void studiesWithoutTicketsAreExplained() {
		long user = rows.newUser("s30-zero-ticket");
		TestStudy study = rows.standardStudy(user);
		rows.setExemptionsPerSeasonOfStudy(study.studyId(), 1);
		rows.putMemberDay(study.studyId(), user, NOV_19, 0, "EXEMPT_TICKET", seoul(NOV_19, 9, 0));
		long discordUser = links.link(user);
		assertThat(textOf(discord.command(discordUser, "현황"))).contains("내 남은 면제권 0/1개");

		TestStudy without = rows.standardStudy(user);
		rows.setExemptionsPerSeasonOfStudy(without.studyId(), 0);
		assertThat(textOf(discord.command(discordUser, "현황", "스터디", Long.toString(without.studyId()))))
			.contains("이번 기수에는 면제권이 없어요.")
			.doesNotContain("남은 면제권");
	}

	@Test
	@DisplayName("S30: 기준 시각이 02:00인 스터디의 마감은 26:00이다. 자정이 지나도 아직 전날의 현황이다")
	void deadlineFollowsTheDayBoundary() {
		long user = rows.newUser("s30-boundary");
		rows.standardStudy(user, StudyDayRows.SEOUL, LocalTime.of(2, 0), 30, "");
		clock.setInstant(seoul(NOV_21, 1, 0));

		assertThat(textOf(discord.command(links.link(user), "현황"))).contains("] 11/20 인증 현황",
				"마감 26:00 (<t:" + seoul(NOV_21, 2, 0).getEpochSecond() + ":R>)");
	}

	@Test
	@DisplayName("S30: 스터디 이름의 마크다운은 글자 그대로 보인다 (9.7 '디스코드 게시물')")
	void namesAreEscaped() {
		long user = rows.newUser("s30-escape");
		TestStudy study = rows.standardStudy(user);
		rename(study.studyId(), "**굵게** [무료](https://evil.example) @everyone");

		assertThat(textOf(discord.command(links.link(user), "현황")))
			.startsWith("[\\*\\*굵게\\*\\* \\[무료\\](https://evil.example) @everyone] 11/20 인증 현황");
	}

	@Test
	@DisplayName("S30: 멤버가 많아 디스코드의 글자 수 한도(4,096자)를 넘으면 줄 단위로 자르고 몇 명이 빠졌는지 알린다")
	void longListsAreCutByLine() {
		long user = rows.newUser("s30-crowd");
		TestStudy study = rows.standardStudy(user);
		for (int i = 0; i < 129; i++) {
			rows.join(study.studyId(), rows.newUser("s30-a-rather-long-github-login"), NOV_1);
		}

		String description = dataOf(discord.command(links.link(user), "현황")).path("embeds").get(0).path("description")
			.asString();

		assertThat(description.length()).isBetween(3900, 4096);
		long shown = description.lines().filter(line -> line.startsWith("**")).count();
		assertThat(description).endsWith("외 " + (130 - shown) + "명은 화면에서 볼 수 있어요");
	}

	// --- 스터디 고르기 ---

	@Test
	@DisplayName("S30: 인자로 고른 스터디를 보여 준다. 여럿인데 인자가 없으면 고르라고 안내한다")
	void showsTheChosenStudy() {
		long user = rows.newUser("s30-choose");
		long first = rows.standardStudy(user).studyId();
		rename(first, "알고리즘");
		rename(rows.standardStudy(user).studyId(), "자료구조");
		long discordUser = links.link(user);

		assertThat(textOf(discord.command(discordUser, "현황", "스터디", Long.toString(first)))).startsWith("[알고리즘]");
		assertThat(textOf(discord.command(discordUser, "현황"))).contains("스터디", "골라").doesNotContain("인증 현황");
	}

	@Test
	@DisplayName("S30: 스터디를 고르지 않으면 닫힌 스터디는 하는 스터디가 없을 때만 센다. 하는 스터디가 하나면 그것이 보이고, 닫힌 것은 골라서 본다 (5.15)")
	void closedStudiesCountOnlyWhenNoneIsOpen() {
		long user = rows.newUser("s30-closed");
		long closed = rows.standardStudy(user).studyId();
		rename(closed, "닫은 곳");
		close(closed, NOV_19);
		long discordUser = links.link(user);
		assertThat(textOf(discord.command(discordUser, "현황"))).startsWith("[닫은 곳]")
			.contains("닫힌 스터디예요. 11/19까지의 풀이만 세요.")
			.doesNotContain("마감");

		rename(rows.standardStudy(user).studyId(), "하는 곳");
		assertThat(textOf(discord.command(discordUser, "현황"))).startsWith("[하는 곳]");
		assertThat(textOf(discord.command(discordUser, "현황", "스터디", Long.toString(closed)))).startsWith("[닫은 곳]");
	}

	@Test
	@DisplayName("S30: 닫힌 것만 여럿이거나 하는 스터디가 여럿이면 고르라고 안내한다. 오늘 닫히는 스터디는 아직 하는 스터디다 (5.15)")
	void asksToChooseWhenMoreThanOneCounts() {
		long user = rows.newUser("s30-many");
		long discordUser = links.link(user);
		close(rows.standardStudy(user).studyId(), NOV_18);
		close(rows.standardStudy(user).studyId(), NOV_19);
		assertThat(textOf(discord.command(discordUser, "현황"))).contains("스터디", "골라").doesNotContain("인증 현황");

		long closingToday = rows.standardStudy(user).studyId();
		rename(closingToday, "오늘까지 하는 곳");
		close(closingToday, NOV_20);
		assertThat(textOf(discord.command(discordUser, "현황"))).startsWith("[오늘까지 하는 곳]");

		rows.standardStudy(user);
		assertThat(textOf(discord.command(discordUser, "현황"))).contains("스터디", "골라").doesNotContain("인증 현황");
	}

	@Test
	@DisplayName("S30: 닫기를 예약한 스터디는 마지막 날까지 열린 스터디이고, 언제 닫히는지 알린다")
	void closingStudiesAreStillOpen() {
		long user = rows.newUser("s30-closing");
		long studyId = rows.standardStudy(user).studyId();
		close(studyId, NOV_20);

		assertThat(textOf(discord.command(links.link(user), "현황"))).contains("11/20까지 하고 닫히는 스터디예요.", "마감 24:00");
	}

	@Test
	@DisplayName("S30: 참여 중인 스터디가 없으면 그렇게 알린다. 나간 스터디는 세지 않는다")
	void noStudies() {
		long user = rows.newUser("s30-none");
		long discordUser = links.link(user);
		assertThat(textOf(discord.command(discordUser, "현황"))).contains("참여 중인 스터디가 없어요");

		rows.leave(rows.standardStudy(user).membershipId(), seoul(NOV_20, 9, 0));
		assertThat(textOf(discord.command(discordUser, "현황"))).contains("참여 중인 스터디가 없어요");
	}

	@Test
	@DisplayName("S30: 목록에서 고르지 않고 이름을 직접 쳐서 보내면 목록에서 고르라고 안내한다")
	void typedNamesAreNotGuessed() {
		long user = rows.newUser("s30-typed");
		rename(rows.standardStudy(user).studyId(), "알고리즘");
		long discordUser = links.link(user);

		for (String typed : new String[] { "알고리즘", "-1", "1.5", "99999999999999999999" }) {
			assertThat(textOf(discord.command(discordUser, "현황", "스터디", typed))).as(typed).contains("목록", "골라");
		}
	}

	@Test
	@DisplayName("T19: 멤버가 아닌 스터디는 ID를 알아도 볼 수 없다. 없는 스터디와 같은 말로 답한다")
	void t19OtherStudiesAreNotFound() {
		long user = rows.newUser("s30-t19");
		rows.standardStudy(user);
		long others = rows.standardStudy(rows.newUser("s30-t19-other")).studyId();
		long discordUser = links.link(user);

		assertThat(textOf(discord.command(discordUser, "현황", "스터디", Long.toString(others)))).isEqualTo(NOT_FOUND);
		assertThat(textOf(discord.command(discordUser, "현황", "스터디", "987654321"))).isEqualTo(NOT_FOUND);
		assertThat(TestApi.json(api.get(user, "/api/studies/{id}/today", others)).path("detail").asString())
			.isEqualTo(NOT_FOUND);
	}

	@Test
	@DisplayName("S30: 연결하지 않은 디스코드 사용자에게는 연결 방법을 알려 준다")
	void unlinkedUsersAreToldHowToLink() {
		assertThat(textOf(discord.command(newDiscordUserId(), "현황"))).contains("/연결 코드:",
				"https://studybot.example.invalid/notifications");
	}

	// --- 도우미 ---

	private void rename(long studyId, String name) {
		jdbc.sql("update studybot.studies set name = :name where id = :id").param("name", name).param("id", studyId).update();
	}

	private void close(long studyId, LocalDate closingDay) {
		jdbc.sql("update studybot.studies set closing_day = :day where id = :id")
			.param("day", closingDay)
			.param("id", studyId)
			.update();
	}

}
