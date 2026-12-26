package com.duskafka.studybot.discord;

import static com.duskafka.studybot.discord.DiscordInteractions.autocompleteBody;
import static com.duskafka.studybot.discord.DiscordInteractions.commandBody;
import static com.duskafka.studybot.discord.DiscordInteractions.newDiscordUserId;
import static com.duskafka.studybot.discord.DiscordInteractions.newInteractionId;
import static com.duskafka.studybot.discord.DiscordInteractions.sign;
import static com.duskafka.studybot.discord.DiscordInteractions.textOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.progress.StudyDayRows;
import java.io.UnsupportedEncodingException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * S30 수용 기준: 디스코드 상호작용 수신 {@code POST /webhooks/discord} (5.15, 결정 제안서 023 '웹훅의 응답'). 디스코드가 보내는 헤더와 본문을 흉내 낸다.
 * 실제 디스코드 서버에서 명령이 도는지는 사람이 확인한다 (H-15). 명령마다 하는 일은 Discord…CommandIntegrationTest가 본다.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class DiscordWebhookIntegrationTest {

	private static final Instant NOW = Instant.parse("2026-11-20T12:00:00Z");

	private static final int MAX_BODY_BYTES = 64 * 1024;

	/** 엔드포인트를 저장할 때와 그 뒤 가끔 디스코드가 보내는 것. */
	private static final String PING = "{\"id\":\"1200000000000000009\",\"application_id\":\"1200000000000000001\","
			+ "\"token\":\"ping-token-of-the-test\",\"type\":1,\"version\":1}";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	private DiscordInteractions discord;

	@BeforeEach
	void setUp() {
		clock.setInstant(NOW);
		discord = new DiscordInteractions(mvc, clock);
	}

	// --- 서명 ---

	@Test
	@DisplayName("T24: 서명이 맞는 PING에는 PONG(type 1)으로 답한다")
	void t24PingIsAnsweredWithPong() {
		MvcTestResult result = discord.send(PING);

		assertThat(result).hasStatus(200);
		assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(result).bodyJson().isStrictlyEqualTo("{\"type\":1}");
	}

	@Test
	@DisplayName("T24: 본문이나 타임스탬프를 바꾼 요청은 401이다")
	void t24AlteredRequestsAreUnauthorized() {
		String timestamp = secondsOf(NOW);
		String signature = sign(timestamp, PING);

		assertUnauthorized(discord.send(PING.replace("\"type\":1", "\"type\":2"), timestamp, signature));
		assertUnauthorized(discord.send(PING + " ", timestamp, signature));
		assertUnauthorized(discord.send(PING, secondsOf(NOW.plusSeconds(1)), signature));
	}

	@Test
	@DisplayName("T24: 다른 키로 서명한 요청은 401이다. 디스코드도 가끔 일부러 틀린 서명을 보내 확인한다")
	void t24OtherKeysAreUnauthorized() {
		String timestamp = secondsOf(NOW);

		assertUnauthorized(discord.send(PING, timestamp,
				sign(DiscordInteractions.newKeyPair().getPrivate(), timestamp, PING)));
	}

	@Test
	@DisplayName("T24: 서명이나 타임스탬프 헤더가 없으면 401이다")
	void t24MissingHeadersAreUnauthorized() {
		String timestamp = secondsOf(NOW);

		assertUnauthorized(discord.send(PING, timestamp, null));
		assertUnauthorized(discord.send(PING, null, sign(timestamp, PING)));
		assertUnauthorized(discord.send(PING, null, null));
	}

	@Test
	@DisplayName("T24: 서명이 맞아도 5분보다 오래된 요청은 401이다. 엿들은 요청을 나중에 다시 보내지 못한다")
	void t24OldRequestsAreUnauthorized() {
		String timestamp = secondsOf(NOW);
		String signature = sign(timestamp, PING);

		clock.setInstant(NOW.plus(Duration.ofMinutes(5)));
		assertThat(discord.send(PING, timestamp, signature)).hasStatus(200);

		clock.advance(Duration.ofSeconds(1));
		assertUnauthorized(discord.send(PING, timestamp, signature));
	}

	// --- 모양이 틀린 요청 ---

	@ParameterizedTest
	@ValueSource(strings = { "", "JSON이 아님", "{\"type\":", "[]", "\"글자\"", "null", "{}", "{\"type\":\"1\"}", "{\"type\":3}",
			"{\"type\":5}", "{\"type\":2}", "{\"type\":2,\"id\":\"1\",\"data\":{\"name\":\"현황\"}}",
			"{\"type\":2,\"id\":\"1\",\"member\":{\"user\":{\"id\":\"사용자\"}},\"data\":{\"name\":\"현황\"}}",
			"{\"type\":2,\"id\":\"1\",\"member\":{\"user\":{\"id\":\"5\"}},\"data\":{}}",
			"{\"type\":2,\"member\":{\"user\":{\"id\":\"5\"}},\"data\":{\"name\":\"현황\"}}" })
	@DisplayName("S30: 서명이 맞아도 모르는 종류이거나 부른 사람·명령 이름·ID가 없으면 400이다")
	void malformedInteractionsAreBadRequests(String body) {
		MvcTestResult result = discord.send(body);

		assertThat(result).hasStatus(400);
		assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	@DisplayName("S30: 본문이 64KB를 넘으면 413이다. 64KB는 받는다")
	void bodySizeIsLimited() {
		String largest = PING + " ".repeat(MAX_BODY_BYTES - PING.length());

		assertThat(discord.send(largest)).hasStatus(200);
		assertThat(discord.send(largest + " ")).hasStatus(413);
	}

	@Test
	@DisplayName("S30: GET은 받지 않는다")
	void getIsNotAllowed() {
		assertThat(mvc.get().uri("/webhooks/discord")).hasStatus(405);
	}

	// --- 명령 ---

	@Test
	@DisplayName("S30: 모르는 명령(옛 이름으로 등록된 명령 등)에는 부른 사람에게만 보이는 안내로 답한다")
	void unknownCommandsAreExplained() {
		assertThat(textOf(discord.command(newDiscordUserId(), "없는명령"))).contains("모르는 명령");
	}

	@Test
	@DisplayName("S30: DM에서 친 명령은 부른 사람이 user에 온다. 서버에서 친 것과 같게 받는다")
	void commandsFromDirectMessagesAreAccepted() {
		String body = "{\"id\":\"%s\",\"type\":2,\"token\":\"t\",\"user\":{\"id\":\"%d\"},\"data\":{\"name\":\"현황\"}}"
			.formatted(newInteractionId(), newDiscordUserId());

		assertThat(textOf(discord.send(body))).contains("/연결");
	}

	// --- 남기지 않는 것 ---

	@Test
	@DisplayName("S30: PING, 자동완성, 읽기만 하는 /현황은 수신함에 남기지 않는다 (결정 제안서 023)")
	void readsAreNotStored() {
		// 연결하지 않은 사용자는 스터디를 읽기 전에 거절된다. 끝까지 답을 받는 사용자로 본다
		StudyDayRows rows = new StudyDayRows(jdbc);
		long user = rows.newUser("s30-reads");
		long studyId = rows.standardStudy(user).studyId();
		long discordUser = new DiscordRows(jdbc).link(user);
		String status = newInteractionId();
		String autocomplete = newInteractionId();

		assertThat(textOf(discord.send(commandBody(status, discordUser, "현황", Map.of())))).contains("인증 현황");
		assertThat(discord.send(autocompleteBody(autocomplete, discordUser, "현황", ""))).bodyText()
			.contains("\"" + studyId + "\"");
		discord.send(PING);

		assertThat(jdbc.sql("select count(*) from studybot.webhook_inbox where source = 'DISCORD' and delivery_id in (:ids)")
			.param("ids", List.of(status, autocomplete, "1200000000000000009"))
			.query(Long.class)
			.single()).isZero();
	}

	@Test
	@DisplayName("S30: 받거나 거절할 때 디스코드 사용자 ID와 이름, 명령 토큰, 서명, 연결 코드가 로그와 오류 응답에 없다 (9.7, 9.8)")
	void personalDataNeverReachesLogs(CapturedOutput output) throws UnsupportedEncodingException {
		int start = output.getAll().length();
		long user = newDiscordUserId();
		String timestamp = secondsOf(NOW);
		String body = commandBody(newInteractionId(), user, "연결", Map.of("코드", "ABCD-2345"));
		String signature = sign(timestamp, body);
		List<MvcTestResult> rejected = new ArrayList<>();
		rejected.add(discord.send(body + " ", timestamp, signature));
		rejected.add(discord.send(body, "12345", sign("12345", body)));
		rejected.add(discord.send(body.replace("\"name\":\"연결\"", "\"nam\":\"연결\"")));
		rejected.add(discord.send(body.substring(1)));
		rejected.add(discord.send(body + " ".repeat(MAX_BODY_BYTES)));

		discord.send(body, timestamp, signature);
		discord.command(user, "현황");
		discord.command(user, "면제");

		assertThat(rejected).extracting(result -> result.getResponse().getStatus()).containsExactly(401, 401, 400, 400, 413);
		String[] secrets = { Long.toString(user), DiscordInteractions.USERNAME, DiscordInteractions.TOKEN_PREFIX, signature,
				"ABCD-2345", "ABCD2345" };
		assertThat(output.getAll().substring(start)).contains("디스코드 상호작용을 401로 거절했어요").doesNotContain(secrets);
		for (MvcTestResult result : rejected) {
			assertThat(result.getResponse().getContentAsString()).doesNotContain(secrets);
		}
	}

	// --- 도우미 ---

	private static void assertUnauthorized(MvcTestResult result) {
		assertThat(result).hasStatus(401);
		assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
	}

	private static String secondsOf(Instant instant) {
		return Long.toString(instant.getEpochSecond());
	}

}
