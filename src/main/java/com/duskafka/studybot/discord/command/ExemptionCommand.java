package com.duskafka.studybot.discord.command;

import com.duskafka.studybot.discord.command.CommandReply.Text;
import com.duskafka.studybot.notification.DiscordMarkdown;
import com.duskafka.studybot.notification.PublicLinks;
import com.duskafka.studybot.progress.MyStudies;
import com.duskafka.studybot.progress.MyStudies.MyStudy;
import com.duskafka.studybot.progress.MyStudies.UsedExemption;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@code /면제 [스터디]}: 오늘 면제권을 쓴다 (5.15, 5.7). 규칙과 거절하는 말은 웹과 같다. 취소는 웹에서만 해서 그 주소를 함께 준다.
 *
 * <p>쓰는 날은 디스코드가 요청에 서명한 시각의 스터디 일이다. 기준 시각 직전에 친 명령이 지난 뒤에 처리되면 다음 날 면제권을 쓰지 않고 거절한다.
 */
@Component
@RequiredArgsConstructor
class ExemptionCommand implements DiscordCommand {

	static final String NAME = "면제";

	private final LinkedUsers linkedUsers;

	private final StudyPicker picker;

	private final MyStudies myStudies;

	private final InteractionTransactions transactions;

	private final PublicLinks links;

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public CommandReply run(SlashCommand command) {
		long userId = this.linkedUsers.require(command);
		MyStudy study = this.picker.choose(userId, command);
		return this.transactions.once(command, () -> reply(study,
				this.myStudies.useExemption(study.studyId(), userId, command.sentAt())));
	}

	/** 이미 쓴 날에 다시 쳐도 같은 답이다 (웹도 같은 응답을 준다). */
	private Text reply(MyStudy study, UsedExemption used) {
		return new Text("[" + DiscordMarkdown.escape(study.name()) + "] " + used.studyDay().getMonthValue() + "/"
				+ used.studyDay().getDayOfMonth() + "에 면제권을 썼어요. 남은 면제권 " + used.remaining() + "/" + used.perSeason()
				+ "개예요.\n오늘 목표를 채우면 판정 때 성공이 되고 면제권은 돌려받아요.\n취소는 마감 전까지 웹에서 할 수 있어요: "
				+ this.links.today(study.studyId()));
	}

	@Override
	public List<StudyChoice> complete(long discordUserId, String typed) {
		return this.picker.choices(discordUserId, typed);
	}

}
