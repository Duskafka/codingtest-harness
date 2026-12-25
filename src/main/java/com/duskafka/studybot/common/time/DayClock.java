package com.duskafka.studybot.common.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * 스터디 일의 시각을 그날 00:00부터 센 시각으로 쓴다: 다음 날 00:00은 {@code 24:00}, 다음 날 02:00은 {@code 26:00} (product.md 2.6 마감 표기,
 * S14). 화면의 {@code formatDayClock}과 같은 모양이다. 공유 카드·채널 게시(S14)와 디스코드 명령의 답(S30)이 함께 쓴다.
 */
public final class DayClock {

	private DayClock() {
	}

	/**
	 * @param instant 쓸 시각 (예: 마감)
	 * @param studyDay 기준이 되는 스터디 일
	 * @param zoneId 스터디 시간대
	 */
	public static String format(Instant instant, LocalDate studyDay, ZoneId zoneId) {
		LocalDateTime local = instant.atZone(zoneId).toLocalDateTime();
		long days = ChronoUnit.DAYS.between(studyDay, local.toLocalDate());
		long hours = days * 24 + local.getHour();
		return String.format("%02d:%02d", hours, local.getMinute());
	}

}
