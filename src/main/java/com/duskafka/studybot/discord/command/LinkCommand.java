package com.duskafka.studybot.discord.command;

import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.common.ratelimit.RateLimitedRequest;
import com.duskafka.studybot.common.ratelimit.RequestRateLimiter;
import com.duskafka.studybot.discord.command.CommandReply.Text;
import com.duskafka.studybot.discord.link.DiscordLinkService;
import com.duskafka.studybot.notification.DiscordMarkdown;
import com.duskafka.studybot.notification.PublicLinks;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@code /연결 코드:ABCD-2345}: 웹에서 받은 1회용 코드로 이 디스코드 계정을 잇는다 (S30 만들 것 3). 코드를 여러 번 넣어 맞혀 보지 못하게 디스코드 사용자마다
 * 요청 수를 센다 (9.7). 이어진 GitHub 계정 이름을 알려 줘서, 남의 코드를 넣었으면 알 수 있다.
 */
@Component
@RequiredArgsConstructor
class LinkCommand implements DiscordCommand {

	static final String NAME = "연결";

	static final String CODE_OPTION = "코드";

	private final DiscordLinkService linkService;

	private final InteractionTransactions transactions;

	private final RequestRateLimiter rateLimiter;

	private final PublicLinks links;

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public CommandReply run(SlashCommand command) {
		this.rateLimiter.check(RateLimitedRequest.DISCORD_LINK, command.discordUserId());
		return this.transactions.once(command, () -> {
			UserProfile user = this.linkService.link(command.discordUserId(), command.option(CODE_OPTION));
			return new Text("GitHub 계정 " + DiscordMarkdown.escape(user.login())
					+ "에 연결했어요. 이제 /현황과 /면제를 쓸 수 있어요.\n연결은 웹에서 해제할 수 있어요: " + this.links.notificationSettings());
		});
	}

}
