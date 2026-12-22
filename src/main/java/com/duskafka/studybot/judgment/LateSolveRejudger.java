package com.duskafka.studybot.judgment;

import com.duskafka.studybot.ledger.PenaltyLedger;
import com.duskafka.studybot.progress.JudgedDayState;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.LateSolveDay;
import com.duskafka.studybot.progress.LateSolveRejudgment;
import com.duskafka.studybot.progress.MemberDayJudgments;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 늦게 처리한 풀이를 넣은 날을 다시 판정해 결과가 바뀌면 고친다 (R4 '늦게 처리된 풀이', R9, 사람이 정함 2026-12-17·18 PR #100, S18).
 * progress의 배정이 같은 트랜잭션에서 부른다 (결정 제안서 015).
 *
 * <ul>
 * <li>규칙은 판정 배치와 같은 {@link JudgmentRule}이다. 면제권을 쓴 날이 목표를 채우면 성공이 되고 면제권이 돌아온다. 남은 면제권은 성공으로
 * 판정된 날을 세지 않으니 결과만 고치면 된다 (R8). 쉬는 날은 풀어도 {@code EXEMPT_REST} 그대로다.</li>
 * <li>판정 시각은 그대로 두고 결과를 정한 곳을 {@code LATE_SOLVE}로 남긴다 (사람이 정함, 2026-12-18 S18 세션).</li>
 * <li>이미 성공인 날은 그대로 둔다. 풀이는 센 수를 늘리기만 해서 성공을 되돌릴 일이 없고, 이의로 성공이 된 날(S22)은 센 수가 목표보다 적을 수
 * 있어서 다시 세면 방장의 결정을 뒤집게 된다.</li>
 * <li>정정을 알리지 않는다 (사람이 정함, 2026-12-18 S18 세션 "S18에서는 알리지 않음").</li>
 * <li>실패가 성공이 되면 그날의 CHARGE를 같은 금액의 REVERSAL로 되돌린다. 같은 트랜잭션이라 판정과 원장이 어긋나지 않는다. 되돌릴 CHARGE가
 * 없으면(벌금 방식 없음, 면제였던 날) 원장은 그대로다 (R10, S20 만들 것 10).</li>
 * <li>정정은 커밋된 뒤 지표 {@code studybot.judgment.corrected{source,from,to}}로 센다 ({@link JudgmentCorrector}).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
class LateSolveRejudger implements LateSolveRejudgment {

	private final MemberDayJudgments memberDays;

	private final PenaltyLedger ledger;

	private final JudgmentCorrector corrector;

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void rejudge(LateSolveDay day) {
		JudgedDayState state = this.memberDays.lockJudged(day.memberDayId());
		if (state.result() == JudgmentResult.SUCCESS) {
			return;
		}
		JudgmentResult corrected = JudgmentRule.decide(day.restDay(), state.solvedCount(), day.dailyGoal(),
				state.exemptionUsed());
		if (corrected == state.result()) {
			return;
		}
		this.corrector.correct(day.memberDayId(), state.result(), corrected, MemberDayJudgments.LATE_SOLVE_SOURCE);
		if (state.result() == JudgmentResult.FAIL && corrected == JudgmentResult.SUCCESS) {
			this.ledger.reverseForLateSolve(day.memberDayId());
		}
	}

}
