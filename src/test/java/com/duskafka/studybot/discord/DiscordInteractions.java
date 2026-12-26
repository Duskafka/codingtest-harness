package com.duskafka.studybot.discord;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.TestApi;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Clock;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 디스코드가 {@code POST /webhooks/discord}로 보내는 상호작용을 흉내 낸다 (S30). 서명 키는 JVM마다 테스트 안에서 만든다. 실제 디스코드 앱의 키가
 * 아니고, 테스트는 디스코드에 접속하지 않는다. 모든 통합 테스트 컨텍스트가 같은 공개키를 받는다 ({@code DiscordTestConfiguration}).
 *
 * <p>본문은 서버에서 친 명령의 모양이다: 부른 사람은 {@code member.user}에 있고, 명령 토큰과 사용자 이름처럼 우리가 쓰지 않는 값도 들어 있다
 * (<a href="https://docs.discord.com/developers/interactions/receiving-and-responding">디스코드 문서</a>).
 */
public final class DiscordInteractions {

	/** 부른 사람에게만 보이는 응답의 표시 (메시지 flags의 EPHEMERAL, {@code 1 << 6}). */
	static final int EPHEMERAL = 64;

	/** 본문에 넣는 명령 토큰의 앞부분. 로그와 DB에 남지 않는지 볼 때 찾는다. */
	static final String TOKEN_PREFIX = "interaction-token-of-the-test-";

	/** 본문에 넣는 디스코드 사용자 이름. 로그와 DB에 남지 않는지 볼 때 찾는다. */
	static final String USERNAME = "discord-username-of-the-test";

	private static final KeyPair KEYS = newKeyPair();

	private static final AtomicLong NEXT_ID = new AtomicLong(1_300_000_000_000_000_000L);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final MockMvcTester mvc;

	private final Clock clock;

	public DiscordInteractions(MockMvcTester mvc, Clock clock) {
		this.mvc = mvc;
		this.clock = clock;
	}

	// --- 키와 서명 ---

	/** 디스코드 개발자 포털이 보여 주는 모양의 공개키: 32바이트의 hex. */
	public static String publicKeyHex() {
		return rawPublicKeyHex(KEYS);
	}

	/** Java가 주는 X.509 공개키의 마지막 32바이트가 원본 키다. */
	public static String rawPublicKeyHex(KeyPair keys) {
		byte[] encoded = keys.getPublic().getEncoded();
		return HexFormat.of().formatHex(Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length));
	}

	public static KeyPair newKeyPair() {
		try {
			return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** 이 앱의 키로 만든 서명 ({@code X-Signature-Ed25519}). 타임스탬프와 본문을 이은 글자에 서명한다. */
	static String sign(String timestamp, String body) {
		return sign(KEYS.getPrivate(), timestamp, body);
	}

	public static String sign(PrivateKey key, String timestamp, String body) {
		try {
			Signature signature = Signature.getInstance("Ed25519");
			signature.initSign(key);
			signature.update((timestamp + body).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(signature.sign());
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	// --- 본문 ---

	static String newInteractionId() {
		return Long.toString(NEXT_ID.incrementAndGet());
	}

	/** 다른 테스트와 겹치지 않는 디스코드 사용자 ID. */
	static long newDiscordUserId() {
		return NEXT_ID.incrementAndGet();
	}

	/** 서버에서 친 명령 (type 2). */
	static String commandBody(String interactionId, long discordUserId, String command, Map<String, String> options) {
		String optionsJson = options.entrySet()
			.stream()
			.map(option -> "{\"type\":3,\"name\":%s,\"value\":%s}".formatted(quoted(option.getKey()),
					quoted(option.getValue())))
			.collect(Collectors.joining(","));
		return body(interactionId, 2, discordUserId, command, optionsJson);
	}

	/** 스터디 칸에 글자를 치는 중 (type 4). */
	static String autocompleteBody(String interactionId, long discordUserId, String command, String typed) {
		return body(interactionId, 4, discordUserId, command,
				"{\"type\":3,\"name\":\"스터디\",\"value\":%s,\"focused\":true}".formatted(quoted(typed)));
	}

	private static String body(String interactionId, int type, long discordUserId, String command, String optionsJson) {
		return """
				{"id":"%s","application_id":"1200000000000000001","type":%d,"token":"%s%s","version":1,"locale":"ko",\
				"guild_id":"1200000000000000002","channel_id":"1200000000000000003","app_permissions":"0",\
				"member":{"roles":[],"permissions":"0","nick":null,\
				"user":{"id":"%d","username":"%s","global_name":"%s","avatar":null}},\
				"data":{"id":"1200000000000000004","type":1,"name":%s,"options":[%s]}}"""
			.formatted(interactionId, type, TOKEN_PREFIX, interactionId, discordUserId, USERNAME, USERNAME, quoted(command),
					optionsJson);
	}

	private static String quoted(String text) {
		return JSON.writeValueAsString(text);
	}

	// --- 보내기 ---

	/** 디스코드처럼 지금 시각으로 서명해서 보낸다. */
	MvcTestResult send(String body) {
		String timestamp = Long.toString(this.clock.instant().getEpochSecond());
		return send(body, timestamp, sign(timestamp, body));
	}

	/** 값이 {@code null}인 헤더는 붙이지 않는다. */
	MvcTestResult send(String body, @Nullable String timestamp, @Nullable String signature) {
		MockMvcRequestBuilder request = this.mvc.post()
			.uri("/webhooks/discord")
			.contentType(MediaType.APPLICATION_JSON)
			.content(body);
		if (timestamp != null) {
			request = request.header("X-Signature-Timestamp", timestamp);
		}
		if (signature != null) {
			request = request.header("X-Signature-Ed25519", signature);
		}
		return request.exchange();
	}

	/** 명령을 친다. 칸은 이름, 값, 이름, 값 순서다. */
	MvcTestResult command(long discordUserId, String command, String... optionNamesAndValues) {
		Map<String, String> options = new LinkedHashMap<>();
		for (int i = 0; i + 1 < optionNamesAndValues.length; i += 2) {
			options.put(optionNamesAndValues[i], optionNamesAndValues[i + 1]);
		}
		return send(commandBody(newInteractionId(), discordUserId, command, options));
	}

	/** 스터디 칸에 글자를 쳤을 때 뜨는 목록. */
	List<Choice> autocomplete(long discordUserId, String command, String typed) {
		MvcTestResult result = send(autocompleteBody(newInteractionId(), discordUserId, command, typed));
		assertThat(result).hasStatus(200);
		JsonNode response = TestApi.json(result);
		assertThat(response.path("type").asInt()).isEqualTo(8);
		return response.path("data")
			.path("choices")
			.valueStream()
			.map(choice -> new Choice(choice.path("name").asString(), choice.path("value").asString()))
			.toList();
	}

	// --- 응답 ---

	/**
	 * 명령의 응답에서 보이는 글 (임베드가 있으면 제목과 본문까지). 모든 명령의 응답은 부른 사람에게만 보이고 아무도 멘션하지 않아야 해서, 읽을 때마다 함께 본다.
	 */
	static String textOf(MvcTestResult result) {
		JsonNode data = dataOf(result);
		StringBuilder text = new StringBuilder(data.path("content").asString(""));
		for (JsonNode embed : data.path("embeds")) {
			text.append(embed.path("title").asString("")).append('\n').append(embed.path("description").asString(""));
		}
		return text.toString();
	}

	static JsonNode dataOf(MvcTestResult result) {
		assertThat(result).hasStatus(200);
		assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		JsonNode response = TestApi.json(result);
		assertThat(response.path("type").asInt()).as("응답 종류 (메시지)").isEqualTo(4);
		JsonNode data = response.path("data");
		assertThat(data.path("flags").asInt() & EPHEMERAL).as("부른 사람에게만 보임").isEqualTo(EPHEMERAL);
		assertThat(data.path("allowed_mentions")).as("아무도 멘션하지 않음").isEqualTo(JSON.readTree("{\"parse\":[]}"));
		return data;
	}

	/** 자동완성 목록의 한 줄. */
	record Choice(String name, String value) {
	}

}
