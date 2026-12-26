package com.duskafka.studybot.discord.command;

import com.duskafka.studybot.common.error.UnauthorizedException;
import com.duskafka.studybot.discord.link.DiscordLinkService;
import com.duskafka.studybot.notification.PublicLinks;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 명령을 친 디스코드 사용자가 우리 사용자 누구인지 (S30). */
@Component
@RequiredArgsConstructor
class LinkedUsers {

	private final DiscordLinkService linkService;

	private final PublicLinks links;

	/** 이어진 사용자. 자동완성처럼 안내할 곳이 없을 때 쓴다. */
	Optional<Long> find(long discordUserId) {
		return this.linkService.userOf(discordUserId);
	}

	/**
	 * 이어진 사용자의 ID.
	 *
	 * @throws UnauthorizedException 잇지 않은 디스코드 사용자. 답은 연결 방법이다
	 */
	long require(SlashCommand command) {
		return find(command.discordUserId())
			.orElseThrow(() -> new UnauthorizedException("먼저 계정을 연결해 주세요. 웹에서 연결 코드를 받아 이 디스코드에서 `/" + LinkCommand.NAME + " "
					+ LinkCommand.CODE_OPTION + ":받은 코드`처럼 쳐 주세요.\n코드 받는 곳: " + this.links.notificationSettings()));
	}

}
