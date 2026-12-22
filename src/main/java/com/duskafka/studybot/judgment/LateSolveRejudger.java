package com.duskafka.studybot.judgment;

import com.duskafka.studybot.ledger.PenaltyLedger;
import com.duskafka.studybot.progress.JudgedDayState;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.LateSolveDay;
import com.duskafka.studybot.progress.LateSolveRejudgment;
import com.duskafka.studybot.progress.MemberDayJudgments;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 늦게 처리한 풀이를 넣은 날을 다시 판정해 결과가 바뀌면 고친다 (R4 '늦게 처리된 풀이', R9, 사람이 정함 2026-12-17·18 PR #100, S18).
 * progress의 배정이 같은 트랜잭션에서 부른다 (결정 제안서 015).
 *
 * <ul>
 * <li>규칙은 판정 배치와 같은 {@link JudgmentRule}이다. 면제권을 쓴 날이 목표를 채우면 성공이 되고 면제권이 돌아온다. 남은 면제권은 성공으로
 * 판정된 날을 세지 않으니 결과만 고치면 된다 (R8). 쉬는 날은 풀어도 {@code EXEMPT_REST} 그대로다.</li>
 * <li>판정 시각은 그대로 두고 결과를 정한 곳을 {@code LATE_SOLVE}로 남긴다 (사람이 정함, 2026-12-18 S18 세션).</li>
 * <li>정정을 알리지 않는다 (사람이 정함, 2026-12-18 S18 세션 "S18에서는 알리지 않음").</li>
 * <li>실패가 성공이 되면 그날의 CHARGE를 같은 금액의 REVERSAL로 되돌린다. 같은 트랜잭션이라 판정과 원장이 어긋나지 않는다. 되돌릴 CHARGE가
 * 없으면(벌금 방식 없음, 면제였던 날) 원장은 그대로다 (R10, S20 만들 것 10).</li>
 * <li>정정은 커밋된 뒤 지표 {@code studybot.judgment.corrected{source,from,to}}로 센다 (10.1 판정 정정률).</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
class LateSolveRejudger implements LateSolveRejudgment {

	/** 판정 정정 지표 이름. 이의 정정(P2)도 출처만 달리해 같은 지표로 센다. */
	static final String CORRECTED_METRIC = "studybot.judgment.corrected";

	private final MemberDayJudgments memberDays;

	private final PenaltyLedger ledger;

	private final MeterRegistry meterRegistry;

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void rejudge(LateSolveDay day) {
		JudgedDayState state = this.memberDays.lockJudged(day.memberDayId());
		JudgmentResult corrected = JudgmentRule.decide(day.restDay(), state.solvedCount(), day.dailyGoal(),
				state.exemptionUsed());
		if (corrected == state.result()) {
			return;
		}
		if (!this.memberDays.correct(day.memberDayId(), state.result(), corrected,
				MemberDayJudgments.LATE_SOLVE_SOURCE)) {
			throw new IllegalStateException("잠근 멤버 일의 판정 결과를 고치지 못했어요: " + day.memberDayId());
		}
		JudgmentResult from = state.result();
		if (from == JudgmentResult.FAIL && corrected == JudgmentResult.SUCCESS) {
			this.ledger.reverseForLateSolve(day.memberDayId());
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				countCorrection(from, corrected);
				log.info("늦게 처리한 풀이로 판정을 고쳤어요: study={}, day={}, user={}, {} → {}", day.studyId(), day.studyDay(),
						day.userId(), from, corrected);
			}
		});
	}

	private void countCorrection(JudgmentResult from, JudgmentResult to) {
		Counter.builder(CORRECTED_METRIC)
			.description("판정을 고친 수 (출처: 늦게 처리한 풀이 LATE_SOLVE)")
			.tag("source", MemberDayJudgments.LATE_SOLVE_SOURCE)
			.tag("from", from.name())
			.tag("to", to.name())
			.register(this.meterRegistry)
			.increment();
	}

}
