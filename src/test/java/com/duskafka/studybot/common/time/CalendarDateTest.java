package com.duskafka.studybot.common.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 시간대의 달력 날짜가 시작하는 시각 (S25 후속). */
class CalendarDateTest {

	@ParameterizedTest(name = "{0} {1} → {2}")
	@DisplayName("S25 후속: 날짜는 그 시간대의 자정에 시작하고, 자정이 없는 날은 그날의 첫 시각에 시작한다")
	@CsvSource({
			"Asia/Seoul, 2026-11-20T14:59:59Z, 2026-11-19T15:00:00Z",
			"Asia/Seoul, 2026-11-20T15:00:00Z, 2026-11-20T15:00:00Z",
			// 여름 시간이 새벽 2시에 끝난 날. 자정은 아직 여름 시간이다
			"America/New_York, 2026-11-01T20:00:00Z, 2026-11-01T04:00:00Z",
			// 여름 시간이 자정에 시작해 00:00이 없고 01:00부터인 날
			"Africa/Cairo, 2026-04-24T10:00:00Z, 2026-04-23T22:00:00Z" })
	void dateStartsAtMidnightOfItsZone(String zone, Instant instant, Instant start) {
		assertThat(CalendarDate.startOf(instant, ZoneId.of(zone))).isEqualTo(start);
	}

}
