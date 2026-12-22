package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.ledger.LedgerEntryType;
import com.duskafka.studybot.study.PenaltyType;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 한 사람의 한 기수 원장 합과 잔액 (R12, 5.11). 저장하지 않고 조회할 때마다 원장 줄에서 계산한다. 그래서 잔액은 늘 원장의 합이다
 * (architecture.md 6장 ③, 결정 제안서 016).
 *
 * @param seasonId 기수 행 ID
 * @param penaltyType 그 기수의 벌금 방식
 * @param charged CHARGE의 합
 * @param reversed REVERSAL의 합
 * @param paid PAYMENT의 합
 * @param deposited DEPOSIT의 합
 * @param refunded REFUND의 합
 */
public record SeasonBalance(long seasonId, PenaltyType penaltyType, long charged, long reversed, long paid,
		long deposited, long refunded) {

	public SeasonBalance {
		Objects.requireNonNull(penaltyType, "penaltyType");
	}

	/** @param sums 종류마다의 합. 없는 종류는 0이다 */
	public static SeasonBalance of(long seasonId, PenaltyType penaltyType, Map<LedgerEntryType, Long> sums) {
		return new SeasonBalance(seasonId, penaltyType, sums.getOrDefault(LedgerEntryType.CHARGE, 0L),
				sums.getOrDefault(LedgerEntryType.REVERSAL, 0L), sums.getOrDefault(LedgerEntryType.PAYMENT, 0L),
				sums.getOrDefault(LedgerEntryType.DEPOSIT, 0L), sums.getOrDefault(LedgerEntryType.REFUND, 0L));
	}

	/**
	 * R12 잔액. 벌금 방식은 낼 돈 = CHARGE − REVERSAL − PAYMENT, 보증금 방식은 돌려받을 돈 = DEPOSIT − (CHARGE − REVERSAL) − REFUND다.
	 * 초과 납부처럼 음수가 되어도 그대로 준다 (5.11 '주의할 것'). 벌금 방식이 없는 기수면 {@code null}이다.
	 */
	public @Nullable Long balance() {
		return switch (this.penaltyType) {
			case FINE -> this.charged - this.reversed - this.paid;
			case DEPOSIT_REFUND -> this.deposited - (this.charged - this.reversed) - this.refunded;
			case NONE -> null;
		};
	}

}
