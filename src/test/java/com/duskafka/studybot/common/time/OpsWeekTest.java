package com.duskafka.studybot.common.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** S24: 운영 지표의 한 주는 서울 날짜로 월요일부터 일요일까지다 (사람이 정함 2026-12-23 "한 주씩 고르기"). */
class OpsWeekTest {

	private static final LocalDate MONDAY = LocalDate.of(2026, 12, 14);

	@Test
	@DisplayName("S24: 한 주는 월요일 0시(서울)부터 다음 월요일 0시 직전까지다")
	void bounds() {
		OpsWeek week = new OpsWeek(MONDAY);

		assertThat(week.endDay()).isEqualTo(LocalDate.of(2026, 12, 20));
		assertThat(week.startsAt()).isEqualTo(Instant.parse("2026-12-13T15:00:00Z"));
		assertThat(week.endsAt()).isEqualTo(Instant.parse("2026-12-20T15:00:00Z"));
	}

	@Test
	@DisplayName("S24: 월요일이 아닌 날로는 주를 만들 수 없다")
	void startsOnMonday() {
		assertThatThrownBy(() -> new OpsWeek(MONDAY.plusDays(1))).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("S24: 기본 주는 끝난 마지막 주다. 일요일 24시(서울)가 되면 바로 넘어간다")
	void lastCompleted() {
		assertThat(OpsWeek.lastCompletedAt(Instant.parse("2026-12-20T14:59:59Z"))).isEqualTo(new OpsWeek(MONDAY.minusWeeks(1)));
		assertThat(OpsWeek.lastCompletedAt(Instant.parse("2026-12-20T15:00:00Z"))).isEqualTo(new OpsWeek(MONDAY));
	}

	@Test
	@DisplayName("S24: 운영 지표의 하루는 서울 날짜다")
	void dayInSeoul() {
		assertThat(OpsWeek.dayOf(Instant.parse("2026-12-20T14:59:59Z"))).isEqualTo(LocalDate.of(2026, 12, 20));
		assertThat(OpsWeek.dayOf(Instant.parse("2026-12-20T15:00:00Z"))).isEqualTo(LocalDate.of(2026, 12, 21));
	}

}
