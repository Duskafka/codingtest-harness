package com.duskafka.studybot.common.time;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Objects;

/**
 * 주간 정산이 다루는 한 주 (5.11 '월요일 09:00', 5.8 {@code WEEKLY_SETTLEMENT}, S21). 스터디 시간대의 월요일 09:00에 앞 주 월요일부터 일요일까지의
 * 스터디 일을 다룬다 (사람이 정함 2026-12-22 S21 세션 "스터디 일 월~일, 판정 끝나면"). 하루 기준 시각은 06:00까지라 월요일 09:00에는 일요일
 * 스터디 일이 늘 끝나 있다.
 *
 * @param startDay 그 주의 월요일
 * @param endDay 그 주의 일요일
 * @param settleAt 이 주의 정산을 만들기 시작하는 시각: 다음 날 월요일 09:00
 * @param nextSettleAt 다음 주의 정산을 만들기 시작하는 시각
 */
public record SettlementWeek(LocalDate startDay, LocalDate endDay, Instant settleAt, Instant nextSettleAt) {

	/** 정산을 만들기 시작하는 시각 (스터디 시간대의 월요일). */
	static final LocalTime SETTLE_TIME = LocalTime.of(9, 0);

	public SettlementWeek {
		Objects.requireNonNull(startDay, "startDay");
		Objects.requireNonNull(endDay, "endDay");
		Objects.requireNonNull(settleAt, "settleAt");
		Objects.requireNonNull(nextSettleAt, "nextSettleAt");
	}

	/** 이 시각에 정산할 가장 최근 주: 월요일 09:00이 이미 된 주 가운데 마지막 주. */
	public static SettlementWeek latestAt(Instant now, ZoneId zoneId) {
		Objects.requireNonNull(now, "now");
		LocalDate monday = now.atZone(zoneId).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		if (now.isBefore(settleTimeOn(monday, zoneId))) {
			monday = monday.minusWeeks(1);
		}
		return new SettlementWeek(monday.minusWeeks(1), monday.minusDays(1), settleTimeOn(monday, zoneId),
				settleTimeOn(monday.plusWeeks(1), zoneId));
	}

	private static Instant settleTimeOn(LocalDate monday, ZoneId zoneId) {
		return monday.atTime(SETTLE_TIME).atZone(zoneId).toInstant();
	}

}
