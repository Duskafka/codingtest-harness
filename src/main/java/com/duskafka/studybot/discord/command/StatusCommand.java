package com.duskafka.studybot.discord.command;

import com.duskafka.studybot.notification.PublicLinks;
import com.duskafka.studybot.progress.MyStudies;
import com.duskafka.studybot.progress.MyStudies.MyStudy;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@code /현황 [스터디]}: 오늘 멤버별 상태와 남은 면제권 (5.15). 읽기만 해서 수신함에 남기지 않는다. 같은 요청이 또 와도 다시 읽어 답할 뿐이다.
 */
@Component
@RequiredArgsConstructor
class StatusCommand implements DiscordCommand {

	static final String NAME = "현황";

	private final LinkedUsers linkedUsers;

	private final StudyPicker picker;

	private final MyStudies myStudies;

	private final PublicLinks links;

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public CommandReply run(SlashCommand command) {
		long userId = this.linkedUsers.require(command);
		MyStudy study = this.picker.choose(userId, command);
		return StatusCard.of(study, this.myStudies.today(study.studyId(), userId), this.links.today(study.studyId()));
	}

	@Override
	public List<StudyChoice> complete(long discordUserId, String typed) {
		return this.picker.choices(discordUserId, typed);
	}

}
