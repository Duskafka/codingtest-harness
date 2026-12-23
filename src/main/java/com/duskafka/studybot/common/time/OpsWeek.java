package com.duskafka.studybot.common.time;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Objects;

/**
 * 운영 지표를 보는 한 주: 서울 날짜로 월요일부터 일요일까지 (10.3, 사람이 정함 2026-12-23 S24 세션 "한 주씩 고르기"). 스터디마다 시간대가 달라도 운영
 * 지표는 서울 날짜 하나로 나눈다. 스터디 일로 세는 지표(판정, 알림 전환율)는 그 주의 스터디 일로 센다.
 *
 * @param startDay 그 주의 월요일
 */
public record OpsWeek(LocalDate startDay) {

	/** 운영 지표와 운영 알림의 하루를 나누는 시간대. */
	public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

	public OpsWeek {
		Objects.requireNonNull(startDay, "startDay");
		if (startDay.getDayOfWeek() != DayOfWeek.MONDAY) {
			throw new IllegalArgumentException("한 주는 월요일에 시작해요: " + startDay);
		}
	}

	/** 이 시각에 이미 끝난 마지막 주. */
	public static OpsWeek lastCompletedAt(Instant now) {
		return new OpsWeek(dayOf(now).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1));
	}

	/** 이 시각의 서울 날짜. */
	public static LocalDate dayOf(Instant instant) {
		return instant.atZone(ZONE).toLocalDate();
	}

	/** 서울 날짜가 시작하는 시각. */
	public static Instant startOf(LocalDate day) {
		return day.atStartOfDay(ZONE).toInstant();
	}

	/** 그 주의 일요일. */
	public LocalDate endDay() {
		return this.startDay.plusDays(6);
	}

	/** 월요일 0시. */
	public Instant startsAt() {
		return startOf(this.startDay);
	}

	/** 다음 월요일 0시. 이 시각은 그 주에 들지 않는다. */
	public Instant endsAt() {
		return startOf(this.startDay.plusWeeks(1));
	}

}
