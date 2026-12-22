package com.duskafka.studybot.ledger;

/**
 * 실패로 판정된 멤버 일 하나의 벌금 ({@link PenaltyLedger#charge}, R10).
 *
 * @param studyId 스터디 ID
 * @param seasonId 그날을 담은 기수 행 ({@code seasons.id})
 * @param userId 실패한 사용자
 * @param memberDayId 멤버 일 행 ID. 같은 멤버 일의 CHARGE를 두 번 넣지 않는 키가 된다
 * @param amount 그날 규칙의 벌금액(원). 0원 규칙이면 0이다
 */
public record JudgmentCharge(long studyId, long seasonId, long userId, long memberDayId, int amount) {

	public JudgmentCharge {
		if (amount < 0) {
			throw new IllegalArgumentException("벌금은 음수일 수 없어요: " + amount);
		}
	}

}
