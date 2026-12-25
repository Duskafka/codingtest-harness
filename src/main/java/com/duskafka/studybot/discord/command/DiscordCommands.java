package com.duskafka.studybot.discord.command;

import com.duskafka.studybot.discord.command.CommandReply.Text;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;

/**
 * 명령 이름으로 처리기({@link DiscordCommand})를 찾아 부르고, 무슨 일이 있어도 사람이 읽을 답을 만든다. 디스코드에 200이 아닌 응답을 주면 까닭 없이
 * "애플리케이션이 응답하지 않았어요"로 보이기 때문이다 (결정 제안서 023 '웹훅의 응답').
 *
 * <ul>
 * <li>웹의 4xx와 같은 거절은 그 문장({@code detail})으로 답한다. 그래서 {@code /면제}의 거절이 웹과 같은 말이다.</li>
 * <li>그 밖의 예외(DB 장애, 시간 초과, 버그)는 로그에 남기고 다시 시도하라고 답한다.</li>
 * </ul>
 */
@Slf4j
@Component
public class DiscordCommands {

	static final Text FAILED = new Text("명령을 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.");

	private final Map<String, DiscordCommand> byName;

	DiscordCommands(List<DiscordCommand> commands) {
		this.byName = commands.stream().collect(Collectors.toUnmodifiableMap(DiscordCommand::name, Function.identity()));
	}

	/** 명령을 처리하고 답한다. 예외를 던지지 않는다. */
	public CommandReply run(SlashCommand command) {
		DiscordCommand handler = this.byName.get(command.name());
		if (handler == null) {
			log.warn("모르는 디스코드 명령이에요. 등록한 명령이 앱과 다른지 보세요: interaction={}", command.interactionId());
			return new Text("모르는 명령이에요. 명령 목록이 바뀌었을 수 있으니 디스코드를 다시 열어 주세요.");
		}
		try {
			return handler.run(command);
		}
		catch (ErrorResponseException ex) {
			String detail = ex.getBody().getDetail();
			if (ex.getStatusCode().is4xxClientError() && detail != null) {
				return new Text(detail);
			}
			return failed(command, ex);
		}
		catch (RuntimeException ex) {
			return failed(command, ex);
		}
	}

	/** 스터디 칸의 자동완성 목록. 만들지 못하면 빈 목록이다. 예외를 던지지 않는다. */
	public List<StudyChoice> complete(String commandName, long discordUserId, String typed) {
		DiscordCommand handler = this.byName.get(commandName);
		if (handler == null) {
			return List.of();
		}
		try {
			return handler.complete(discordUserId, typed);
		}
		catch (RuntimeException ex) {
			log.error("디스코드 명령의 스터디 목록을 만들지 못했어요: command={}", handler.name(), ex);
			return List.of();
		}
	}

	private static Text failed(SlashCommand command, RuntimeException cause) {
		log.error("디스코드 명령을 처리하지 못했어요: interaction={}, command={}", command.interactionId(), command.name(), cause);
		return FAILED;
	}

}
