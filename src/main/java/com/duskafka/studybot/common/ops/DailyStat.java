package com.duskafka.studybot.common.ops;

import java.util.List;

/**
 * 앱이 직접 재서 하루 합계로 남기는 값 (V20 {@code ops_daily_stats}, S24). 이름이 DB에 들어가니 바꾸지 않는다. DB의 다른 테이블로 셀 수 있는 값은
 * 여기에 두지 않는다.
 */
public enum DailyStat {

	/** 웹훅 처리 지연 (10.2). */
	WEBHOOK_DELAY(true),

	/** 누락 복구로 메운 웹훅 수 (10.2). */
	WEBHOOK_RECOVERED(false),

	/** push에서 처음 기록할 때 문제를 식별한 풀이 수 (10.2 식별 실패율의 분모 일부). */
	SOLVES_CONFIRMED_AT_FIRST(false),

	/** push에서 처음 기록할 때 확인 대기로 남긴 풀이 수 (10.2 식별 실패율의 분자). */
	SOLVES_PENDING_AT_FIRST(false),

	/** 판정한 날이나 오류가 있던 판정 배치 한 번의 소요 시간 (10.2). */
	JUDGMENT_RUN(true),

	/** 판정 배치가 판정을 마친 스터디 일 수. */
	JUDGED_DAYS(false),

	/** 그중 밀려서 한 실행에서 이어 판정한 날 수: 스터디마다 한 실행의 두 번째 날부터 (10.2 '따라잡은 날 수'). */
	CAUGHT_UP_DAYS(false),

	/** 푸시 서비스가 404·410을 줘서 지운 구독 수 (10.2). */
	SUBSCRIPTIONS_REMOVED(false),

	/** 오늘 현황 API의 처리 시간 (10.2). */
	TODAY_API(true),

	/** 오늘 현황 API 한 번이 부른 SQL 수 (10.2). */
	TODAY_API_QUERIES(false);

	/**
	 * 시간 구간의 위 끝(ms). p95를 이 값으로 어림한다. 저장된 구간과 이어지게 하려면 값을 빼지 말고 더하기만 한다.
	 */
	static final List<Long> TIME_BUCKETS_MS = List.of(5L, 10L, 20L, 30L, 50L, 75L, 100L, 150L, 200L, 300L, 500L, 750L,
			1_000L, 1_500L, 2_000L, 3_000L, 5_000L, 7_500L, 10_000L, 15_000L, 30_000L, 60_000L, 120_000L, 300_000L,
			600_000L, 1_800_000L, 3_600_000L);

	private final boolean timed;

	DailyStat(boolean timed) {
		this.timed = timed;
	}

	boolean isTimed() {
		return this.timed;
	}

	/** 값이 들어갈 구간. 시간이 아니면 0이고, 가장 긴 구간보다 길면 {@link Long#MAX_VALUE}다. */
	long bucketOf(long value) {
		if (!this.timed) {
			return 0;
		}
		return TIME_BUCKETS_MS.stream().filter(bound -> value <= bound).findFirst().orElse(Long.MAX_VALUE);
	}

}
