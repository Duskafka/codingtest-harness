package com.duskafka.studybot.progress;

import java.time.LocalDate;
import java.util.Objects;

/**
 * 늦게 처리한 풀이를 넣은, 풀이를 받은 뒤에 판정된 멤버 일 하나 ({@link LateSolveRejudgment}, R4 '늦게 처리된 풀이', S18). 목표와 쉬는
 * 요일은 그날의 규칙 버전이다 (판정 배치와 같다, T11).
 *
 * @param memberDayId 멤버 일 행 ID. 배정이 잠갔다
 * @param studyId 스터디 ID
 * @param userId 사용자 ID
 * @param studyDay 스터디 일
 * @param dailyGoal 그날 규칙의 하루 목표
 * @param restDay 그날 규칙의 쉬는 요일인지
 */
public record LateSolveDay(long memberDayId, long studyId, long userId, LocalDate studyDay, int dailyGoal,
		boolean restDay) {

	public LateSolveDay {
		Objects.requireNonNull(studyDay, "studyDay");
	}

}
