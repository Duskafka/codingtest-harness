package com.duskafka.studybot.judgment;

import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.ledger.JudgmentCharge;
import com.duskafka.studybot.ledger.PenaltyLedger;
import com.duskafka.studybot.progress.AppealedDay;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.progress.MemberDayJudgments;
import com.duskafka.studybot.study.JudgedRule;
import com.duskafka.studybot.study.JudgingDays;
import com.duskafka.studybot.study.PenaltyType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이의가 판정을 읽고 고치는 곳 (S22 만들 것 3·7, 5.12, pseudocode '이의 결정'). appeal이 부른다 (appeal → judgment, architecture.md 4.2).
 *
 * <ul>
 * <li>판정 결과와 원장은 부르는 쪽(이의 결정)의 한 트랜잭션에서 함께 고친다 (R10, 6장 ③).</li>
 * <li>벌금 방식이 없는 날({@code NONE})은 실패가 돼도 CHARGE를 만들지 않는다. 금액은 그날을 판정한 규칙 버전의 금액이다.</li>
 * <li>동시 결정: 부르는 쪽이 잠그기 전에 읽어 둔 {@link #versionOf version}이 잠근 뒤의 값과 다르면 그사이 배정이나 다른 정정이 끼어든
 * 것이라 409 {@value #DAY_CHANGED_CODE}로 다시 시도하게 한다 (5.12).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class AppealJudgments {

	/** 결정하는 사이 그날의 풀이나 판정이 바뀜 (409 {@code code}). 다시 누르면 된다. */
	public static final String DAY_CHANGED_CODE = "APPEAL_DAY_CHANGED";

	static final String DAY_CHANGED_DETAIL = "결정하는 사이 그날의 풀이나 판정이 바뀌었어요. 다시 확인하고 결정해 주세요.";

	private final MemberDayJudgments memberDays;

	private final JudgingDays judgingDays;

	private final JudgmentCorrector corrector;

	private final PenaltyLedger ledger;

	/** 한 사람의 그날 판정. 풀이도 면제권도 판정도 없던 날이면 빈 값이다. 잠그지 않는다. */
	@Transactional(readOnly = true)
	public Optional<AppealableDay> find(long studyId, long userId, LocalDate studyDay) {
		return this.memberDays.findForAppeal(studyId, userId, studyDay)
			.map(day -> new AppealableDay(day.memberDayId(), outcomeOf(day.result()), day.judgedAt()));
	}

	/** 멤버 일들의 스터디 일. 쿼리 한 번이다. */
	@Transactional(readOnly = true)
	public Map<Long, LocalDate> studyDaysOf(Collection<Long> memberDayIds) {
		return this.memberDays.studyDaysOf(memberDayIds);
	}

	/** 멤버 일의 지금 {@code version}. 결정하기 시작할 때, 잠그기 전에 읽는다. */
	@Transactional(readOnly = true)
	public int versionOf(long memberDayId) {
		return this.memberDays.versionOf(memberDayId);
	}

	/**
	 * 판정 정정을 인정한다: 실패를 성공으로 고치고, 그날의 CHARGE가 있으면 같은 금액으로 되돌린다 (R10). 결정하기 전에 늦게 처리한 풀이가 이미
	 * 고쳐서 실패가 아니면 아무것도 바꾸지 않는다.
	 *
	 * @param expectedVersion {@link #versionOf}로 읽어 둔 값
	 * @throws ConflictException {@value #DAY_CHANGED_CODE}
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public AppealCorrection acceptCorrection(long memberDayId, int expectedVersion, long appealId) {
		AppealedDay day = this.memberDays.lockForAppeal(memberDayId);
		requireVersion(expectedVersion, day.version());
		if (day.result() != JudgmentResult.FAIL) {
			return unchanged(day);
		}
		this.corrector.correct(memberDayId, JudgmentResult.FAIL, JudgmentResult.SUCCESS,
				MemberDayJudgments.APPEAL_SOURCE);
		this.ledger.reverseForAppeal(memberDayId, appealId);
		return new AppealCorrection(JudgedOutcome.FAIL, JudgedOutcome.SUCCESS);
	}

	/**
	 * 반대를 인정해 수동 인증을 뺀 날을 다시 판정한다. 성공이던 날이 목표에 못 미치면 R9대로 정한다: 면제권을 쓴 날이면 {@code EXEMPT_TICKET}
	 * (벌금 없음, 사람이 정함 2026-12-22 S22 세션), 아니면 {@code FAIL}과 CHARGE. 판정 전이면 아무것도 바꾸지 않는다. 나중에 판정 배치가 줄어든
	 * 수로 판정한다.
	 *
	 * @param replaced 같은 문제의 GitHub 풀이가 대신 세어져 센 수가 그대로인지. 그러면 판정도 그대로 둔다 (사람이 정함 2026-12-22 S22 세션
	 * "GitHub 풀이로 대신 셈"). 이의로 성공이 된 날은 센 수가 목표보다 적을 수 있어서, 다시 세면 푼 사람이 실패와 벌금을 받는다
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public AppealCorrection rejudgeWithoutSelfReport(long memberDayId, boolean replaced, long appealId) {
		AppealedDay day = this.memberDays.lockForAppeal(memberDayId);
		if (replaced || day.result() != JudgmentResult.SUCCESS) {
			return unchanged(day);
		}
		Long ruleId = day.ruleId();
		Long seasonId = day.seasonId();
		if (ruleId == null || seasonId == null) {
			throw new IllegalStateException("판정된 멤버 일에 규칙이나 기수가 없어요: " + memberDayId);
		}
		JudgedRule rule = this.judgingDays.judgedRule(ruleId);
		// 쉬는 날은 풀어도 EXEMPT_REST라 성공일 수 없다
		JudgmentResult corrected = JudgmentRule.decide(false, day.solvedCount(), rule.dailyGoal(), day.exemptionUsed());
		if (corrected == JudgmentResult.SUCCESS) {
			return unchanged(day);
		}
		this.corrector.correct(memberDayId, JudgmentResult.SUCCESS, corrected, MemberDayJudgments.APPEAL_SOURCE);
		if (corrected == JudgmentResult.FAIL && rule.penaltyType() != PenaltyType.NONE) {
			this.ledger.chargeForAppeal(
					new JudgmentCharge(day.studyId(), seasonId, day.userId(), memberDayId, rule.fineAmount()), appealId);
		}
		return new AppealCorrection(JudgedOutcome.SUCCESS, outcomeOf(corrected));
	}

	/**
	 * 읽어 둔 {@code version}과 잠근 뒤의 값이 같은지 본다.
	 *
	 * @throws ConflictException {@value #DAY_CHANGED_CODE}: 다름
	 */
	public static void requireVersion(int expected, int locked) {
		if (expected != locked) {
			throw new ConflictException(DAY_CHANGED_CODE, DAY_CHANGED_DETAIL);
		}
	}

	private static AppealCorrection unchanged(AppealedDay day) {
		JudgedOutcome outcome = outcomeOf(day.result());
		return new AppealCorrection(outcome, outcome);
	}

	private static @Nullable JudgedOutcome outcomeOf(@Nullable JudgmentResult result) {
		return result == null ? null : JudgedOutcome.valueOf(result.name());
	}

}
