package com.duskafka.studybot.discord.command;

import java.util.List;

/**
 * 디스코드 명령 하나 (S30, 5.15). 이름과 칸은 디스코드에 등록하는 {@code deploy/discord/commands.json}과 같아야 한다
 * (DiscordCommandDefinitionsTest가 본다).
 */
interface DiscordCommand {

	/** 등록한 명령 이름. */
	String name();

	/**
	 * 명령을 처리하고 답한다. 거절은 4xx {@link org.springframework.web.ErrorResponseException}으로 던진다. 그 {@code detail}이 그대로 답이 된다.
	 */
	CommandReply run(SlashCommand command);

	/**
	 * 스터디 칸에 글자를 치는 동안 보여 줄 목록. 스터디 칸이 없는 명령은 빈 목록이다.
	 *
	 * @param typed 지금까지 친 글자
	 */
	default List<StudyChoice> complete(long discordUserId, String typed) {
		return List.of();
	}

}
