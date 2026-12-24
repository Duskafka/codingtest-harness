package com.duskafka.studybot.notification.settings;

import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.time.QuietHours;
import com.duskafka.studybot.notification.persistence.NotificationRepository;
import com.duskafka.studybot.notification.persistence.NotificationSettingsRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개인 알림 설정: 두 번째 알림과 방해 금지 시간 (S28 만들 것 3, 결정 제안서 021). 사람마다 한 벌이고 그 사람의 모든 스터디에 쓴다. 저장한 적이 없으면 둘 다 꺼짐이다.
 *
 * <p>저장하면 이미 기다리던 알림에도 적용된다. 방해 금지로 밀린 알림은 여기서 되돌려 발송기가 새 설정으로 다시 보고, 두 번째 알림을 껐는지는 발송기가 보내기 직전에 본다.
 */
@Service
@RequiredArgsConstructor
public class NotificationSettingsService {

	private final NotificationSettingsRepository settings;

	private final NotificationRepository notifications;

	private final UserDirectory userDirectory;

	private final Clock clock;

	/** 내 설정. 저장한 적이 없으면 둘 다 꺼짐이다. */
	@Transactional(readOnly = true)
	public PersonalSettings mine(long userId) {
		return this.settings.findById(userId)
			.map(row -> new PersonalSettings(row.getSecondReminderMinutes(), row.quietHours().orElse(null)))
			.orElse(PersonalSettings.OFF);
	}

	/** 내 설정 전체를 이 값으로 바꾼다. */
	@Transactional
	public PersonalSettings change(long userId, PersonalSettings changed) {
		// 탈퇴한 사용자의 행을 새로 남기지 않는다. 계정 삭제와 겹치면 삭제가 끝날 때까지 기다렸다가 401 (결정 제안서 011)
		this.userDirectory.requireActive(userId);
		Instant now = this.clock.instant();
		QuietHours quietHours = changed.quietHours();
		this.settings.upsert(userId, changed.secondReminderMinutes(), quietHours == null ? null : quietHours.start(),
				quietHours == null ? null : quietHours.end(), now);
		this.notifications.releaseHeld(userId, now);
		return changed;
	}

	/**
	 * 개인 알림 설정.
	 *
	 * @param secondReminderMinutes 두 번째 알림을 마감 몇 분 전에 보낼지. 꺼져 있으면 {@code null}
	 * @param quietHours 방해 금지 시간. 꺼져 있으면 {@code null}
	 */
	public record PersonalSettings(@Nullable Integer secondReminderMinutes, @Nullable QuietHours quietHours) {

		/** 두 번째 알림을 마감에 가장 가깝게 둘 수 있는 값(분). V22 CHECK와 같다. */
		public static final int MIN_MINUTES = 10;

		/** 두 번째 알림을 마감에서 가장 멀리 둘 수 있는 값(분). V22 CHECK와 같다. */
		public static final int MAX_MINUTES = 180;

		static final PersonalSettings OFF = new PersonalSettings(null, null);

	}

}
