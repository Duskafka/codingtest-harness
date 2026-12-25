package com.duskafka.studybot.discord;

import static com.duskafka.studybot.discord.DiscordInteractions.newDiscordUserId;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.discord.DiscordInteractions.Choice;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** S30: {@code /현황}과 {@code /면제}의 스터디 칸에 글자를 치면 뜨는 목록 (5.15 '명령 인자로 내 스터디 중 하나를 골라요'). */
@IntegrationTest
class DiscordAutocompleteIntegrationTest {

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	private DiscordInteractions discord;

	private StudyDayRows rows;

	private long user;

	private long discordUser;

	@BeforeEach
	void setUp() {
		clock.setInstant(seoul(NOV_20, 10, 0));
		discord = new DiscordInteractions(mvc, clock);
		rows = new StudyDayRows(jdbc);
		user = rows.newUser("s30-autocomplete");
		discordUser = new DiscordRows(jdbc).link(user);
	}

	@ParameterizedTest
	@ValueSource(strings = { "현황", "면제" })
	@DisplayName("S30, T19: 내 스터디만 이름으로 보이고 값은 스터디 ID다. 나간 스터디와 남의 스터디는 없다")
	void onlyMyStudiesAreListed(String command) {
		long first = newStudy("알고리즘");
		long second = newStudy("자료구조");
		rows.leave(rows.standardStudy(user).membershipId(), seoul(NOV_20, 9, 0));
		rows.standardStudy(rows.newUser("s30-other"));

		assertThat(discord.autocomplete(discordUser, command, "")).containsExactly(choice("자료구조", second),
				choice("알고리즘", first));
	}

	@Test
	@DisplayName("S30: 치는 대로 이름에 그 글자가 들어 있는 것만 남는다. 대소문자는 가리지 않는다")
	void typedTextNarrowsTheList() {
		long algorithm = newStudy("Algorithm 스터디");
		newStudy("자료구조 스터디");

		assertThat(discord.autocomplete(discordUser, "현황", "algo")).containsExactly(choice("Algorithm 스터디", algorithm));
		assertThat(discord.autocomplete(discordUser, "현황", " 스터디 ")).hasSize(2);
		assertThat(discord.autocomplete(discordUser, "현황", "없는 이름")).isEmpty();
	}

	@Test
	@DisplayName("S30: 이름이 같은 스터디가 여럿이면 ID를 붙여 가른다")
	void sameNamesAreToldApart() {
		long first = newStudy("알고리즘");
		long second = newStudy("알고리즘");
		long other = newStudy("자료구조");

		assertThat(discord.autocomplete(discordUser, "현황", "")).containsExactly(choice("자료구조", other),
				choice("알고리즘 (#" + second + ")", second), choice("알고리즘 (#" + first + ")", first));
	}

	@Test
	@DisplayName("S30: 닫힌 스터디는 뒤에 '(닫힘)'으로 보인다")
	void closedStudiesComeLast() {
		long open = newStudy("하는 곳");
		long closed = newStudy("닫은 곳");
		jdbc.sql("update studybot.studies set closing_day = :day where id = :id")
			.param("day", NOV_20.minusDays(1))
			.param("id", closed)
			.update();

		assertThat(discord.autocomplete(discordUser, "현황", "")).containsExactly(choice("하는 곳", open),
				choice("닫은 곳 (닫힘)", closed));
	}

	@Test
	@DisplayName("S30: 디스코드 한도인 25개까지만 준다. 더 많으면 글자를 쳐서 찾을 수 있다. 이름은 100자를 넘지 않는다")
	void listIsLimited() {
		long oldest = newStudy("가장 먼저 만든 곳");
		for (int i = 0; i < 55; i++) {
			newStudy("🧩".repeat(50));
		}

		assertThat(discord.autocomplete(discordUser, "현황", "")).hasSize(25)
			.allSatisfy(choice -> assertThat(choice.name().length()).isLessThanOrEqualTo(100))
			.allSatisfy(choice -> assertThat(choice.name()).endsWith("(#" + choice.value() + ")").doesNotContain("?"));
		assertThat(discord.autocomplete(discordUser, "현황", "먼저")).containsExactly(choice("가장 먼저 만든 곳", oldest));
	}

	@Test
	@DisplayName("S30: 연결하지 않은 디스코드 사용자, 스터디 칸이 없는 명령, 모르는 명령에는 빈 목록이다")
	void nothingToChooseFrom() {
		newStudy("알고리즘");

		assertThat(discord.autocomplete(newDiscordUserId(), "현황", "")).isEmpty();
		assertThat(discord.autocomplete(discordUser, "연결", "")).isEmpty();
		assertThat(discord.autocomplete(discordUser, "없는명령", "")).isEmpty();
	}

	private long newStudy(String name) {
		long studyId = rows.standardStudy(user).studyId();
		jdbc.sql("update studybot.studies set name = :name where id = :id").param("name", name).param("id", studyId).update();
		return studyId;
	}

	private static Choice choice(String name, long studyId) {
		return new Choice(name, Long.toString(studyId));
	}

}
