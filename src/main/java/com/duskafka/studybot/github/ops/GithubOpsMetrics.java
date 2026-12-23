package com.duskafka.studybot.github.ops;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.DailyStats.Totals;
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

/** github이 아는 주간 지표와 깔때기 시각 (S24, metrics.md 10.2): 웹훅 처리 지연, 누락 복구, 수신함 실패·DEAD, 레포를 처음 연결한 시각. */
@Component
@RequiredArgsConstructor
class GithubOpsMetrics implements OpsMetricSource, FunnelSource {

	private final JdbcClient jdbc;

	private final DailyStats stats;

	@Override
	public List<OpsMetric> metrics(OpsWeek week) {
		Unfinished unfinished = this.jdbc.sql("""
				select count(*) filter (where status = 'FAILED') as failed, count(*) filter (where status = 'DEAD') as dead
				from studybot.webhook_inbox where received_at >= :from and received_at < :to and status in ('FAILED', 'DEAD')
				""")
			.param("from", week.startsAt().atOffset(ZoneOffset.UTC))
			.param("to", week.endsAt().atOffset(ZoneOffset.UTC))
			.query(Unfinished.class)
			.single();
		boolean measured = this.stats.startedBy(week.endDay());
		Totals delay = this.stats.totals(DailyStat.WEBHOOK_DELAY, week);
		return List.of(
				measured ? OpsMetric.measured(OpsMetricKey.WEBHOOK_DELAY_P95, delay.p95(), delay.count())
						: OpsMetric.unavailable(OpsMetricKey.WEBHOOK_DELAY_P95),
				measured ? OpsMetric.count(OpsMetricKey.WEBHOOK_RECOVERED,
						this.stats.totals(DailyStat.WEBHOOK_RECOVERED, week).count())
						: OpsMetric.unavailable(OpsMetricKey.WEBHOOK_RECOVERED),
				OpsMetric.count(OpsMetricKey.INBOX_FAILED, unfinished.failed()),
				OpsMetric.count(OpsMetricKey.INBOX_DEAD, unfinished.dead()));
	}

	@Override
	public Map<FunnelFact, Map<Long, Instant>> facts(Instant before) {
		return Map.of(FunnelFact.REPO_LINKED, FunnelSource.instantByUser(this.jdbc, """
				select user_id, min(created_at) as at from studybot.linked_repositories where created_at < :before group by user_id
				""", before));
	}

	private record Unfinished(long failed, long dead) {
	}

}
