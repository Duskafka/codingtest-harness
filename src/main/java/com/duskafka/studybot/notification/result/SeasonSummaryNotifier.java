package com.duskafka.studybot.notification.result;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.notification.card.Cards;
import com.duskafka.studybot.notification.link.PublicLinks;
import com.duskafka.studybot.notification.outbox.NotificationOutbox;
import com.duskafka.studybot.notification.outbox.NotificationOutbox.NewDiscordPost;
import com.duskafka.studybot.notification.outbox.NotificationOutbox.NewWebPush;
import com.duskafka.studybot.notification.outbox.NotificationType;
import com.duskafka.studybot.notification.outbox.PushMessage;
import com.duskafka.studybot.notification.persistence.StudyChannelRepository;
import com.duskafka.studybot.notification.season.SeasonSummaries;
import com.duskafka.studybot.notification.season.SeasonSummaries.SeasonSummary;
import com.duskafka.studybot.study.SeasonSettled;
import com.duskafka.studybot.study.SettledSeasons.SeasonMember;
import com.duskafka.studybot.study.StudyProfiles;
import com.duskafka.studybot.study.StudyProfiles.StudyProfile;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기수의 정산이 확정되면 요약 알림 {@code SEASON_SUMMARY}를 만든다 (S27 만들 것 4, 5.8 표 '기수 정산 확정', 5.13). 확정한 트랜잭션 안에서
 * {@link SeasonSettled}를 받아 알림 행도 그 트랜잭션에 넣는다 (결정 제안서 010과 같은 방식). 그래서 확정된 기수에는 알림 행도 있고, 두 번 확정하지 않으니
 * 하나다. {@code dedupe_key} UNIQUE가 마지막 방어선이다.
 *
 * <ul>
 * <li>웹 푸시: 그 기수에 판정받은 날이 있고 지금 멤버인 사람마다 하나다. 그만해 탈퇴한 멤버와, 다음 기수에 새로 온 멤버는 받지 않는다 (사람이 정함 2026-12-24
 * S27 세션 "그 기수에 있던 멤버만"). 혼자 쓰기는 방장 본인이다.</li>
 * <li>디스코드: 켜져 있으면 채널에도 한 번이다. 꺼진 채널 대신 방장에게 보내지 않는다. 방장도 자기 웹 푸시를 받는다.</li>
 * <li>보내는 때: 확정한 날 오전 9시(스터디 시간대)부터다. 확정은 마지막 날 판정의 72시간 뒤라 보통 자정을 조금 넘긴 때여서, 행은 확정할 때 만들고 보내는
 * 시각만 늦춘다 (사람이 정함 2026-12-24 PR #139 열린 질문 "그날 오전 9시"). 확정이 늦어 9시가 지났으면 주간 정산처럼 바로 보낸다. 그 사이 나간 멤버와
 * 꺼진 채널은 발송 직전 확인이 거른다.</li>
 * <li>payload에는 숫자만 있다. 이름과 금액이 없다 (5.8). 채널 게시는 보낼 때 DB에서 만든다.</li>
 * <li>{@code study_day}는 기수의 마지막 날이고, 만료는 만든 뒤 7일이다. 그날 안에 봐야 하는 소식이 아니라 이의 알림처럼 길게 둔다 (S27 PR 판단
 * 기록).</li>
 * </ul>
 *
 * <p>확정은 스터디 행을 잠그고 한다. 계정 삭제는 사용자 행을 먼저 잠그고 스터디 행을 기다리니, 여기서 받는 사람의 행을 기다리면 서로 기다린다 (결정 제안서 011).
 * 그래서 확정하는 쪽이 멤버의 사용자 행을 스터디 행보다 먼저 잡아 둔다 ({@code StudySeasons#prepare}). 그 뒤에 들어온 멤버만 여기서 기다리지 않고 잡아 보고,
 * 벌써 계정을 삭제하는 중이면 뺀다.
 */
@Component
@RequiredArgsConstructor
public class SeasonSummaryNotifier {

	static final Duration TIME_TO_LIVE = Duration.ofDays(7);

	/** 이 시각부터 보낸다 (스터디 시간대). 주간 정산을 만드는 월요일 09:00과 같은 시각이다. */
	static final LocalTime SEND_TIME = LocalTime.of(9, 0);

	private final SeasonSummaries summaries;

	private final StudyProfiles studyProfiles;

	private final StudyChannelRepository studyChannels;

	private final UserDirectory userDirectory;

	private final NotificationOutbox outbox;

	private final Clock clock;

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void on(SeasonSettled event) {
		SeasonSummary summary = this.summaries.of(event.studyId(), event.seasonId())
			.orElseThrow(() -> new IllegalStateException("확정된 기수가 없어요: " + event.seasonId()));
		StudyProfile study = this.studyProfiles.of(event.studyId());
		String url = PublicLinks.seasonPath(event.studyId(), summary.seq());
		Instant now = this.clock.instant();
		Instant sendAt = now.atZone(study.zoneId()).with(SEND_TIME).toInstant();
		Instant expiresAt = now.plus(TIME_TO_LIVE);
		for (SeasonMember member : summary.members()) {
			if (!member.active() || !this.userDirectory.tryHoldActive(member.userId())) {
				continue;
			}
			this.outbox.addWebPush(new NewWebPush(NotificationType.SEASON_SUMMARY, event.studyId(), member.userId(),
					summary.endDay(), NotificationOutbox.seasonSummaryKey(event.studyId(), summary.seq(), member.userId()),
					new PushMessage(NotificationType.SEASON_SUMMARY.name(), study.name(),
							Cards.seasonPushBody(summary, member.userId()), url),
					expiresAt), sendAt);
		}
		if (this.studyChannels.isPostable(event.studyId())) {
			this.outbox.addDiscord(new NewDiscordPost(NotificationType.SEASON_SUMMARY, event.studyId(), summary.endDay(),
					NotificationOutbox.seasonSummaryChannelKey(event.studyId(), summary.seq()),
					new PushMessage(NotificationType.SEASON_SUMMARY.name(), study.name(), Cards.seasonChannelBody(summary), url),
					expiresAt), sendAt);
		}
	}

}
