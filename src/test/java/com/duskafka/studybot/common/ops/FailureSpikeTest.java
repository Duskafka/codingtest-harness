package com.duskafka.studybot.common.ops;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** S24: 급증은 그날 10건 이상이고 절반 이상 실패한 것이다 (사람이 정함 2026-12-23 "10건 이상, 50%"). */
class FailureSpikeTest {

	@ParameterizedTest(name = "실패 {0} / 전체 {1} → {2}")
	@CsvSource({ "0, 0, false", "9, 9, false", "5, 10, true", "4, 10, false", "10, 10, true", "10, 21, false", "11, 21, true",
			"50, 100, true", "49, 100, false" })
	@DisplayName("S24: 급증의 경계값 (10건, 50%)")
	void threshold(long failed, long total, boolean spike) {
		assertThat(FailureSpike.isSpike(failed, total)).isEqualTo(spike);
	}

}
