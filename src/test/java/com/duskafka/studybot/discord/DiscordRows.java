package com.duskafka.studybot.discord;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;

/** S30 테스트가 디스코드 연결과 수신함의 디스코드 행을 DB에서 직접 준비하고 읽는 도우미. */
public final class DiscordRows {

	private final JdbcClient jdbc;

	public DiscordRows(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** 사용자를 새 디스코드 계정에 이어 두고 그 디스코드 사용자 ID를 돌려준다. */
	public long link(long userId) {
		long discordUserId = DiscordInteractions.newDiscordUserId();
		link(userId, discordUserId);
		return discordUserId;
	}

	public void link(long userId, long discordUserId) {
		jdbc.sql("""
				insert into studybot.discord_links (user_id, discord_user_id, linked_at)
				values (:userId, :discordUserId, :linkedAt)
				""")
			.param("userId", userId)
			.param("discordUserId", discordUserId)
			.param("linkedAt", Timestamp.from(Instant.parse("2026-11-01T00:00:00Z")))
			.update();
	}

	/** 이 사용자에게 이어진 디스코드 계정. */
	public Optional<Long> discordUserOf(long userId) {
		return jdbc.sql("select discord_user_id from studybot.discord_links where user_id = :userId")
			.param("userId", userId)
			.query(Long.class)
			.optional();
	}

	/** 이 디스코드 계정에 이어진 사용자들. 하나를 넘을 수 없다. */
	public List<Long> usersOf(long discordUserId) {
		return jdbc.sql("select user_id from studybot.discord_links where discord_user_id = :discordUserId")
			.param("discordUserId", discordUserId)
			.query(Long.class)
			.list();
	}

	/** 이 사용자의 아직 쓰지 않은 연결 코드의 해시. */
	public Optional<byte[]> codeHashOf(long userId) {
		return jdbc.sql("select code_hash from studybot.discord_link_codes where user_id = :userId")
			.param("userId", userId)
			.query(byte[].class)
			.optional();
	}

	/** 이 글이 들어 있는 SQL이 다른 트랜잭션의 잠금을 기다리고 있는지. */
	public boolean someoneWaits(String sqlPart) {
		return jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and pid <> pg_backend_pid()
					and wait_event_type = 'Lock' and strpos(query, :part) > 0
				""").param("part", sqlPart).query(Long.class).single() > 0;
	}

	/** 이 상호작용의 수신함 행들. */
	public List<InboxRow> inbox(String interactionId) {
		return jdbc.sql("""
				select event_type, payload::text as payload, status, attempts, received_at, processed_at
				from studybot.webhook_inbox where source = 'DISCORD' and delivery_id = :id
				""")
			.param("id", interactionId)
			.query((rs, rowNum) -> new InboxRow(rs.getString("event_type"), rs.getString("payload"), rs.getString("status"),
					rs.getInt("attempts"), rs.getObject("received_at", OffsetDateTime.class).toInstant(),
					rs.getObject("processed_at", OffsetDateTime.class).toInstant()))
			.list();
	}

	/** 수신함 행 하나. */
	public record InboxRow(String eventType, String payload, String status, int attempts, Instant receivedAt,
			Instant processedAt) {
	}

}
