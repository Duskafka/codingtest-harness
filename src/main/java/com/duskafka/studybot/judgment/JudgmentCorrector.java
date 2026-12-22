package com.duskafka.studybot.judgment;

import com.duskafka.studybot.progress.JudgmentResult;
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
 * 잠근 멤버 일의 판정 결과를 고치고 센다. 늦게 처리한 풀이의 자동 정정({@link LateSolveRejudger}, S18)과 이의 정정({@link AppealJudgments},
 * S22)이 함께 쓴다. 원장은 부르는 쪽이 같은 트랜잭션에서 고친다.
 *
 * <p>정정은 커밋된 뒤 지표 {@code studybot.judgment.corrected{source,from,to}}로 센다 (10.1 판정 정정률). {@code source}는
 * {@code result_source}와 같은 값이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class JudgmentCorrector {

	/** 판정 정정 지표 이름. */
	static final String CORRECTED_METRIC = "studybot.judgment.corrected";

	private final MemberDayJudgments memberDays;

	private final MeterRegistry meterRegistry;

	/**
	 * 결과를 {@code from}에서 {@code to}로 고친다. 그 행을 이미 잠근 트랜잭션에서 부른다.
	 *
	 * @param source 고친 곳 ({@link MemberDayJudgments#LATE_SOLVE_SOURCE}, {@link MemberDayJudgments#APPEAL_SOURCE})
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void correct(long memberDayId, JudgmentResult from, JudgmentResult to, String source) {
		if (!this.memberDays.correct(memberDayId, from, to, source)) {
			throw new IllegalStateException("잠근 멤버 일의 판정 결과를 고치지 못했어요: " + memberDayId);
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				count(from, to, source);
				log.info("판정을 고쳤어요: memberDay={}, source={}, {} → {}", memberDayId, source, from, to);
			}
		});
	}

	private void count(JudgmentResult from, JudgmentResult to, String source) {
		Counter.builder(CORRECTED_METRIC)
			.description("판정을 고친 수 (출처: 늦게 처리한 풀이 LATE_SOLVE, 이의 APPEAL)")
			.tag("source", source)
			.tag("from", from.name())
			.tag("to", to.name())
			.register(this.meterRegistry)
			.increment();
	}

}
