package com.duskafka.studybot.study;

import java.time.LocalDate;
import java.util.Objects;

/**
 * 기수 하나와 그 기수의 벌금 방식 ({@link StudyPenalties#seasonsOf}). 벌금은 다음 기수부터 바뀌는 항목이라 한 기수 안에서는 같다 (R2).
 *
 * @param seasonId 기수 행 ID
 * @param seq 기수 번호
 * @param startDay 시작일
 * @param endDay 끝 날짜 (포함)
 * @param status 기수 상태. 판정 배치가 바꿔 실제 날짜보다 늦을 수 있다
 * @param penaltyType 벌금 방식. 아직 시작하지 않은 기수면 지금까지 정해진 규칙의 값이고, 시작 전에 바뀔 수 있다
 * @param started 시작했는지. 상태가 아니라 날짜로 본다 (5.13 '주의할 것'). 스터디를 닫아서 시작하지 않는 기수({@code CANCELLED})는 시작일이
 * 지나도 거짓이다 (S23)
 * @param current 화면에 보여 줄 지금 기수인지 (1기 전이면 1기). 하나만 참이다
 */
public record SeasonPenalty(long seasonId, int seq, LocalDate startDay, LocalDate endDay, SeasonStatus status,
		PenaltyType penaltyType, boolean started, boolean current) {

	public SeasonPenalty {
		Objects.requireNonNull(startDay, "startDay");
		Objects.requireNonNull(endDay, "endDay");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(penaltyType, "penaltyType");
	}

}
