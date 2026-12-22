package com.duskafka.studybot.ledger.settlement;

import com.duskafka.studybot.ledger.service.MemberTotals;
import com.duskafka.studybot.ledger.service.SeasonBalance;
import com.duskafka.studybot.study.PenaltyType;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.function.ToLongFunction;
import org.jspecify.annotations.Nullable;

/**
 * 정산 스냅샷의 JSON 모양 ({@code settlements.snapshot}, S21 PR 판단 기록 '꼭 봐 주세요'). 만든 시점의 누적 잔액과, 앞 주간 정산 뒤에 바뀐 금액이다
 * (사람이 정함 2026-12-22 S21 세션 "누적 잔액 + 지난 정산 뒤 변동"). 그래서 늘 '앞 정산의 잔액 + 변동 = 이번 잔액'이다.
 *
 * <p>사용자 ID만 넣고 이름은 넣지 않는다. 보여 줄 때 이름을 찾아, 계정을 삭제하면 지난 정산에서도 익명이 된다 (5.16, 9.8).
 *
 * @param version JSON 모양의 번호. 모양을 바꾸면 올린다
 * @param previousPeriodStart 변동을 셀 때 견준 앞 주간 정산의 시작일. 첫 주간 정산과 기수 정산은 {@code null}이다
 * @param seasonSeq 기수 정산이면 기수 번호, 주간 정산이면 {@code null}
 * @param members 지금 멤버와, 나갔지만 원장 줄이 있는 사람 (R14). 원장 화면과 같은 순서다
 */
record SettlementSnapshot(int version, @Nullable LocalDate previousPeriodStart, @Nullable Integer seasonSeq,
		List<Member> members) {

	static final int VERSION = 1;

	SettlementSnapshot {
		members = List.copyOf(members);
	}

	/**
	 * 한 사람.
	 *
	 * @param userId 사용자 ID
	 * @param amountOwed 낼 돈 (R12). 음수면 더 낸 것이다. 시작한 벌금 방식 기수가 없으면 {@code null}
	 * @param amountRefundable 돌려받을 돈 (R12). 음수면 모자란 것이다. 시작한 보증금 방식 기수가 없으면 {@code null}
	 * @param change 앞 주간 정산 뒤의 변동. 첫 정산이면 처음부터의 합이고, 기수 정산이면 {@code null}이다
	 * @param seasons 원장 줄이 있는 기수마다의 합
	 */
	record Member(long userId, @Nullable Long amountOwed, @Nullable Long amountRefundable, @Nullable Change change,
			List<Season> seasons) {

		Member {
			seasons = List.copyOf(seasons);
		}

	}

	/** 앞 주간 정산 뒤에 늘어난 금액. 줄었으면 음수다. {@code owed}·{@code refundable}은 잔액이 {@code null}이면 {@code null}이다. */
	record Change(@Nullable Long owed, @Nullable Long refundable, long charged, long reversed, long paid, long deposited,
			long refunded) {

		static Change between(@Nullable Member previous, Member current) {
			return new Change(changed(current.amountOwed(), previous == null ? null : previous.amountOwed()),
					changed(current.amountRefundable(), previous == null ? null : previous.amountRefundable()),
					changed(previous, current, Season::charged), changed(previous, current, Season::reversed),
					changed(previous, current, Season::paid), changed(previous, current, Season::deposited),
					changed(previous, current, Season::refunded));
		}

		private static @Nullable Long changed(@Nullable Long current, @Nullable Long previous) {
			return current == null ? null : current - (previous == null ? 0 : previous);
		}

		private static long changed(@Nullable Member previous, Member current, ToLongFunction<Season> amount) {
			return sum(current, amount) - (previous == null ? 0 : sum(previous, amount));
		}

		private static long sum(Member member, ToLongFunction<Season> amount) {
			return member.seasons().stream().mapToLong(amount).sum();
		}

	}

	/** 한 기수의 원장 합과 그 기수의 벌금 방식으로 센 잔액 ({@link SeasonBalance}). */
	record Season(long seasonId, int seq, PenaltyType penaltyType, long charged, long reversed, long paid, long deposited,
			long refunded, @Nullable Long balance) {

		Season {
			Objects.requireNonNull(penaltyType, "penaltyType");
		}

		static Season of(int seq, SeasonBalance balance) {
			return new Season(balance.seasonId(), seq, balance.penaltyType(), balance.charged(), balance.reversed(),
					balance.paid(), balance.deposited(), balance.refunded(), balance.balance());
		}

	}

}
