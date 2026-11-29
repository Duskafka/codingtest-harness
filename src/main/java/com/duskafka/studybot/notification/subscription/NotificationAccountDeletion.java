package com.duskafka.studybot.notification.subscription;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.notification.persistence.NotificationRepository;
import com.duskafka.studybot.notification.persistence.PushSubscriptionRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 삭제의 notification 단계 (5.16 '푸시 구독 삭제', security.md 9.8, 결정 제안서 011). 푸시 구독(기기별 주소)과 받는 사람이 그 사용자인
 * 알림을 지운다. 알림 행에는 스터디 이름이 든 문구가 남아 있어 사용자 활동을 드러낼 수 있고, 탈퇴했으니 보낼 일도 없다. 받는 사람이 없는
 * 스터디 알림(디스코드 게시)은 남긴다.
 */
@Component
@RequiredArgsConstructor
class NotificationAccountDeletion implements AccountDeletionParticipant {

	private final PushSubscriptionRepository subscriptions;

	private final NotificationRepository notifications;

	@Override
	public AccountDeletionPhase phase() {
		return AccountDeletionPhase.NOTIFICATIONS;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountDeletionFollowUp> erase(long userId) {
		this.subscriptions.deleteByUserId(userId);
		this.notifications.deleteByUserId(userId);
		return Optional.empty();
	}

}
