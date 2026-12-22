package com.duskafka.studybot.judgment;

import com.duskafka.studybot.ledger.JudgmentCharge;
import com.duskafka.studybot.ledger.PenaltyLedger;
import com.duskafka.studybot.progress.FailedMemberDay;
import com.duskafka.studybot.progress.MemberDayJudgments;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이미 실패로 판정된 멤버 일 하나의 CHARGE를 원장에 옮긴다 ({@link LedgerBackfill}). 멤버 일마다 트랜잭션을 나눠서 하나의 오류가 나머지를
 * 막지 않는다.
 */
@Component
@RequiredArgsConstructor
class FailureCharger {

	private final MemberDayJudgments memberDays;

	private final PenaltyLedger ledger;

	/**
	 * 멤버 일을 잠그고 아직 실패인지 다시 본 뒤 CHARGE를 넣는다. 잠그지 않으면, 읽은 뒤에 늦게 처리한 풀이가 성공으로 고친 날(되돌릴 CHARGE가
	 * 없어 REVERSAL도 없는 날)에 짝 없는 CHARGE가 남는다.
	 *
	 * @param amount 판정에 쓴 규칙의 금액
	 * @return 새로 넣었는지. 그사이 성공이 됐거나 CHARGE가 이미 있으면 거짓
	 */
	@Transactional
	public boolean chargeIfStillFailed(FailedMemberDay day, int amount) {
		return this.memberDays.lockBatchFailure(day.memberDayId()) && this.ledger
			.charge(new JudgmentCharge(day.studyId(), day.seasonId(), day.userId(), day.memberDayId(), amount));
	}

}
