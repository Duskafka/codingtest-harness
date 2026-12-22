package com.duskafka.studybot.ledger;

import com.duskafka.studybot.ledger.persistence.LedgerEntry;
import com.duskafka.studybot.ledger.persistence.LedgerEntryRepository;
import java.time.Clock;
import java.util.Collection;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 판정이 원장에 줄을 남기는 곳 (S20 만들 것 2·3·10, R10, 5.11). judgment가 부른다 (judgment → ledger, architecture.md 4.2).
 *
 * <p>원장은 추가만 한다. 판정 결과와 원장이 어긋나지 않게 늘 판정을 바꾸는 트랜잭션 안에서 부르고(6장 ③), 부르는 쪽이 그 멤버 일 행을 먼저
 * 잠근다. 그래서 같은 멤버 일의 줄은 한 트랜잭션씩 차례로 쌓인다. 방장의 기록은 {@code service.LedgerEntryService}가 맡는다.
 */
@Component
@RequiredArgsConstructor
public class PenaltyLedger {

	/** 판정 CHARGE의 키 앞부분. 판정 배치·관리자 다시 판정·백필이 같은 키를 쓴다 (5.11 표). */
	static final String JUDGE_KEY_PREFIX = "JUDGE:";

	/**
	 * 늦게 처리한 풀이의 자동 정정 REVERSAL의 키 앞부분. 뒤에 되돌리는 CHARGE 줄의 ID를 붙인다. 멤버 일 ID로 하면, 이의(S22)로 다시 실패가 된
	 * 날이 또 자동 정정될 때 두 번째 REVERSAL이 막힌다 (결정 제안서 016).
	 */
	static final String LATE_SOLVE_KEY_PREFIX = "LATE_SOLVE:";

	private final LedgerEntryRepository entries;

	private final Clock clock;

	/**
	 * 실패의 벌금을 남긴다. 그 멤버 일의 판정 CHARGE가 이미 있으면 아무것도 하지 않는다 (T9, T23).
	 *
	 * @return 새로 남겼는지
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean charge(JudgmentCharge charge) {
		return insert(charge.studyId(), charge.seasonId(), charge.userId(), LedgerEntryType.CHARGE, charge.amount(),
				charge.memberDayId(), JUDGE_KEY_PREFIX + charge.memberDayId());
	}

	/**
	 * 늦게 처리한 풀이로 실패가 성공이 된 멤버 일의 CHARGE를 같은 금액으로 되돌린다 (R4, R10). 되돌릴 CHARGE가 없으면(벌금 방식이 없던 날,
	 * 아직 백필하지 않은 P1의 날, 이미 되돌린 날) 아무것도 하지 않는다.
	 *
	 * @return 되돌렸는지
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean reverseForLateSolve(long memberDayId) {
		return this.entries.findFirstByMemberDayIdOrderByIdDesc(memberDayId)
			.filter(last -> last.getEntryType() == LedgerEntryType.CHARGE)
			.map(charge -> insertReversal(charge, LATE_SOLVE_KEY_PREFIX + charge.getId()))
			.orElse(false);
	}

	/** 판정 CHARGE가 이미 있는 멤버 일. 백필이 남은 일을 고르는 데 쓴다. */
	@Transactional(readOnly = true)
	public Set<Long> chargedMemberDays(Collection<Long> memberDayIds) {
		return memberDayIds.isEmpty() ? Set.of() : Set.copyOf(this.entries.findChargedMemberDayIds(memberDayIds));
	}

	private boolean insertReversal(LedgerEntry charge, String key) {
		Long memberDayId = charge.getMemberDayId();
		if (memberDayId == null) {
			throw new IllegalStateException("CHARGE에 멤버 일이 없어요: " + charge.getId());
		}
		return insert(charge.getStudyId(), charge.getSeasonId(), charge.getUserId(), LedgerEntryType.REVERSAL,
				charge.getAmount(), memberDayId, key);
	}

	private boolean insert(long studyId, long seasonId, long userId, LedgerEntryType type, int amount, long memberDayId,
			String key) {
		return this.entries.insertIfAbsent(studyId, seasonId, userId, type.name(), amount, memberDayId, null, null,
				this.clock.instant(), key) == 1;
	}

}
