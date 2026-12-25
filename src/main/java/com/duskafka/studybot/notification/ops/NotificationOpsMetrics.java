package com.duskafka.studybot.notification.ops;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.FunnelFact;
import com.duskafka.studybot.common.ops.FunnelSource;
import com.duskafka.studybot.common.ops.OpsMetric;
import com.duskafka.studybot.common.ops.OpsMetricKey;
import com.duskafka.studybot.common.ops.OpsMetricSource;
import com.duskafka.studybot.common.time.OpsWeek;
import com.duskafka.studybot.notification.kakao.KakaoShareProperties;
import com.duskafka.studybot.notification.retention.NotificationRetention;
import com.duskafka.studybot.progress.MemberDayResults;
import com.duskafka.studybot.progress.MemberDayResults.Day;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * notification이 아는 주간 지표와 깔때기 시각 (S24, metrics.md 10.1·10.2). 알림 행은 90일 뒤 지우니({@link NotificationRetention}) 월요일의 행이
 * 지워지기 시작한 주는 알림 지표를 계산하지 않는다. 남은 행만으로 세면 틀린 값이 맞는 값처럼 보인다.
 */
@Component
@RequiredArgsConstructor
class NotificationOpsMetrics implements OpsMetricSource, FunnelSource {

	private final JdbcClient jdbc;

	private final MemberDayResults memberDays;

	private final DailyStats stats;

	private final KakaoShareProperties kakao;

	private final Clock clock;

	@Override
	public List<OpsMetric> metrics(OpsWeek week) {
		OpsMetric removed = this.stats.startedBy(week.endDay())
				? OpsMetric.count(OpsMetricKey.SUBSCRIPTIONS_REMOVED,
						this.stats.totals(DailyStat.SUBSCRIPTIONS_REMOVED, week).count())
				: OpsMetric.unavailable(OpsMetricKey.SUBSCRIPTIONS_REMOVED);
		return Stream.concat(notificationMetrics(week), Stream.of(removed)).toList();
	}

	private Stream<OpsMetric> notificationMetrics(OpsWeek week) {
		if (!week.startsAt().plus(NotificationRetention.RETENTION).isAfter(this.clock.instant())) {
			return Stream
				.of(OpsMetricKey.REMINDER_CONVERSION, OpsMetricKey.OWNER_SHARE_RATIO, OpsMetricKey.NOTIFICATION_SUCCESS_RATIO,
						OpsMetricKey.NOTIFICATION_NO_SUBSCRIPTION)
				.map(OpsMetric::unavailable);
		}
		Delivery delivery = this.jdbc.sql("""
				select count(*) filter (where status = 'SENT') as sent, count(*) filter (where status = 'FAILED') as failed,
					count(*) filter (where status = 'FAILED' and last_error = 'NO_SUBSCRIPTION') as no_subscription
				from studybot.notifications where created_at >= :from and created_at < :to
				""")
			.param("from", week.startsAt().atOffset(ZoneOffset.UTC))
			.param("to", week.endsAt().atOffset(ZoneOffset.UTC))
			.query(Delivery.class)
			.single();
		return Stream.of(reminderConversion(week), ownerShares(week),
				OpsMetric.ratio(OpsMetricKey.NOTIFICATION_SUCCESS_RATIO, delivery.sent(), delivery.sent() + delivery.failed()),
				OpsMetric.count(OpsMetricKey.NOTIFICATION_NO_SUBSCRIPTION, delivery.noSubscription()));
	}

	/** 알림 전환율 (10.1 쿼리 예시): 마감 전 알림을 보낸 멤버 일 가운데 그날 성공한 비율. */
	private OpsMetric reminderConversion(OpsWeek week) {
		Map<Day, Boolean> successes = this.memberDays.between(week.startDay(), week.endDay());
		List<Boolean> reminded = this.jdbc.sql("""
				select distinct study_id, user_id, study_day from studybot.notifications
				where type = 'REMINDER' and status = 'SENT' and study_day between :from and :to
				""")
			.param("from", week.startDay())
			.param("to", week.endDay())
			.query(Day.class)
			.list()
			.stream()
			.filter(successes::containsKey)
			.map(successes::get)
			.toList();
		return OpsMetric.ratio(OpsMetricKey.REMINDER_CONVERSION, reminded.stream().filter(success -> success).count(),
				reminded.size());
	}

	/**
	 * 방장 공유율 (10.1, S29): 공유 유도를 보낸 날 가운데 카카오톡 공유 결과를 받은 날의 비율. 스터디마다 따로 센다. 서버에 키가 없거나 이 주까지
	 * 받은 결과가 하나도 없으면 아직 재지 않은 주라 분모만 준다. 그래서 재기 전의 주가 0%로 보이지 않는다 (결정 제안서 022 8-A).
	 */
	private OpsMetric ownerShares(OpsWeek week) {
		OwnerShares shares = this.jdbc.sql("""
				select count(*) as prompted,
					count(*) filter (where exists (select 1 from studybot.kakao_share_days s
						where s.study_id = p.study_id and s.study_day = p.study_day)) as shared,
					exists (select 1 from studybot.kakao_share_days where study_day <= :to) as measured
				from (select distinct study_id, study_day from studybot.notifications
					where type = 'SHARE_PROMPT' and status = 'SENT' and study_day between :from and :to) p
				""")
			.param("from", week.startDay())
			.param("to", week.endDay())
			.query(OwnerShares.class)
			.single();
		return this.kakao.enabled() && shares.measured()
				? OpsMetric.ratio(OpsMetricKey.OWNER_SHARE_RATIO, shares.shared(), shares.prompted())
				: OpsMetric.unmeasurable(OpsMetricKey.OWNER_SHARE_RATIO, shares.prompted());
	}

	@Override
	public Map<FunnelFact, Map<Long, Instant>> facts(Instant before) {
		return Map.of(FunnelFact.PUSH_ALLOWED, FunnelSource.instantByUser(this.jdbc, """
				select user_id, min(created_at) as at from studybot.push_subscriptions where created_at < :before group by user_id
				""", before));
	}

	private record Delivery(long sent, long failed, long noSubscription) {
	}

	private record OwnerShares(long prompted, long shared, boolean measured) {
	}

}
