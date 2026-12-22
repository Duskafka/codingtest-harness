package com.duskafka.studybot.study;

import java.util.Objects;

/**
 * 판정에 쓴 규칙 버전에서 다시 판정할 때 필요한 값 ({@link JudgingDays#judgedRule}, S22).
 *
 * @param dailyGoal 하루 목표
 * @param penaltyType 벌금 방식
 * @param fineAmount 실패 한 번의 금액(원)
 */
public record JudgedRule(int dailyGoal, PenaltyType penaltyType, int fineAmount) {

	public JudgedRule {
		Objects.requireNonNull(penaltyType, "penaltyType");
	}

}
