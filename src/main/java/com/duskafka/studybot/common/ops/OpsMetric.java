package com.duskafka.studybot.common.ops;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 한 주의 지표 값 하나.
 *
 * @param value 값. 비율이면 0~1, 시간이면 ms, 아니면 개수다. 분모가 0이거나, 잰 것이 없거나, 알 수 없는 주({@link #unavailable})면
 * {@code null}
 * @param numerator 비율의 분자. 비율이 아니면 {@code null}
 * @param denominator 비율의 분모, 또는 시간·쿼리 수를 잰 횟수. 없으면 {@code null}
 */
public record OpsMetric(OpsMetricKey key, @Nullable Double value, @Nullable Long numerator,
		@Nullable Long denominator) {

	public OpsMetric {
		Objects.requireNonNull(key, "key");
	}

	public static OpsMetric count(OpsMetricKey key, long value) {
		return new OpsMetric(key, (double) value, null, null);
	}

	public static OpsMetric ratio(OpsMetricKey key, long numerator, long denominator) {
		return new OpsMetric(key, denominator == 0 ? null : (double) numerator / denominator, numerator, denominator);
	}

	/** 잰 값. 잰 것이 없으면 값이 없다. */
	public static OpsMetric measured(OpsMetricKey key, long value, long samples) {
		return new OpsMetric(key, samples == 0 ? null : (double) value, null, samples);
	}

	/** 이 주의 값을 알 수 없다: 재기 시작하기 전이거나, 재료가 된 기록을 보관 기간이 지나 지웠다. 0과 다르다. */
	public static OpsMetric unavailable(OpsMetricKey key) {
		return new OpsMetric(key, null, null, null);
	}

	/** 값을 아직 재지 않은 주라 분모만 안다 (방장 공유율, 10.3 '측정할 수 없음'). */
	public static OpsMetric unmeasurable(OpsMetricKey key, long denominator) {
		return new OpsMetric(key, null, null, denominator);
	}

}
