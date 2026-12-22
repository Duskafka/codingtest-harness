package com.duskafka.studybot.ledger;

import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** S21 테스트가 정산 스냅샷을 DB에서 바로 읽고, 판정 진행 지점을 정하는 도우미. */
public final class SettlementRows {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final JdbcClient jdbc;

	public SettlementRows(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** 스터디의 정산 스냅샷. 만든 순서다. */
	public List<Row> ofStudy(long studyId) {
		return jdbc.sql("""
				select id, period_type, period_start, period_end, snapshot::text as snapshot, created_at
				from studybot.settlements where study_id = :studyId order by id
				""")
			.param("studyId", studyId)
			.query((rs, rowNum) -> new Row(rs.getLong("id"), rs.getString("period_type"),
					rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class),
					rs.getString("snapshot"),
					Objects.requireNonNull(rs.getObject("created_at", OffsetDateTime.class)).toInstant()))
			.list();
	}

	public List<Row> ofStudy(long studyId, String periodType) {
		return ofStudy(studyId).stream().filter(row -> row.periodType().equals(periodType)).toList();
	}

	/** 판정 진행 지점을 바로 정한다 (판정 배치를 돌리지 않는 테스트). */
	public void setLastJudgedDay(long studyId, @Nullable LocalDate day) {
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", day)
			.param("id", studyId)
			.update();
	}

	/** 그날을 실패로 두고 원장에 벌금 한 줄을 바로 넣는다 (판정 배치를 돌리지 않는 테스트). */
	public void charge(long studyId, long seasonId, long userId, LocalDate studyDay, int amount) {
		new StudyDayRows(jdbc).markJudged(studyId, userId, studyDay, "FAIL");
		long memberDayId = jdbc
			.sql("select id from studybot.member_days where study_id = :studyId and user_id = :userId and study_day = :day")
			.param("studyId", studyId)
			.param("userId", userId)
			.param("day", studyDay)
			.query(Long.class)
			.single();
		jdbc.sql("""
				insert into studybot.penalty_ledger
					(study_id, season_id, user_id, entry_type, amount, member_day_id, created_at, idempotency_key)
				values (:studyId, :seasonId, :userId, 'CHARGE', :amount, :memberDayId, now(), :key)
				""")
			.param("studyId", studyId)
			.param("seasonId", seasonId)
			.param("userId", userId)
			.param("amount", amount)
			.param("memberDayId", memberDayId)
			.param("key", "JUDGE:" + memberDayId)
			.update();
	}

	/** 그날의 벌금을 되돌리는 줄(판정 정정, R10)을 바로 넣는다. 판정 결과는 바꾸지 않는다. */
	public void reverse(long studyId, long seasonId, long userId, LocalDate studyDay, int amount) {
		jdbc.sql("""
				insert into studybot.penalty_ledger
					(study_id, season_id, user_id, entry_type, amount, member_day_id, created_at, idempotency_key)
				select :studyId, :seasonId, :userId, 'REVERSAL', :amount, id, now(), 'TEST_REVERSAL:' || id
				from studybot.member_days where study_id = :studyId and user_id = :userId and study_day = :day
				""")
			.param("studyId", studyId)
			.param("seasonId", seasonId)
			.param("userId", userId)
			.param("amount", amount)
			.param("day", studyDay)
			.update();
	}

	/** 정산 스냅샷 한 행. */
	public record Row(long id, String periodType, LocalDate periodStart, LocalDate periodEnd, String snapshot,
			Instant createdAt) {

		public JsonNode json() {
			return JSON.readTree(snapshot);
		}

		/** 스냅샷에 담긴 한 사람. */
		public JsonNode member(long userId) {
			return json().path("members")
				.valueStream()
				.filter(member -> member.path("userId").asLong() == userId)
				.findFirst()
				.orElseThrow(() -> new AssertionError("스냅샷에 멤버가 없어요: " + userId));
		}

		public List<Long> userIds() {
			return json().path("members").valueStream().map(member -> member.path("userId").asLong()).toList();
		}

	}

}
