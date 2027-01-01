package com.duskafka.studybot.common.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 시간대의 달력 날짜. 하루 기준 시각(R1)을 쓰는 스터디 일과 다르다. 스터디 일은 {@link StudyCalendar}와 {@link RuleVersionCalendar}가 맡는다.
 */
public final class CalendarDate {

	private CalendarDate() {
	}

	/** 이 시각이 속한 날짜가 시작하는 시각. 자정이 없는 날(여름 시간이 자정에 시작)은 그날의 첫 시각이다. */
	public static Instant startOf(Instant instant, ZoneId zone) {
		return LocalDate.ofInstant(instant, zone).atStartOfDay(zone).toInstant();
	}

}
