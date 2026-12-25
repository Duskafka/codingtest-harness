package com.duskafka.studybot.discord.webhook;

import com.duskafka.studybot.common.error.BadRequestException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.error.UnauthorizedException;
import com.duskafka.studybot.common.inbox.WebhookBodyReader;
import com.duskafka.studybot.common.inbox.WebhookBodyTooLargeException;
import com.duskafka.studybot.discord.command.DiscordCommands;
import com.duskafka.studybot.discord.command.SlashCommand;
import com.duskafka.studybot.discord.config.DiscordCommandsProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 디스코드 상호작용 {@code POST /webhooks/discord} (S30 만들 것 2, 5.15, api.md 4.4, 결정 제안서 023). 디스코드는 3초 안에 첫 응답을 바란다. 명령은 짧은
 * DB 작업이라 요청 안에서 처리하고 결과로 바로 답한다.
 *
 * <table>
 * <caption>응답 (위에서부터 먼저 맞는 줄)</caption>
 * <tr><th>상황</th><th>응답</th></tr>
 * <tr><td>서버에 공개키가 없음</td><td>404</td></tr>
 * <tr><td>본문이 한도보다 큼</td><td>413</td></tr>
 * <tr><td>서명이 없거나 맞지 않음, 오래된 타임스탬프</td><td>401</td></tr>
 * <tr><td>본문이 JSON 객체가 아님, 모르는 종류</td><td>400</td></tr>
 * <tr><td>PING</td><td>200, type 1</td></tr>
 * <tr><td>부른 사람이나 명령 이름이 없음, 명령인데 ID가 없음</td><td>400</td></tr>
 * <tr><td>자동완성</td><td>200, type 8</td></tr>
 * <tr><td>명령 (거절과 처리 실패 포함)</td><td>200, type 4</td></tr>
 * </table>
 *
 * <p>본문에는 디스코드 사용자 ID, 이름, 명령 토큰, 연결 코드가 온다. 어느 것도 로그와 오류 응답에 적지 않는다 (9.7, 9.8).
 */
@Slf4j
@RestController
class DiscordWebhookController {

	private static final String SIGNATURE_HEADER = "X-Signature-Ed25519";

	private static final String TIMESTAMP_HEADER = "X-Signature-Timestamp";

	/** 본문 한도. 명령 하나의 본문은 몇 KB다. */
	private static final int MAX_BODY_BYTES = 64 * 1024;

	/** 엔드포인트를 저장할 때와 그 뒤 가끔 디스코드가 살아 있는지 보려고 보낸다. */
	private static final int PING = 1;

	private static final int APPLICATION_COMMAND = 2;

	private static final int APPLICATION_COMMAND_AUTOCOMPLETE = 4;

	/** 디스코드의 ID(snowflake). 글자로 오는 64비트 숫자다. */
	private static final Pattern SNOWFLAKE = Pattern.compile("[0-9]{1,19}");

	private final @Nullable DiscordSignatureVerifier verifier;

	private final DiscordCommands commands;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	/** 공개키가 있는데 형식이 틀리면 여기서 실패해 앱이 뜨지 않는다. */
	DiscordWebhookController(DiscordCommandsProperties properties, Clock clock, DiscordCommands commands,
			JsonMapper jsonMapper) {
		String publicKey = properties.publicKey();
		this.verifier = publicKey == null || !properties.enabled() ? null
				: new DiscordSignatureVerifier(publicKey, clock);
		this.commands = commands;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	@PostMapping("/webhooks/discord")
	InteractionResponse receiveInteraction(HttpServletRequest request,
			@RequestHeader(name = SIGNATURE_HEADER, required = false) @Nullable String signature,
			@RequestHeader(name = TIMESTAMP_HEADER, required = false) @Nullable String timestamp) throws IOException {
		if (this.verifier == null) {
			throw new NotFoundException("디스코드 명령을 받지 않는 서버예요.");
		}
		Instant receivedAt = this.clock.instant();
		byte[] body = readBody(request);
		if (timestamp == null || !this.verifier.verify(signature, timestamp, body)) {
			// 디스코드도 확인하려고 일부러 틀린 서명을 보낸다. 늘 있는 일이라 info다
			log.info("디스코드 상호작용을 401로 거절했어요. 서명이 없거나 맞지 않거나 오래된 요청이에요");
			throw new UnauthorizedException("서명이 없거나 맞지 않아요");
		}
		JsonNode interaction = readObject(body);
		return switch (interaction.path("type").isInt() ? interaction.path("type").intValue() : 0) {
			case PING -> InteractionResponse.pong();
			case APPLICATION_COMMAND -> InteractionResponse.message(this.commands
				.run(commandOf(interaction, Instant.ofEpochSecond(Long.parseLong(timestamp)), receivedAt)));
			case APPLICATION_COMMAND_AUTOCOMPLETE -> InteractionResponse.choices(this.commands.complete(
					commandNameOf(interaction), discordUserIdOf(interaction), typedTextOf(interaction)));
			default -> throw badRequest("모르는 상호작용 종류예요");
		};
	}

	private static byte[] readBody(HttpServletRequest request) throws IOException {
		try {
			return WebhookBodyReader.read(request.getInputStream(), request.getContentLengthLong(), MAX_BODY_BYTES);
		}
		catch (WebhookBodyTooLargeException ex) {
			log.warn("디스코드 상호작용을 413으로 거절했어요. 본문이 {}바이트를 넘어요", MAX_BODY_BYTES);
			throw ex;
		}
	}

	private JsonNode readObject(byte[] body) {
		try {
			JsonNode json = this.jsonMapper.readTree(body);
			if (json != null && json.isObject()) {
				return json;
			}
		}
		catch (JacksonException ex) {
			// 아래에서 400으로 답한다. 예외의 글에 본문이 섞여 있을 수 있어 원인으로도 넘기지 않는다
		}
		throw badRequest("본문이 JSON 객체가 아니에요");
	}

	private static SlashCommand commandOf(JsonNode interaction, Instant sentAt, Instant receivedAt) {
		String interactionId = interaction.path("id").asString("");
		if (!SNOWFLAKE.matcher(interactionId).matches()) {
			throw badRequest("상호작용 ID가 없어요");
		}
		Map<String, String> options = new HashMap<>();
		for (JsonNode option : interaction.path("data").path("options")) {
			options.put(option.path("name").asString(""), option.path("value").asString(""));
		}
		return new SlashCommand(interactionId, discordUserIdOf(interaction), commandNameOf(interaction), options, sentAt,
				receivedAt);
	}

	private static String commandNameOf(JsonNode interaction) {
		String name = interaction.path("data").path("name").asString("");
		if (name.isEmpty()) {
			throw badRequest("명령 이름이 없어요");
		}
		return name;
	}

	/** 명령을 친 사람. 서버에서 치면 {@code member.user}에, DM에서 치면 {@code user}에 온다. */
	private static long discordUserIdOf(JsonNode interaction) {
		JsonNode inServer = interaction.path("member").path("user");
		String id = (inServer.isObject() ? inServer : interaction.path("user")).path("id").asString("");
		if (!SNOWFLAKE.matcher(id).matches()) {
			throw badRequest("명령을 친 사람이 없어요");
		}
		try {
			return Long.parseLong(id);
		}
		catch (NumberFormatException ex) {
			throw badRequest("명령을 친 사람의 ID가 너무 커요");
		}
	}

	/** 지금 치고 있는 칸의 글자. 디스코드가 그 칸에 {@code focused: true}를 붙인다. */
	private static String typedTextOf(JsonNode interaction) {
		for (JsonNode option : interaction.path("data").path("options")) {
			if (option.path("focused").asBoolean(false)) {
				return option.path("value").asString("");
			}
		}
		return "";
	}

	/** 서명이 맞는데 모양이 틀렸으면 디스코드의 요청이 문서와 다른 것일 수 있다. 운영자가 알 수 있게 까닭만 남긴다. 본문은 적지 않는다. */
	private static BadRequestException badRequest(String reason) {
		log.warn("디스코드 상호작용을 400으로 거절했어요. {}", reason);
		return new BadRequestException(reason);
	}

}
