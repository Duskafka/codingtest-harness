package com.duskafka.studybot.notification.dispatch;

import com.duskafka.studybot.notification.persistence.NotificationQueue.ClaimedNotification;
import com.duskafka.studybot.notification.persistence.NotificationRepository;
import com.duskafka.studybot.notification.persistence.NotificationSettings;
import com.duskafka.studybot.notification.persistence.NotificationSettingsRepository;
import com.duskafka.studybot.study.StudyProfiles;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 받는 사람의 방해 금지 시간에 걸린 알림을 그것이 끝나는 시각까지 미룬다 (S28 만들 것 2, 결정 제안서 021). 알림을 만들 때가 아니라 보내기 직전에 본다. 그래야 종류·재시도·보낼
 * 시각을 따로 정한 알림에 모두 같게 걸리고, 그사이 바꾼 설정도 따른다.
 *
 * <p>사람에게 가는 웹 푸시에만 건다. 디스코드 채널 게시는 받는 사람이 없어 걸리지 않는다. 시간은 그 알림이 속한 스터디의 시간대로 센다.
 *
 * <p>설정을 읽고 미루는 일을 한 트랜잭션에서 하고 그동안 설정 행을 잡아 둔다. 설정 저장이 그 사이에 끼면, 저장은 미뤄 둔 알림이 없다고 보고 지나가고 이 알림은 옛 설정의
 * 시각까지 남게 되어서다. 저장을 기다릴 수 있으니 시각은 설정을 읽은 뒤에 본다.
 */
@Component
@RequiredArgsConstructor
class QuietHoursGate {

	private final NotificationSettingsRepository settings;

	private final NotificationRepository notifications;

	private final StudyProfiles studyProfiles;

	private final Clock clock;

	/** 지금 보내도 되는지 보고, 방해 금지 시간이면 미룬다. 켜지 않은 사람은 설정 조회 한 번으로 끝난다. */
	@Transactional
	public Result check(ClaimedNotification notification) {
		Long userId = notification.userId();
		if (userId == null) {
			return Result.OPEN;
		}
		Optional<Instant> end = this.settings.holdWithQuietHours(userId)
			.flatMap(NotificationSettings::quietHours)
			.flatMap(quiet -> {
				ZoneId zone = this.studyProfiles.of(notification.studyId()).zoneId();
				return quiet.endAfter(this.clock.instant(), zone);
			});
		if (end.isEmpty()) {
			return Result.OPEN;
		}
		return this.notifications.holdUntil(notification.id(), notification.token(), end.get()) == 1 ? Result.HELD
				: Result.LOST;
	}

	/** 방해 금지 시간을 본 결과. */
	enum Result {

		/** 방해 금지 시간이 아니다. 이어서 보낸다. */
		OPEN,

		/** 끝나는 시각까지 미뤘다. */
		HELD,

		/** 잠금이 만료돼 다른 발송기가 가져갔다. 손대지 않았다. */
		LOST

	}

}
