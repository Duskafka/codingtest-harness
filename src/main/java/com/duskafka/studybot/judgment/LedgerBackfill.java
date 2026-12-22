package com.duskafka.studybot.judgment;

import com.duskafka.studybot.ledger.PenaltyLedger;
import com.duskafka.studybot.progress.FailedMemberDay;
import com.duskafka.studybot.progress.MemberDayJudgments;
import com.duskafka.studybot.study.PenaltyType;
import com.duskafka.studybot.study.RulePenalty;
import com.duskafka.studybot.study.StudyPenalties;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 원장이 없던 P1 기간의 실패를 CHARGE로 옮긴다 (S20 만들 것 3, 5.11 'P1 기간의 실패는 P2 배포 때 CHARGE로 옮김', data-model '마이그레이션
 * 원칙'). 관리자가 배포한 뒤 한 번 부른다 (사람이 정함, 2026-12-21 S20 세션 "관리자 명령").
 *
 * <p>금액은 판정에 쓴 규칙 버전({@code member_days.rule_id})의 것이라 판정이 그때 남겼을 CHARGE와 같다. 키도 판정과 같은
 * {@code JUDGE:{멤버 일 ID}}라서, 여러 번 부르거나 판정 배치와 함께 돌아도 중복 기록이 없다 (T23).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LedgerBackfill {

	/** 한 번에 읽는 실패 수. 메모리와 IN 목록의 크기를 묶어 둔다. */
	private static final int CHUNK_SIZE = 500;

	private final MemberDayJudgments memberDays;

	private final StudyPenalties studyPenalties;

	private final PenaltyLedger ledger;

	private final FailureCharger failureCharger;

	/** 모든 스터디의 실패를 처음부터 훑는다. 하나가 실패해도 나머지를 계속한다. */
	public LedgerBackfillSummary run() {
		int charged = 0;
		int skipped = 0;
		int failed = 0;
		long afterId = 0;
		while (true) {
			List<FailedMemberDay> failures = this.memberDays.batchFailuresAfter(afterId, CHUNK_SIZE);
			if (failures.isEmpty()) {
				break;
			}
			afterId = failures.getLast().memberDayId();
			Set<Long> alreadyCharged = this.ledger
				.chargedMemberDays(failures.stream().map(FailedMemberDay::memberDayId).toList());
			Map<Long, RulePenalty> penalties = this.studyPenalties
				.penaltiesOf(failures.stream().map(FailedMemberDay::ruleId).collect(Collectors.toSet()));
			for (FailedMemberDay failure : failures) {
				try {
					RulePenalty penalty = penalties.get(failure.ruleId());
					if (penalty == null) {
						throw new IllegalStateException("판정에 쓴 규칙이 없어요: " + failure.ruleId());
					}
					if (penalty.penaltyType() != PenaltyType.NONE && !alreadyCharged.contains(failure.memberDayId())
							&& this.failureCharger.chargeIfStillFailed(failure, penalty.fineAmount())) {
						charged++;
					}
					else {
						skipped++;
					}
				}
				catch (RuntimeException ex) {
					log.error("실패를 원장으로 옮기다 실패했어요: memberDay={}", failure.memberDayId(), ex);
					failed++;
				}
			}
		}
		log.info("실패를 원장으로 옮겼어요: 옮김 {}개, 건너뜀 {}개, 오류 {}개", charged, skipped, failed);
		return new LedgerBackfillSummary(charged, skipped, failed);
	}

}
