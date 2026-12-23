package com.duskafka.studybot.progress.ops;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.DailyStats.Totals;
import com.duskafka.studybot.common.ops.OpsMetric;
import com.duskafka.studybot.common.ops.OpsMetricKey;
import com.duskafka.studybot.common.ops.OpsMetricSource;
import com.duskafka.studybot.common.time.OpsWeek;
import com.duskafka.studybot.study.StudyProfiles;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * progress가 아는 주간 지표 (S24, metrics.md 10.1·10.2). 판정 지표는 그 주의 스터디 일로 센다. 판정한 시각으로 세면 일요일의 판정이 월요일 새벽이라
 * 늘 다음 주로 넘어간다.
 */
@Component
@RequiredArgsConstructor
class ProgressOpsMetrics implements OpsMetricSource {

	private final JdbcClient jdbc;

	private final StudyProfiles studies;

	private final DailyStats stats;

	@Override
	public List<OpsMetric> metrics(OpsWeek week) {
		List<Long> judgedStudies = this.jdbc.sql("""
				select distinct study_id from studybot.member_days
				where study_day between :from and :to and result is not null
				""").param("from", week.startDay()).param("to", week.endDay()).query(Long.class).list();
		Judgments judgments = this.jdbc.sql("""
				select count(*) as total, count(*) filter (where result = 'SUCCESS') as successes,
					count(*) filter (where result = 'FAIL') as failures,
					count(*) filter (where result_source in ('LATE_SOLVE', 'APPEAL')) as corrected
				from studybot.member_days where study_day between :from and :to and result is not null
				""")
			.param("from", week.startDay())
			.param("to", week.endDay())
			.query(Judgments.class)
			.single();
		boolean measured = this.stats.startedBy(week.endDay());
		Totals time = this.stats.totals(DailyStat.TODAY_API, week);
		Totals queries = this.stats.totals(DailyStat.TODAY_API_QUERIES, week);
		return List.of(OpsMetric.count(OpsMetricKey.ACTIVE_STUDIES, this.studies.countGroups(judgedStudies)),
				OpsMetric.ratio(OpsMetricKey.DAILY_SUCCESS_RATIO, judgments.successes(),
						judgments.successes() + judgments.failures()),
				OpsMetric.ratio(OpsMetricKey.JUDGMENT_CORRECTION_RATIO, judgments.corrected(), judgments.total()),
				measured ? OpsMetric.measured(OpsMetricKey.TODAY_API_P95, time.p95(), time.count())
						: OpsMetric.unavailable(OpsMetricKey.TODAY_API_P95),
				measured ? OpsMetric.measured(OpsMetricKey.TODAY_API_QUERIES_MAX, queries.max(), queries.count())
						: OpsMetric.unavailable(OpsMetricKey.TODAY_API_QUERIES_MAX));
	}

	private record Judgments(long total, long successes, long failures, long corrected) {
	}

}
