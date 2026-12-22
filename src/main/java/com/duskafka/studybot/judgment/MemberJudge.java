package com.duskafka.studybot.judgment;

import com.duskafka.studybot.ledger.JudgmentCharge;
import com.duskafka.studybot.ledger.PenaltyLedger;
import com.duskafka.studybot.progress.JudgingState;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.MemberDayJudgments;
import com.duskafka.studybot.study.JudgingDay;
import com.duskafka.studybot.study.PenaltyType;
import java.time.Clock;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 멤버 한 사람의 하루를 판정한다 (S12 만들 것 4, 5.10). 멤버마다 트랜잭션을 나눠서 한 멤버의 오류가 다른 멤버의 판정을 막지 않는다.
 *
 * <p>트랜잭션 안에서 {@code FOR UPDATE}로는 멤버 일 행 하나만 잠근다 (결정 제안서 007). 원장 줄의 외래 키 확인이 그 뒤에 사용자·스터디·기수 행을
 * {@code FOR KEY SHARE}로 잡지만 교착하지 않는다 (결정 제안서 016 '잠금'). 문장은 셋이다: 행 만들기, 잠그기, 저장 (사람이 정함, 2026-11-27 "조회만
 * 일정, 멤버별 잠금"). 실패이고 벌금 방식이 있으면 원장에 CHARGE를 넣는 문장이 하나 더 있다. 판정과 같은 트랜잭션이라 둘이 어긋나지 않는다
 * (R10, S20 만들 것 2).
 */
@Component
@RequiredArgsConstructor
class MemberJudge {

	private final MemberDayJudgments memberDays;

	private final PenaltyLedger ledger;

	private final Clock clock;

	/**
	 * @return 이번에 남긴 결과. 이미 결과가 있어 건너뛰었으면 빈 값 (다시 돌려도 안전, 5.10 '주의할 것')
	 */
	@Transactional
	public Optional<JudgmentResult> judge(JudgingDay day, long userId) {
		JudgingState state = this.memberDays.lock(day.studyId(), userId, day.studyDay(), day.seasonId());
		if (state.judged()) {
			return Optional.empty();
		}
		JudgmentResult result = JudgmentRule.decide(day.restDay(), state.solvedCount(), day.dailyGoal(),
				state.exemptionUsed());
		if (!this.memberDays.record(state.memberDayId(), result, day.ruleId(), day.seasonId(), this.clock.instant())) {
			throw new IllegalStateException("잠근 멤버 일에 판정 결과를 남기지 못했어요: " + state.memberDayId());
		}
		if (result == JudgmentResult.FAIL && day.penaltyType() != PenaltyType.NONE) {
			charge(day, userId, state.memberDayId());
		}
		return Optional.of(result);
	}

	private void charge(JudgingDay day, long userId, long memberDayId) {
		Long seasonId = day.seasonId();
		if (seasonId == null) {
			throw new IllegalStateException("기수 밖인 날은 판정하지 않아요 (R9): " + memberDayId);
		}
		this.ledger.charge(new JudgmentCharge(day.studyId(), seasonId, userId, memberDayId, day.fineAmount()));
	}

}
