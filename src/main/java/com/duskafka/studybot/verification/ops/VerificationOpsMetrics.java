package com.duskafka.studybot.verification.ops;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.FunnelFact;
import com.duskafka.studybot.common.ops.FunnelSource;
import com.duskafka.studybot.common.ops.OpsMetric;
import com.duskafka.studybot.common.ops.OpsMetricKey;
import com.duskafka.studybot.common.ops.OpsMetricSource;
import com.duskafka.studybot.common.time.OpsWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * verification이 아는 주간 지표와 깔때기 시각 (S24, metrics.md 10.1·10.2). 풀이는 인정 시각({@code received_at})으로 나눈다.
 *
 * <p>자동 인증은 GitHub push와 누락 복구(RECOVERY) 풀이다 (10.1 'GitHub·복구 풀이 ÷ 전체 풀이'). 비율은 문제가 정해진 풀이(CONFIRMED)만 센다.
 */
@Component
@RequiredArgsConstructor
class VerificationOpsMetrics implements OpsMetricSource, FunnelSource {

	private final JdbcClient jdbc;

	private final DailyStats stats;

	@Override
	public List<OpsMetric> metrics(OpsWeek week) {
		Solves solves = this.jdbc.sql("""
				select count(distinct user_id) as users, count(*) filter (where status = 'CONFIRMED') as confirmed,
					count(*) filter (where status = 'CONFIRMED' and source in ('GITHUB', 'RECOVERY')) as automatic,
					count(*) filter (where status = 'CONFIRMED' and source = 'SELF_REPORT') as self_reported
				from studybot.solve_records where received_at >= :from and received_at < :to and status <> 'IGNORED'
				""")
			.param("from", week.startsAt().atOffset(ZoneOffset.UTC))
			.param("to", week.endsAt().atOffset(ZoneOffset.UTC))
			.query(Solves.class)
			.single();
		return List.of(OpsMetric.count(OpsMetricKey.WEEKLY_ACTIVE_USERS, solves.users()),
				OpsMetric.ratio(OpsMetricKey.AUTO_SOLVE_RATIO, solves.automatic(), solves.confirmed()),
				OpsMetric.ratio(OpsMetricKey.SELF_REPORT_RATIO, solves.selfReported(), solves.confirmed()),
				identificationFailures(week));
	}

	/** 처음 기록한 순간의 결과로 센다 (사람이 정함 2026-12-23 "처음 기록한 순간"). 나중에 문제를 지정해도 줄지 않는다. */
	private OpsMetric identificationFailures(OpsWeek week) {
		if (!this.stats.startedBy(week.endDay())) {
			return OpsMetric.unavailable(OpsMetricKey.IDENTIFICATION_FAILURE_RATIO);
		}
		long pending = this.stats.totals(DailyStat.SOLVES_PENDING_AT_FIRST, week).count();
		long confirmed = this.stats.totals(DailyStat.SOLVES_CONFIRMED_AT_FIRST, week).count();
		return OpsMetric.ratio(OpsMetricKey.IDENTIFICATION_FAILURE_RATIO, pending, pending + confirmed);
	}

	@Override
	public Map<FunnelFact, Map<Long, Instant>> facts(Instant before) {
		return Map.of(FunnelFact.FIRST_AUTO_SOLVE, FunnelSource.instantByUser(this.jdbc, """
				select user_id, min(received_at) as at from studybot.solve_records
				where received_at < :before and status = 'CONFIRMED' and source in ('GITHUB', 'RECOVERY') group by user_id
				""", before), FunnelFact.LAST_SOLVE, FunnelSource.instantByUser(this.jdbc, """
				select user_id, max(received_at) as at from studybot.solve_records
				where received_at < :before and status <> 'IGNORED' group by user_id
				""", before));
	}

	private record Solves(long users, long confirmed, long automatic, long selfReported) {
	}

}
