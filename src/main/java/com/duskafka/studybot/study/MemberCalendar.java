package com.duskafka.studybot.study;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 한 멤버의 한 달을 스터디 일로 늘어놓은 것 ({@link MemberCalendars}, S26). 판정 결과는 progress가 붙인다.
 *
 * @param month 고른 달
 * @param firstMonth 고를 수 있는 첫 달 (스터디를 만든 달)
 * @param today 지금 시각이 속한 스터디 일
 * @param days 그 달 1일부터 말일까지. 이번 달이면 오늘까지
 */
public record MemberCalendar(YearMonth month, YearMonth firstMonth, LocalDate today, List<Day> days) {

	public MemberCalendar {
		days = List.copyOf(days);
	}

	/**
	 * 스터디 일 하루.
	 *
	 * @param studyDay 스터디 일
	 * @param notJudgedReason 판정하지 않는 까닭. 판정하는 날이면 {@code null}
	 */
	public record Day(LocalDate studyDay, @Nullable NotJudgedReason notJudgedReason) {
	}

}
