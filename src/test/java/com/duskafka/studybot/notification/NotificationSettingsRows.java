package com.duskafka.studybot.notification;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * S28 테스트가 개인 알림 설정({@code notification_settings})과 방해 금지로 미룬 시각({@code notifications.held_until})을 준비하고 읽는 도우미.
 * 알림 행은 {@link NotificationRows}로 다룬다.
 */
public final class NotificationSettingsRows {

	private static final Instant UPDATED_AT = Instant.parse("2026-10-01T00:00:00Z");

	private final JdbcClient jdbc;

	public NotificationSettingsRows(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** 두 번째 알림을 마감 {@code minutes}분 전으로 켠다. {@code null}이면 끈다. 방해 금지 시간은 그대로 둔다. */
	public void secondReminder(long userId, @Nullable Integer minutes) {
		jdbc.sql("""
				insert into studybot.notification_settings (user_id, second_reminder_minutes, updated_at)
				values (:userId, :minutes, :updatedAt)
				on conflict (user_id) do update set second_reminder_minutes = excluded.second_reminder_minutes
				""")
			.param("userId", userId)
			.param("minutes", minutes, Types.INTEGER)
			.param("updatedAt", Timestamp.from(UPDATED_AT))
			.update();
	}

	/** 방해 금지 시간을 켠다 ({@code "HH:mm"}). 두 번째 알림은 그대로 둔다. */
	public void quietHours(long userId, String start, String end) {
		jdbc.sql("""
				insert into studybot.notification_settings (user_id, quiet_start, quiet_end, updated_at)
				values (:userId, :start, :end, :updatedAt)
				on conflict (user_id) do update set quiet_start = excluded.quiet_start, quiet_end = excluded.quiet_end
				""")
			.param("userId", userId)
			.param("start", LocalTime.parse(start))
			.param("end", LocalTime.parse(end))
			.param("updatedAt", Timestamp.from(UPDATED_AT))
			.update();
	}

	/** 값을 그대로 넣는다 (DB CHECK 테스트). */
	public void insertRaw(long userId, @Nullable Integer minutes, @Nullable String start, @Nullable String end) {
		jdbc.sql("""
				insert into studybot.notification_settings (user_id, second_reminder_minutes, quiet_start, quiet_end, updated_at)
				values (:userId, :minutes, cast(:start as time), cast(:end as time), :updatedAt)
				""")
			.param("userId", userId)
			.param("minutes", minutes, Types.INTEGER)
			.param("start", start, Types.VARCHAR)
			.param("end", end, Types.VARCHAR)
			.param("updatedAt", Timestamp.from(UPDATED_AT))
			.update();
	}

	/** 이 사람의 설정 행. 없으면 빈 값. */
	public Optional<SettingsRow> of(long userId) {
		return jdbc.sql("""
				select second_reminder_minutes, quiet_start, quiet_end from studybot.notification_settings
				where user_id = :userId
				""")
			.param("userId", userId)
			.query((rs, rowNum) -> new SettingsRow(rs.getObject("second_reminder_minutes", Integer.class),
					rs.getObject("quiet_start", LocalTime.class), rs.getObject("quiet_end", LocalTime.class)))
			.optional();
	}

	/** 방해 금지 시간에 걸려 미룬 시각. 미룬 적이 없으면 {@code null}. */
	public @Nullable Instant heldUntil(long notificationId) {
		return jdbc.sql("select held_until from studybot.notifications where id = :id")
			.param("id", notificationId)
			.query((rs, rowNum) -> Optional.ofNullable(rs.getObject("held_until", OffsetDateTime.class)))
			.single()
			.map(OffsetDateTime::toInstant)
			.orElse(null);
	}

	public record SettingsRow(@Nullable Integer secondReminderMinutes, @Nullable LocalTime quietStart,
			@Nullable LocalTime quietEnd) {

	}

}
