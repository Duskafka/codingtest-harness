package com.duskafka.studybot.notification.discord;

import com.duskafka.studybot.ledger.SeasonSettlements;
import com.duskafka.studybot.ledger.WeeklySettlements;
import com.duskafka.studybot.ledger.WeeklySettlements.WeeklySettlement;
import com.duskafka.studybot.notification.card.Cards;
import com.duskafka.studybot.notification.dispatch.NotificationSender;
import com.duskafka.studybot.notification.dispatch.SendResult;
import com.duskafka.studybot.notification.link.PublicLinks;
import com.duskafka.studybot.notification.outbox.NotificationChannel;
import com.duskafka.studybot.notification.outbox.NotificationType;
import com.duskafka.studybot.notification.persistence.NotificationQueue.ClaimedNotification;
import com.duskafka.studybot.notification.persistence.StudyChannel;
import com.duskafka.studybot.notification.persistence.StudyChannelRepository;
import com.duskafka.studybot.notification.result.OwnerPushFallback;
import com.duskafka.studybot.notification.season.SeasonSummaries;
import com.duskafka.studybot.notification.season.SeasonSummaries.SeasonSummary;
import com.duskafka.studybot.progress.StudyDayBoards;
import com.duskafka.studybot.progress.StudyDayBoards.StudyDayBoard;
import com.duskafka.studybot.study.SharedFineAmounts;
import com.duskafka.studybot.study.StudyProfiles;
import com.duskafka.studybot.study.StudyProfiles.StudyProfile;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;

/**
 * 디스코드 스터디 채널로 알림을 보낸다 (S14 만들 것 3·4·5, 5.8 '디스코드'). 발송기가 트랜잭션 밖에서 부른다.
 *
 * <ul>
 * <li>보낼 때 채널 행을 읽어 웹훅 주소를 푼다. 꺼졌거나 없으면 보내지 않는다 (발송기가 직전에 SKIPPED로 거르지만 그 뒤에 꺼진 경우).</li>
 * <li>임베드는 보낼 때 DB에서 만든다: 현황({@code DISCORD_STATUS})은 그날 멤버별 상태, 결과({@code DAILY_RESULT})는 그날 판정 결과와 실패한
 * 멤버 이름, 주간 정산({@code WEEKLY_SETTLEMENT}, S21)은 그 주의 스냅샷, 기수 요약({@code SEASON_SUMMARY}, S27)은 그 기수의 요약과 정산이다.
 * 그래서 outbox payload에 이름을 남기지 않고, 현황은 보내는 시각의 최신 값이다 (S14 PR 판단 기록).</li>
 * <li>응답: 받음 → 보냄, 404·401·403 → 웹훅을 끄고 방장 알림({@link DiscordChannels#markGone}) 뒤 실패, 429 → 디스코드가 준 시간만큼 뒤에 재시도,
 * 5xx·연결 실패 → 발송기 백오프로 재시도, 그 밖의 4xx → 실패(채널에 마지막 오류를 남김).</li>
 * <li>채널이 꺼졌거나(해제·그사이 꺼짐) 404·401·403을 받은 결과 알림과 주간 정산은 방장 웹 푸시로 대신 넣는다 ({@link OwnerPushFallback}. 결과는 사람이 정함
 * 2026-11-28, 주간 정산은 2026-12-22 S21 세션). 현황 게시와 기수 요약은 대신 보내지 않는다. 기수 요약은 방장도 자기 웹 푸시로 받는다.</li>
 * </ul>
 */
@Slf4j
public class DiscordSender implements NotificationSender {

	private final StudyChannelRepository channels;

	private final DiscordChannels discordChannels;

	private final DiscordClient client;

	private final StudyProfiles studyProfiles;

	private final StudyDayBoards boards;

	private final WeeklySettlements weeklySettlements;

	private final SeasonSummaries seasonSummaries;

	private final SeasonSettlements seasonSettlements;

	private final SharedFineAmounts sharedFineAmounts;

	private final PublicLinks links;

	private final OwnerPushFallback ownerPushFallback;

	DiscordSender(StudyChannelRepository channels, DiscordChannels discordChannels, DiscordClient client,
			StudyProfiles studyProfiles, StudyDayBoards boards, WeeklySettlements weeklySettlements,
			SeasonSummaries seasonSummaries, SeasonSettlements seasonSettlements, SharedFineAmounts sharedFineAmounts,
			PublicLinks links, OwnerPushFallback ownerPushFallback) {
		this.channels = channels;
		this.discordChannels = discordChannels;
		this.client = client;
		this.studyProfiles = studyProfiles;
		this.boards = boards;
		this.weeklySettlements = weeklySettlements;
		this.seasonSummaries = seasonSummaries;
		this.seasonSettlements = seasonSettlements;
		this.sharedFineAmounts = sharedFineAmounts;
		this.links = links;
		this.ownerPushFallback = ownerPushFallback;
	}

	@Override
	public NotificationChannel channel() {
		return NotificationChannel.DISCORD;
	}

	@Override
	public SendResult send(ClaimedNotification notification, Instant now) {
		Optional<StudyChannel> found = this.channels.findById(notification.studyId()).filter(StudyChannel::isPostable);
		if (found.isEmpty()) {
			this.ownerPushFallback.toOwner(notification);
			return new SendResult.Failed("DISCORD_DISABLED");
		}
		StudyChannel channel = found.get();
		LocalDate studyDay = notification.studyDay();
		if (studyDay == null) {
			return new SendResult.Failed("NO_STUDY_DAY");
		}
		DiscordWebhook webhook;
		try {
			webhook = this.discordChannels.webhookOf(channel);
		}
		catch (IllegalStateException ex) {
			// 암호화 키가 바뀌었는데 옛 키를 넣지 않았거나 값이 깨졌다. 다시 보내도 같다. 키·암호문은 로그에 남기지 않는다.
			log.error("디스코드 웹훅 주소를 풀지 못했어요: study={}, notification={}", notification.studyId(), notification.id());
			return new SendResult.Failed("WEBHOOK_UNREADABLE");
		}
		DiscordMessage message;
		if (NotificationType.DISCORD_STATUS.name().equals(notification.type())) {
			message = status(notification.studyId(), studyDay);
		}
		else if (NotificationType.DAILY_RESULT.name().equals(notification.type())) {
			message = result(notification.studyId(), studyDay);
		}
		else if (NotificationType.WEEKLY_SETTLEMENT.name().equals(notification.type())) {
			Optional<WeeklySettlement> settlement = this.weeklySettlements.startingOn(notification.studyId(), studyDay);
			if (settlement.isEmpty()) {
				return new SendResult.Failed("NO_SETTLEMENT");
			}
			message = weekly(notification.studyId(), settlement.get());
		}
		else if (NotificationType.SEASON_SUMMARY.name().equals(notification.type())) {
			Optional<SeasonSummary> summary = this.seasonSummaries.endedOn(notification.studyId(), studyDay);
			if (summary.isEmpty()) {
				return new SendResult.Failed("NO_SEASON");
			}
			message = season(notification.studyId(), summary.get());
		}
		else {
			return new SendResult.Failed("UNSUPPORTED_TYPE");
		}
		DiscordPostResult result = this.client.post(webhook, message);
		return switch (result) {
			case DiscordPostResult.Delivered delivered -> new SendResult.Delivered();
			case DiscordPostResult.Gone gone -> {
				this.discordChannels.markGone(notification.studyId(), channel.getDiscordRevision(), gone.reason());
				this.ownerPushFallback.toOwner(notification);
				yield new SendResult.Failed(gone.reason());
			}
			case DiscordPostResult.Retry retry -> new SendResult.Retry(retry.retryAfter(), retry.reason());
			case DiscordPostResult.Rejected rejected -> {
				this.channels.recordError(notification.studyId(), channel.getDiscordRevision(), rejected.reason(), now);
				yield new SendResult.Failed(rejected.reason());
			}
		};
	}

	private DiscordMessage status(long studyId, LocalDate studyDay) {
		StudyProfile profile = this.studyProfiles.of(studyId);
		StudyDayBoard board = this.boards.of(studyId, studyDay);
		return DiscordMessages.status(Cards.status(profile.name(), board,
				this.sharedFineAmounts.perFailureOn(studyId, studyDay), profile.zoneId(), this.links.today(studyId)));
	}

	private DiscordMessage result(long studyId, LocalDate studyDay) {
		StudyProfile profile = this.studyProfiles.of(studyId);
		StudyDayBoard board = this.boards.of(studyId, studyDay);
		return DiscordMessages.result(Cards.result(profile.name(), board,
				this.sharedFineAmounts.perFailureOn(studyId, studyDay), this.links.day(studyId, studyDay)));
	}

	private DiscordMessage season(long studyId, SeasonSummary summary) {
		return DiscordMessages.season(Cards.season(this.studyProfiles.of(studyId).name(), summary,
				this.seasonSettlements.startingOn(studyId, summary.startDay()).orElse(null),
				this.sharedFineAmounts.shownNow(studyId), this.links.season(studyId, summary.seq())));
	}

	private DiscordMessage weekly(long studyId, WeeklySettlement settlement) {
		return DiscordMessages.weekly(Cards.weekly(this.studyProfiles.of(studyId).name(), settlement,
				this.sharedFineAmounts.shownNow(studyId), this.links.settlement(studyId)));
	}

}
