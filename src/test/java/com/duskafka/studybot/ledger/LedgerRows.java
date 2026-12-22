package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;

import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * S20 테스트가 원장 줄을 DB에서 바로 읽고, 벌금 방식이 있는 스터디를 준비하는 도우미. 사용자·스터디·규칙·기수·멤버십은
 * {@link StudyDayRows}로 넣는다.
 */
public final class LedgerRows {

	private final JdbcClient jdbc;

	private final StudyDayRows rows;

	public LedgerRows(JdbcClient jdbc) {
		this.jdbc = jdbc;
		this.rows = new StudyDayRows(jdbc);
	}

	/**
	 * 방장과 멤버 한 명이 있는 스터디: 서울, 기준 시각 00:00, 유예 30분, 목표 1문제, 1기 11-01~11-28.
	 *
	 * @param penaltyType 벌금 방식 ({@code NONE}, {@code FINE}, {@code DEPOSIT_REFUND})
	 */
	public LedgerStudy study(String prefix, String penaltyType, int fineAmount) {
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		setPenalty(studyId, penaltyType, fineAmount);
		long seasonId = rows.addSeason(studyId, 1, NOV_1, NOV_28);
		long ownerId = rows.newUser(prefix + "-owner");
		rows.joinAsOwner(studyId, ownerId, NOV_1);
		long memberId = rows.newUser(prefix + "-member");
		long membershipId = rows.join(studyId, memberId, NOV_1);
		return new LedgerStudy(studyId, seasonId, ownerId, memberId, membershipId);
	}

	/** 스터디의 모든 규칙 버전의 벌금 방식과 금액을 바꾼다. */
	public void setPenalty(long studyId, String penaltyType, int fineAmount) {
		jdbc.sql("""
				update studybot.study_rules set penalty_type = :type, fine_amount = :amount where study_id = :studyId
				""")
			.param("type", penaltyType)
			.param("amount", fineAmount)
			.param("studyId", studyId)
			.update();
	}

	/** 규칙 버전 하나의 벌금 방식과 금액을 바꾼다. */
	public void setRulePenalty(long ruleId, String penaltyType, int fineAmount) {
		jdbc.sql("update studybot.study_rules set penalty_type = :type, fine_amount = :amount where id = :id")
			.param("type", penaltyType)
			.param("amount", fineAmount)
			.param("id", ruleId)
			.update();
	}

	/** 스터디의 원장 줄. 넣은 순서다. */
	public List<Entry> entries(long studyId) {
		return jdbc.sql("""
				select id, study_id, season_id, user_id, entry_type, amount, member_day_id, memo, created_by, created_at,
					idempotency_key
				from studybot.penalty_ledger where study_id = :studyId order by id
				""")
			.param("studyId", studyId)
			.query((rs, rowNum) -> new Entry(rs.getLong("id"), rs.getLong("study_id"), rs.getLong("season_id"),
					rs.getLong("user_id"), rs.getString("entry_type"), rs.getInt("amount"),
					rs.getObject("member_day_id", Long.class), rs.getString("memo"),
					rs.getObject("created_by", Long.class),
					Objects.requireNonNull(rs.getObject("created_at", OffsetDateTime.class)).toInstant(),
					rs.getString("idempotency_key")))
			.list();
	}

	/** 한 사람의 원장 줄. 넣은 순서다. */
	public List<Entry> entries(long studyId, long userId) {
		return entries(studyId).stream().filter(entry -> entry.userId() == userId).toList();
	}

	/** 원장 한 줄. */
	public record Entry(long id, long studyId, long seasonId, long userId, String type, int amount,
			@Nullable Long memberDayId, @Nullable String memo, @Nullable Long createdBy, Instant createdAt, String key) {
	}

	/** 테스트가 만든 스터디. {@code membershipId}는 멤버(방장 아님)의 멤버십이다. */
	public record LedgerStudy(long studyId, long seasonId, long ownerId, long memberId, long membershipId) {
	}

}
