package com.duskafka.studybot.discord.command;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 디스코드에 등록하는 명령 정의({@code deploy/discord/commands.json})가 앱이 받는 명령과 같은지 본다 (S30 만들 것 5, 결정 제안서 023 3번). 어긋나면
 * 디스코드에는 보이는데 앱이 모르는 명령이나 채울 수 없는 칸이 생긴다. 파일은 사람이
 * {@code deploy/scripts/register-discord-commands.sh}로 올린다.
 */
@IntegrationTest
class DiscordCommandDefinitionsTest {

	private static final Path DEFINITIONS = Path.of("deploy/discord/commands.json");

	/** 슬래시 명령 (CHAT_INPUT). */
	private static final int SLASH_COMMAND = 1;

	/** 글자를 받는 칸 (STRING). */
	private static final int TEXT_OPTION = 3;

	/** 서버 안 (GUILD). DM에서는 보이지 않는다. */
	private static final int IN_SERVER = 0;

	@Autowired
	private List<DiscordCommand> commands;

	@Autowired
	private JsonMapper jsonMapper;

	private JsonNode definitions;

	@BeforeEach
	void setUp() {
		definitions = jsonMapper.readTree(DEFINITIONS.toFile());
	}

	@Test
	@DisplayName("S30: 등록하는 명령과 앱이 받는 명령이 같다")
	void definesTheCommandsTheAppHandles() {
		assertThat(definitions).extracting((definition) -> definition.path("name").asString())
			.containsExactlyInAnyOrderElementsOf(commands.stream().map(DiscordCommand::name).toList());
	}

	@ParameterizedTest
	@ValueSource(strings = { StatusCommand.NAME, ExemptionCommand.NAME })
	@DisplayName("S30: /현황과 /면제는 내 스터디를 자동완성으로 고르고, 고르지 않아도 된다")
	void studyIsOptionalAndCompleted(String command) {
		JsonNode option = onlyOptionOf(command);

		assertThat(option.path("name").asString()).isEqualTo(StudyPicker.OPTION);
		assertThat(option.path("autocomplete").asBoolean(false)).isTrue();
		assertThat(option.path("required").asBoolean(false)).isFalse();
	}

	@Test
	@DisplayName("S30: /연결은 코드를 꼭 넣어야 하고, 코드를 자동완성으로 보여 주지 않는다")
	void codeIsRequired() {
		JsonNode option = onlyOptionOf(LinkCommand.NAME);

		assertThat(option.path("name").asString()).isEqualTo(LinkCommand.CODE_OPTION);
		assertThat(option.path("required").asBoolean(false)).isTrue();
		assertThat(option.path("autocomplete").asBoolean(false)).isFalse();
	}

	@Test
	@DisplayName("S30: 이름과 설명이 디스코드가 받는 모양이고, 명령은 서버 안에서만 보인다")
	void followsDiscordLimits() {
		assertThat(definitions).isNotEmpty().allSatisfy((definition) -> {
			assertThat(definition.path("type").asInt()).isEqualTo(SLASH_COMMAND);
			assertThat(definition.path("contexts")).extracting(JsonNode::asInt).containsExactly(IN_SERVER);
			assertNamed(definition);
			assertThat(definition.path("options")).allSatisfy((option) -> {
				assertThat(option.path("type").asInt()).isEqualTo(TEXT_OPTION);
				assertNamed(option);
			});
		});
	}

	private JsonNode onlyOptionOf(String command) {
		JsonNode definition = definitions.valueStream()
			.filter((candidate) -> candidate.path("name").asString().equals(command))
			.findFirst()
			.orElseThrow();
		assertThat(definition.path("options")).hasSize(1);
		return definition.path("options").get(0);
	}

	/** 이름은 32자까지의 글자·숫자·{@code -_}이고 대문자가 없다. 설명은 100자까지다 (디스코드 문서 'Application Commands'). */
	private static void assertNamed(JsonNode node) {
		String name = node.path("name").asString();
		assertThat(name).matches("[-_\\p{L}\\p{N}]{1,32}").isEqualTo(name.toLowerCase(Locale.ROOT));
		assertThat(node.path("description").asString()).hasSizeBetween(1, 100);
	}

}
