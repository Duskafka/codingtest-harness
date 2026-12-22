package com.duskafka.studybot.study;

import java.time.Instant;
import java.util.Objects;

/**
 * 스터디 일 하루의 시각 ({@link StudyDays#timesOf}, S22).
 *
 * @param startsAt 그날이 시작하는 시각
 * @param graceEndsAt 그날의 늦은 풀이를 받아 줄 수 있는 유예가 끝나는 시각 (R4)
 * @param nextDayEndsAt 다음 날이 끝나는 시각
 */
public record StudyDayTimes(Instant startsAt, Instant graceEndsAt, Instant nextDayEndsAt) {

	public StudyDayTimes {
		Objects.requireNonNull(startsAt, "startsAt");
		Objects.requireNonNull(graceEndsAt, "graceEndsAt");
		Objects.requireNonNull(nextDayEndsAt, "nextDayEndsAt");
	}

}
