package com.duskafka.studybot.study;

import java.util.Objects;

/**
 * 규칙 버전 하나의 벌금 ({@link StudyPenalties#penaltiesOf}).
 *
 * @param penaltyType 벌금 방식
 * @param fineAmount 실패 한 번의 금액(원). 방식이 {@code NONE}이면 쓰지 않는다
 */
public record RulePenalty(PenaltyType penaltyType, int fineAmount) {

	public RulePenalty {
		Objects.requireNonNull(penaltyType, "penaltyType");
	}

}
