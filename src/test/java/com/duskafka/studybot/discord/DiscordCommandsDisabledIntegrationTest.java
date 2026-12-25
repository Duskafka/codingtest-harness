package com.duskafka.studybot.discord;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * S30: 디스코드 앱의 공개키를 설정하지 않은 서버 (결정 제안서 023). 앱은 뜨고 디스코드 명령만 꺼진다. 환경 변수가 없으면 설정은 빈 글자다 (main
 * application.yaml).
 */
@IntegrationTest
@TestPropertySource(properties = "studybot.discord.commands.public-key=")
class DiscordCommandsDisabledIntegrationTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	private TestApi api;

	private long user;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		user = new StudyDayRows(jdbc).newUser("s30-disabled");
	}

	@Test
	@DisplayName("S30: 공개키가 없는 서버는 서명이 맞는 PING에도 404로 답한다. 엔드포인트를 등록할 수 없다")
	void webhookIsNotFound() {
		MvcTestResult result = new DiscordInteractions(mvc, clock).send("{\"type\":1}");

		assertThat(result).hasStatus(404);
		assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	@DisplayName("S30: 공개키가 없는 서버는 연결 상태에서 쓸 수 없다고 알리고(available=false) 연결 코드를 주지 않는다 (409)")
	void linkCodesAreNotIssued() {
		JsonNode status = TestApi.json(api.get(user, "/api/me/discord-link"));
		assertThat(status.path("available").asBoolean(true)).isFalse();
		assertThat(status.path("linkedAt").isNull()).isTrue();

		MvcTestResult result = api.postJson(user, "/api/me/discord-link/code", "");
		assertThat(result).hasStatus(409);
		assertThat(TestApi.json(result).path("code").asString()).isEqualTo("DISCORD_COMMANDS_DISABLED");
		assertThat(new DiscordRows(jdbc).codeHashOf(user)).isEmpty();
	}

	@Test
	@DisplayName("S30: 연결해 둔 뒤 공개키를 뺀 서버에서도 연결을 해제할 수 있다")
	void existingLinksCanBeRemoved() {
		DiscordRows links = new DiscordRows(jdbc);
		links.link(user);

		assertThat(api.delete(user, "/api/me/discord-link")).hasStatus(204);

		assertThat(links.discordUserOf(user)).isEmpty();
	}

}
