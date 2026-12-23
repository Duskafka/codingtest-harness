package com.duskafka.studybot.judgment.ops;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.DailyStats.Totals;
import com.duskafka.studybot.common.ops.OpsMetric;
import com.duskafka.studybot.common.ops.OpsMetricKey;
import com.duskafka.studybot.common.ops.OpsMetricSource;
import com.duskafka.studybot.common.time.OpsWeek;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 판정 배치의 주간 지표 (S24, metrics.md 10.2 '판정 배치 소요 시간, 따라잡은 날 수'). 배치가 돈 날(서울)로 센다. */
@Component
@RequiredArgsConstructor
class JudgmentOpsMetrics implements OpsMetricSource {

	private final DailyStats stats;

	@Override
	public List<OpsMetric> metrics(OpsWeek week) {
		if (!this.stats.startedBy(week.endDay())) {
			return List.of(OpsMetric.unavailable(OpsMetricKey.JUDGMENT_RUN_MAX), OpsMetric.unavailable(OpsMetricKey.JUDGED_DAYS),
					OpsMetric.unavailable(OpsMetricKey.CAUGHT_UP_DAYS));
		}
		Totals runs = this.stats.totals(DailyStat.JUDGMENT_RUN, week);
		return List.of(OpsMetric.measured(OpsMetricKey.JUDGMENT_RUN_MAX, runs.max(), runs.count()),
				OpsMetric.count(OpsMetricKey.JUDGED_DAYS, this.stats.totals(DailyStat.JUDGED_DAYS, week).count()),
				OpsMetric.count(OpsMetricKey.CAUGHT_UP_DAYS, this.stats.totals(DailyStat.CAUGHT_UP_DAYS, week).count()));
	}

}
