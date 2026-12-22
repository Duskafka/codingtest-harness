package com.duskafka.studybot.common.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 주간 정산이 다루는 주 (S21, 5.11 '월요일 09:00'). 2026-11-09는 월요일이다. */
class SettlementWeekTest {

	private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

	private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

	@ParameterizedTest(name = "{0} -> {1}~{2}")
	@CsvSource({ "2026-11-09T08:59:59, 2026-10-26, 2026-11-01", "2026-11-09T09:00, 2026-11-02, 2026-11-08",
			"2026-11-11T12:00, 2026-11-02, 2026-11-08", "2026-11-15T23:59, 2026-11-02, 2026-11-08",
			"2026-11-16T08:59, 2026-11-02, 2026-11-08", "2026-11-16T09:00, 2026-11-09, 2026-11-15" })
	@DisplayName("S21: 월요일 09:00이 지난 가장 최근 주의 월요일부터 일요일까지다")
	void latestWeek(LocalDateTime local, LocalDate start, LocalDate end) {
		SettlementWeek week = SettlementWeek.latestAt(local.atZone(SEOUL).toInstant(), SEOUL);

		assertThat(week.startDay()).isEqualTo(start);
		assertThat(week.endDay()).isEqualTo(end);
	}

	@Test
	@DisplayName("S21: 09:00은 스터디 시간대이고, 서머타임이 끝난 주에도 현지 09:00이다")
	void nineInStudyTimeZoneAcrossDst() {
		// 미국 동부는 2026-11-01에 서머타임이 끝난다. 10/26 09:00은 UTC 13:00, 11/2와 11/9 09:00은 UTC 14:00이다
		SettlementWeek week = SettlementWeek.latestAt(Instant.parse("2026-11-02T13:59:59Z"), NEW_YORK);
		assertThat(week.startDay()).isEqualTo(LocalDate.of(2026, 10, 19));
		assertThat(week.settleAt()).isEqualTo(Instant.parse("2026-10-26T13:00:00Z"));
		assertThat(week.nextSettleAt()).isEqualTo(Instant.parse("2026-11-02T14:00:00Z"));

		assertThat(SettlementWeek.latestAt(Instant.parse("2026-11-02T14:00:00Z"), NEW_YORK).startDay())
			.isEqualTo(LocalDate.of(2026, 10, 26));
	}

}
