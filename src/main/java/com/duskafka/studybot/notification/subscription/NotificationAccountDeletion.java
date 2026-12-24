package com.duskafka.studybot.notification.subscription;

import com.duskafka.studybot.auth.AccountDeletionFollowUp;
import com.duskafka.studybot.auth.AccountDeletionParticipant;
import com.duskafka.studybot.auth.AccountDeletionPhase;
import com.duskafka.studybot.auth.AccountToDelete;
import com.duskafka.studybot.notification.persistence.NotificationSettingsRepository;
import com.duskafka.studybot.notification.persistence.PushSubscriptionRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 삭제의 notification 단계 (5.16 '푸시 구독 삭제', security.md 9.8 '해지·만료·탈퇴 시 삭제', 결정 제안서 011). 푸시 구독(기기별 주소)과 개인 알림
 * 설정(두 번째 알림, 방해 금지 시간)을 지운다. 설정도 지우는 것은 사람이 정했다 (2026-12-24 S28 세션 "함께 지우기"). 5.16·9.8에는 아직 없어 S28 PR 스펙 변경
 * 제안이다.
 *
 * <p>알림 기록({@code notifications})은 남긴다. 지표(알림 전환율, metrics 10.1)와 장애 분석에 쓰고(data-model '알림 테이블'), 내용에 사람
 * 이름·로그인명을 넣지 않는다. 5.16·9.8의 삭제 목록에도 없다. 지우자는 것은 PR의 스펙 변경 제안이다 (spec-reviewer 지적 반영). 아직 보내지
 * 않은 알림은 발송 직전 다시 확인에서 탈퇴한 멤버라 건너뛰고, 구독도 없으니 보낼 곳이 없다.
 */
@Component
@RequiredArgsConstructor
class NotificationAccountDeletion implements AccountDeletionParticipant {

	private final PushSubscriptionRepository subscriptions;

	private final NotificationSettingsRepository settings;

	@Override
	public AccountDeletionPhase phase() {
		return AccountDeletionPhase.NOTIFICATIONS;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<AccountDeletionFollowUp> erase(AccountToDelete account) {
		long userId = account.userId();
		this.subscriptions.deleteByUserId(userId);
		this.settings.deleteByUserId(userId);
		return Optional.empty();
	}

}
