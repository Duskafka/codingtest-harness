package com.duskafka.studybot.notification.persistence;

import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * 개인 알림 설정을 읽고 바꾼다 (S28). 쓰기는 네이티브 쿼리만 쓴다 ({@link NotificationRepository}와 같은 이유).
 */
public interface NotificationSettingsRepository extends JpaRepository<NotificationSettings, Long> {

	/** 설정 전체를 이 값으로 바꾼다. 행이 없으면 만든다. {@code null}은 끈 것이다. */
	@Transactional
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
			insert into studybot.notification_settings (user_id, second_reminder_minutes, quiet_start, quiet_end, updated_at)
			values (:userId, cast(:minutes as integer), cast(:quietStart as time), cast(:quietEnd as time), :now)
			on conflict (user_id) do update
			set second_reminder_minutes = excluded.second_reminder_minutes, quiet_start = excluded.quiet_start,
				quiet_end = excluded.quiet_end, updated_at = excluded.updated_at
			""", nativeQuery = true)
	int upsert(@Param("userId") long userId, @Param("minutes") @Nullable Integer minutes,
			@Param("quietStart") @Nullable LocalTime quietStart, @Param("quietEnd") @Nullable LocalTime quietEnd,
			@Param("now") Instant now);

	/** 두 번째 알림을 켠 사람들의 설정. */
	@Query("select s from NotificationSettings s where s.secondReminderMinutes is not null")
	List<NotificationSettings> findWithSecondReminder();

	/**
	 * 방해 금지를 켠 사람의 설정을 {@code FOR SHARE}로 잡고 읽는다. 켜지 않았으면 빈 값이다. 그 사람이 설정을 바꾸는 중이면 저장이 끝나기를 기다렸다가 새 값을 준다.
	 * 부르는 쪽 트랜잭션이 끝날 때까지는 바꾸지 못한다.
	 */
	@Query(value = """
			select * from studybot.notification_settings where user_id = :userId and quiet_start is not null for share
			""", nativeQuery = true)
	Optional<NotificationSettings> holdWithQuietHours(@Param("userId") long userId);

	/** 이 사용자의 설정을 지운다 (계정 삭제, 5.16). */
	@Modifying(flushAutomatically = true)
	@Query(value = "delete from studybot.notification_settings where user_id = :userId", nativeQuery = true)
	int deleteByUserId(@Param("userId") long userId);

}
