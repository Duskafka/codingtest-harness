package com.duskafka.studybot.notification.result;

import com.duskafka.studybot.ledger.WeeklySettled;
import com.duskafka.studybot.notification.card.Cards;
import com.duskafka.studybot.notification.link.PublicLinks;
import com.duskafka.studybot.notification.outbox.NotificationOutbox;
import com.duskafka.studybot.notification.outbox.NotificationOutbox.NewDiscordPost;
import com.duskafka.studybot.notification.outbox.NotificationOutbox.NewWebPush;
import com.duskafka.studybot.notification.outbox.NotificationType;
import com.duskafka.studybot.notification.outbox.PushMessage;
import com.duskafka.studybot.notification.persistence.StudyChannelRepository;
import com.duskafka.studybot.study.StudyMode;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 새 주간 정산의 알림 {@code WEEKLY_SETTLEMENT}를 만든다 (S21 만들 것 3·4, 5.8 표 '월요일 09:00', 5.11). 스냅샷을 넣은 트랜잭션 안에서
 * {@link WeeklySettled}를 받아 알림 행도 그 트랜잭션에 넣는다 ({@link DailyResultNotifier}와 같은 방식, 결정 제안서 010).
 *
 * <ul>
 * <li>채널: 디스코드가 켜져 있으면 스터디 채널 게시, 아니면 방장에게 공유를 권하는 웹 푸시다. 카카오톡은 자동으로 보내지 않는다 (5.9, 1.3).</li>
 * <li>혼자 쓰기 스터디는 공유가 없어 만들지 않는다 (R15, 사람이 정함 2026-12-22 S21 세션 "스냅샷만 남김").</li>
 * <li>{@code study_day}는 그 주의 월요일이다. 발송기가 보낼 때 그 주의 스냅샷으로 임베드를 만든다.</li>
 * <li>payload에 이름과 금액을 넣지 않는다 (5.8). 만료는 다음 주간 정산을 만들기 시작하는 시각이다.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class WeeklySettlementNotifier {

	private final StudyChannelRepository studyChannels;

	private final NotificationOutbox outbox;

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void on(WeeklySettled event) {
		if (event.mode() == StudyMode.SOLO) {
			return;
		}
		String key = NotificationOutbox.weeklySettlementKey(event.studyId(), event.periodStart());
		PushMessage message = new PushMessage(NotificationType.WEEKLY_SETTLEMENT.name(), event.studyName(),
				Cards.weeklyPushBody(event.periodStart(), event.periodEnd()), PublicLinks.settlementPath(event.studyId()));
		if (this.studyChannels.isPostable(event.studyId())) {
			this.outbox.addDiscord(new NewDiscordPost(NotificationType.WEEKLY_SETTLEMENT, event.studyId(),
					event.periodStart(), key, message, event.nextSettleAt()));
			return;
		}
		this.outbox.addWebPush(new NewWebPush(NotificationType.WEEKLY_SETTLEMENT, event.studyId(), event.ownerUserId(),
				event.periodStart(), key, message, event.nextSettleAt()));
	}

}
