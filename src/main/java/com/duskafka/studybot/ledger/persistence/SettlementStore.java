package com.duskafka.studybot.ledger.persistence;

import com.duskafka.studybot.ledger.SettlementPeriod;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 정산 스냅샷 저장소 (data-model.md 4.3 {@code settlements}, S21). 추가와 조회만 있다. 스냅샷은 만든 시점의 값이라 고치거나 지우지 않는다 (5.11).
 *
 * <p>{@code snapshot}(JSONB)은 문자열로 주고받는다. JSONB를 엔티티에 매핑하면 Hibernate의 JSON 변환기에 기대게 된다 (알림
 * {@code payload}와 같은 이유, {@code NotificationQueue}). JPA 트랜잭션 관리자가 같은 JDBC 연결을 내주므로 같은 트랜잭션이다.
 */
@Component
@RequiredArgsConstructor
public class SettlementStore {

	private static final String SELECT = """
			select period_type, period_start, period_end, cast(snapshot as text) as snapshot, created_at
			from studybot.settlements
			where study_id = :studyId and period_type = :period
			""";

	private final JdbcClient jdbc;

	/**
	 * 스냅샷을 넣는다. 같은 기간이 이미 있으면 아무것도 하지 않는다.
	 *
	 * @return 새로 넣었는지
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean insertIfAbsent(long studyId, StoredSettlement settlement) {
		return this.jdbc.sql("""
				insert into studybot.settlements (study_id, period_type, period_start, period_end, snapshot, created_at)
				values (:studyId, :period, :start, :end, cast(:snapshot as jsonb), :createdAt)
				on conflict (study_id, period_type, period_start) do nothing
				""")
			.param("studyId", studyId)
			.param("period", settlement.period().name())
			.param("start", settlement.periodStart())
			.param("end", settlement.periodEnd())
			.param("snapshot", settlement.snapshot())
			.param("createdAt", OffsetDateTime.ofInstant(settlement.createdAt(), ZoneOffset.UTC))
			.update() == 1;
	}

	/** 그 기간의 스냅샷. */
	@Transactional(readOnly = true)
	public Optional<StoredSettlement> find(long studyId, SettlementPeriod period, LocalDate periodStart) {
		return this.jdbc.sql(SELECT + " and period_start = :start")
			.param("studyId", studyId)
			.param("period", period.name())
			.param("start", periodStart)
			.query(SettlementStore::map)
			.optional();
	}

	/** 기간이 가장 늦은 스냅샷. */
	@Transactional(readOnly = true)
	public Optional<StoredSettlement> latest(long studyId, SettlementPeriod period) {
		return page(studyId, period, 1, 0).stream().findFirst();
	}

	/** 스터디의 스냅샷, 기간이 늦은 것부터. */
	@Transactional(readOnly = true)
	public List<StoredSettlement> page(long studyId, SettlementPeriod period, int limit, long offset) {
		return this.jdbc.sql(SELECT + " order by period_start desc limit :limit offset :offset")
			.param("studyId", studyId)
			.param("period", period.name())
			.param("limit", limit)
			.param("offset", offset)
			.query(SettlementStore::map)
			.list();
	}

	@Transactional(readOnly = true)
	public long count(long studyId, SettlementPeriod period) {
		return this.jdbc
			.sql("select count(*) from studybot.settlements where study_id = :studyId and period_type = :period")
			.param("studyId", studyId)
			.param("period", period.name())
			.query(Long.class)
			.single();
	}

	private static StoredSettlement map(ResultSet rs, int rowNum) throws SQLException {
		return new StoredSettlement(SettlementPeriod.valueOf(rs.getString("period_type")),
				rs.getObject("period_start", LocalDate.class), rs.getObject("period_end", LocalDate.class),
				rs.getString("snapshot"), rs.getObject("created_at", OffsetDateTime.class).toInstant());
	}

	/**
	 * 정산 스냅샷 한 행.
	 *
	 * @param period 기간의 종류
	 * @param periodStart 첫 스터디 일
	 * @param periodEnd 마지막 스터디 일 (포함)
	 * @param snapshot 스냅샷 JSON
	 * @param createdAt 만든 시각
	 */
	public record StoredSettlement(SettlementPeriod period, LocalDate periodStart, LocalDate periodEnd, String snapshot,
			Instant createdAt) {

		public StoredSettlement {
			Objects.requireNonNull(period, "period");
			Objects.requireNonNull(periodStart, "periodStart");
			Objects.requireNonNull(periodEnd, "periodEnd");
			Objects.requireNonNull(snapshot, "snapshot");
			Objects.requireNonNull(createdAt, "createdAt");
		}

	}

}
