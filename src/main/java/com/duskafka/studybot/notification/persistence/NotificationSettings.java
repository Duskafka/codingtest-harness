package com.duskafka.studybot.notification.persistence;

import com.duskafka.studybot.common.time.QuietHours;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 사람마다 정하는 알림 설정 한 행 ({@code notification_settings}, S28, 결정 제안서 021). 그 사람의 모든 스터디에 쓴다. 행이 없으면 둘 다 꺼짐이다. 행은
 * {@link NotificationSettingsRepository}의 네이티브 쿼리로 넣고 바꾼다. 이 엔티티는 스키마 확인({@code ddl-auto=validate})과 읽기용이다.
 */
@Entity
@Table(name = "notification_settings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationSettings {

	@Id
	@Column(name = "user_id")
	private Long userId;

	/** 두 번째 알림을 마감 몇 분 전에 보낼지. 꺼져 있으면 비어 있다. */
	@Column(name = "second_reminder_minutes")
	private @Nullable Integer secondReminderMinutes;

	@Column(name = "quiet_start")
	private @Nullable LocalTime quietStart;

	@Column(name = "quiet_end")
	private @Nullable LocalTime quietEnd;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	/** 방해 금지 시간. 꺼져 있으면 빈 값이다. */
	public Optional<QuietHours> quietHours() {
		return this.quietStart == null || this.quietEnd == null ? Optional.empty()
				: Optional.of(new QuietHours(this.quietStart, this.quietEnd));
	}

}
