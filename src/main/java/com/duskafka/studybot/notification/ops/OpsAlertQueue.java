package com.duskafka.studybot.notification.ops;

import com.duskafka.studybot.common.ops.OpsAlert;
import com.duskafka.studybot.common.ops.OpsAlerts;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 운영 알림의 아웃박스 ({@code ops_alerts}, V20, 결정 제안서 019). 다른 모듈은 {@link OpsAlerts}로 넣기만 한다.
 *
 * <p>발송 규칙은 {@code notification.persistence.NotificationQueue}와 같다: {@code FOR UPDATE SKIP LOCKED}로 가져와 잠금 만료 시각과
 * 함께 먼저 커밋하고, 결과는 그 시각이 같을 때만 남긴다.
 */
@Component
@RequiredArgsConstructor
class OpsAlertQueue implements OpsAlerts {

	private final JdbcClient jdbc;

	private final Clock clock;

	@Override
	@Transactional
	public boolean raise(OpsAlert alert) {
		return this.jdbc.sql("""
				insert into studybot.ops_alerts (kind, dedupe_key, message, status, next_attempt_at, created_at)
				values (:kind, :dedupeKey, :message, 'PENDING', :now, :now)
				on conflict (dedupe_key) do nothing
				""")
			.param("kind", alert.kind().name())
			.param("dedupeKey", alert.dedupeKey())
			.param("message", alert.message())
			.param("now", utc(this.clock.instant()))
			.update() > 0;
	}

	/** 잠금이 만료된 발송 중 행을 발송 대기로 되돌린다. */
	@Transactional
	int releaseExpiredLocks(Instant now) {
		return this.jdbc.sql("""
				update studybot.ops_alerts set status = 'PENDING', locked_until = null, next_attempt_at = :now
				where status = 'SENDING' and locked_until <= :now
				""").param("now", utc(now)).update();
	}

	/** 보낼 때가 된 행을 {@code limit}개까지 가져와 발송 중으로 바꾼다. 먼저 남긴 것부터다. */
	@Transactional
	List<Claimed> claim(Instant now, Instant lockedUntil, int limit) {
		return this.jdbc.sql("""
				update studybot.ops_alerts set status = 'SENDING', locked_until = :lockedUntil
				where id in (select id from studybot.ops_alerts where status = 'PENDING' and next_attempt_at <= :now
					order by id limit :limit for update skip locked)
				returning id, message, attempts
				""")
			.param("lockedUntil", utc(lockedUntil))
			.param("now", utc(now))
			.param("limit", limit)
			.query(Claimed.class)
			.list()
			.stream()
			.sorted(Comparator.comparingLong(Claimed::id))
			.toList();
	}

	@Transactional
	void markSent(List<Claimed> alerts, Instant lockedUntil, Instant now) {
		this.jdbc.sql("""
				update studybot.ops_alerts set status = 'SENT', sent_at = :now, attempts = attempts + 1, locked_until = null,
					last_error = null
				where id in (:ids) and status = 'SENDING' and locked_until = :lockedUntil
				""").param("ids", ids(alerts)).param("lockedUntil", utc(lockedUntil)).param("now", utc(now)).update();
	}

	@Transactional
	void markFailed(List<Claimed> alerts, Instant lockedUntil, String error) {
		this.jdbc.sql("""
				update studybot.ops_alerts set status = 'FAILED', attempts = attempts + 1, locked_until = null, last_error = :error
				where id in (:ids) and status = 'SENDING' and locked_until = :lockedUntil
				""").param("ids", ids(alerts)).param("lockedUntil", utc(lockedUntil)).param("error", error).update();
	}

	@Transactional
	void retryLater(Claimed alert, Instant lockedUntil, Instant nextAttemptAt, String error) {
		this.jdbc.sql("""
				update studybot.ops_alerts set status = 'PENDING', attempts = attempts + 1, locked_until = null,
					next_attempt_at = :nextAttemptAt, last_error = :error
				where id = :id and status = 'SENDING' and locked_until = :lockedUntil
				""")
			.param("id", alert.id())
			.param("lockedUntil", utc(lockedUntil))
			.param("nextAttemptAt", utc(nextAttemptAt))
			.param("error", error)
			.update();
	}

	/** 아직 보내지 못한 알림 수 (기다리는 것 + 그만둔 것). 운영 채널이 막혔을 때 화면으로라도 알게 한다. */
	long countUnsent() {
		return this.jdbc.sql("select count(*) from studybot.ops_alerts where status <> 'SENT'").query(Long.class).single();
	}

	@Transactional
	int deleteCreatedUntil(Instant until) {
		return this.jdbc.sql("delete from studybot.ops_alerts where created_at <= :until").param("until", utc(until)).update();
	}

	private static List<Long> ids(List<Claimed> alerts) {
		return alerts.stream().map(Claimed::id).toList();
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

	/** 발송기가 가져간 알림. */
	record Claimed(long id, String message, int attempts) {
	}

}
