package com.duskafka.studybot.discord;

import static com.duskafka.studybot.discord.DiscordInteractions.commandBody;
import static com.duskafka.studybot.discord.DiscordInteractions.newInteractionId;
import static com.duskafka.studybot.discord.DiscordInteractions.textOf;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.github.WebhookTestConfiguration;
import com.duskafka.studybot.github.WebhookTestConfiguration.DatabaseOutage;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * S30: DB에 닿지 못할 때 디스코드 명령의 답 [S34]. 200이 아닌 응답이나 늦은 응답은 디스코드에서 까닭 없이 '응답하지 않았어요'로 보여서, 실패도 읽을 수 있는
 * 글로 답한다 (결정 제안서 023). DB 장애는 {@link DatabaseOutage}로 흉내 낸다.
 */
@IntegrationTest
@Import(WebhookTestConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class DiscordDatabaseFailureIntegrationTest {

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final String FAILED = "명령을 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DatabaseOutage databaseOutage;

	private DiscordInteractions discord;

	private StudyDayRows rows;

	private TestStudy study;

	private long user;

	private long discordUser;

	@BeforeEach
	void setUp() {
		databaseOutage.stop();
		clock.setInstant(seoul(NOV_20, 10, 0));
		discord = new DiscordInteractions(mvc, clock);
		rows = new StudyDayRows(jdbc);
		user = rows.newUser("s30-outage");
		study = rows.standardStudy(user);
		discordUser = new DiscordRows(jdbc).link(user);
	}

	@AfterEach
	void tearDown() {
		databaseOutage.stop();
	}

	@Test
	@DisplayName("S30: DB에 닿지 못하면 다시 시도하라고 답하고 로그에 남긴다. 디스코드 사용자 ID는 로그에 없다. 살아난 뒤 다시 치면 처리한다")
	void failuresAreAnsweredAndLogged(CapturedOutput output) {
		int start = output.getAll().length();
		String interactionId = newInteractionId();
		String exemption = commandBody(interactionId, discordUser, "면제", Map.of());

		databaseOutage.start();
		assertThat(textOf(discord.send(exemption))).isEqualTo(FAILED);
		assertThat(textOf(discord.command(discordUser, "현황"))).isEqualTo(FAILED);
		assertThat(textOf(discord.command(discordUser, "연결", "코드", "ABCD-2345"))).isEqualTo(FAILED);
		databaseOutage.stop();

		assertThat(output.getAll().substring(start)).contains("ERROR", "디스코드 명령을 처리하지 못했어요", interactionId)
			.doesNotContain(Long.toString(discordUser), DiscordInteractions.TOKEN_PREFIX, "ABCD-2345", "ABCD2345");
		assertThat(rows.memberDay(study.studyId(), user, NOV_20)).isEmpty();
		assertThat(textOf(discord.send(exemption))).contains("남은 면제권 3/4개");
	}

	@Test
	@DisplayName("S30: DB에 닿지 못하면 자동완성은 빈 목록이고, PING에는 평소처럼 답한다")
	void autocompleteIsEmptyAndPingStillWorks() {
		databaseOutage.start();

		assertThat(discord.autocomplete(discordUser, "현황", "")).isEmpty();
		assertThat(discord.send("{\"type\":1}")).bodyJson().isStrictlyEqualTo("{\"type\":1}");
	}

}
