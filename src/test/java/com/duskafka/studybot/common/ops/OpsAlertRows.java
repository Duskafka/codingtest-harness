package com.duskafka.studybot.common.ops;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** S24 테스트가 운영 알림 행({@code ops_alerts})을 읽고 비우는 도우미. */
public final class OpsAlertRows {

	private final JdbcClient jdbc;

	public OpsAlertRows(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** 다른 테스트가 남긴 알림까지 모두 지운다. 발송기는 DB 전체에서 보낼 행을 고르기 때문이다. */
	public void clear() {
		jdbc.sql("delete from studybot.ops_alerts").update();
	}

	/** 모든 알림 (ID 순서). */
	public List<OpsAlertRow> all() {
		return jdbc.sql("""
				select id, kind, dedupe_key, message, status, attempts, next_attempt_at, sent_at, last_error, created_at
				from studybot.ops_alerts order by id
				""")
			.query((rs, rowNum) -> new OpsAlertRow(rs.getLong("id"), rs.getString("kind"), rs.getString("dedupe_key"),
					rs.getString("message"), rs.getString("status"), rs.getInt("attempts"),
					toInstant(rs.getObject("next_attempt_at", OffsetDateTime.class)),
					toInstant(rs.getObject("sent_at", OffsetDateTime.class)), rs.getString("last_error"),
					toInstant(rs.getObject("created_at", OffsetDateTime.class))))
			.list();
	}

	/** 이 종류의 알림 (ID 순서). */
	public List<OpsAlertRow> of(OpsAlertKind kind) {
		return all().stream().filter(row -> row.kind().equals(kind.name())).toList();
	}

	private static @Nullable Instant toInstant(@Nullable OffsetDateTime value) {
		return value == null ? null : value.toInstant();
	}

	public record OpsAlertRow(long id, String kind, String dedupeKey, String message, String status, int attempts,
			@Nullable Instant nextAttemptAt, @Nullable Instant sentAt, @Nullable String lastError,
			@Nullable Instant createdAt) {

	}

}
