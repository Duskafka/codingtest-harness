package com.duskafka.studybot.discord.link;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code discord_links}와 {@code discord_link_codes} (V24). 부르는 쪽이 트랜잭션을 연다. */
@Repository
@RequiredArgsConstructor
class DiscordLinkRepository {

	private final JdbcClient jdbc;

	/** 이 디스코드 사용자와 이어진 사용자. */
	Optional<Long> findUser(long discordUserId) {
		return this.jdbc.sql("select user_id from studybot.discord_links where discord_user_id = :discordUserId")
			.param("discordUserId", discordUserId)
			.query(Long.class)
			.optional();
	}

	/** 이 사용자가 디스코드 계정을 이은 시각. */
	Optional<Instant> findLinkedAt(long userId) {
		return this.jdbc.sql("select linked_at from studybot.discord_links where user_id = :userId")
			.param("userId", userId)
			.query((rs, rowNum) -> rs.getObject("linked_at", OffsetDateTime.class).toInstant())
			.optional();
	}

	/**
	 * 잇는다. 이 사용자나 이 디스코드 계정이 이미 이어져 있으면 아무것도 하지 않는다. 같은 것을 잇는 다른 트랜잭션이 있으면 끝날 때까지 기다린다.
	 *
	 * @return 이었으면 참
	 */
	boolean insertLink(long userId, long discordUserId, Instant linkedAt) {
		return this.jdbc.sql("""
				insert into studybot.discord_links (user_id, discord_user_id, linked_at)
				values (:userId, :discordUserId, :linkedAt)
				on conflict do nothing
				""")
			.param("userId", userId)
			.param("discordUserId", discordUserId)
			.param("linkedAt", utc(linkedAt))
			.update() == 1;
	}

	void deleteLink(long userId) {
		this.jdbc.sql("delete from studybot.discord_links where user_id = :userId").param("userId", userId).update();
	}

	/** 이 사용자의 코드를 새것으로 바꾼다. */
	void replaceCode(long userId, byte[] codeHash, Instant expiresAt) {
		this.jdbc.sql("""
				insert into studybot.discord_link_codes (user_id, code_hash, expires_at)
				values (:userId, :codeHash, :expiresAt)
				on conflict (user_id) do update set code_hash = excluded.code_hash, expires_at = excluded.expires_at
				""")
			.param("userId", userId)
			.param("codeHash", codeHash)
			.param("expiresAt", utc(expiresAt))
			.update();
	}

	/** 이 코드를 받은 사용자. 만료됐으면 빈 값이다. 잠그지 않으니, 쓸 때는 {@link #useCode}의 결과로 정한다. */
	Optional<Long> findCodeOwner(byte[] codeHash, Instant now) {
		return this.jdbc.sql("""
				select user_id from studybot.discord_link_codes where code_hash = :codeHash and expires_at > :now
				""").param("codeHash", codeHash).param("now", utc(now)).query(Long.class).optional();
	}

	/**
	 * 코드를 쓴다(지운다). 같은 코드를 동시에 쓰면 하나만 참이다.
	 *
	 * @return 지금 쓸 수 있는 코드였으면 참. 이미 썼거나, 새 코드로 바뀌었거나, 만료됐으면 거짓
	 */
	boolean useCode(long userId, byte[] codeHash, Instant now) {
		return this.jdbc.sql("""
				delete from studybot.discord_link_codes
				where user_id = :userId and code_hash = :codeHash and expires_at > :now
				""").param("userId", userId).param("codeHash", codeHash).param("now", utc(now)).update() == 1;
	}

	void deleteCode(long userId) {
		this.jdbc.sql("delete from studybot.discord_link_codes where user_id = :userId").param("userId", userId).update();
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
