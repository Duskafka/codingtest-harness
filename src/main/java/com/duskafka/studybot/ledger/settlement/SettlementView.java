package com.duskafka.studybot.ledger.settlement;

import com.duskafka.studybot.ledger.SettlementPeriod;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 보여 줄 정산 하나 (S21 정산 조회). 금액은 저장한 스냅샷 그대로이고, 이름과 지금 멤버인지는 보는 시점의 값이다.
 *
 * @param period 기간의 종류
 * @param periodStart 첫 스터디 일
 * @param periodEnd 마지막 스터디 일 (포함)
 * @param createdAt 만든 시각
 * @param previousPeriodStart 변동을 셀 때 견준 앞 주간 정산의 시작일. 첫 주간 정산과 기수 정산은 {@code null}
 * @param seasonSeq 기수 정산이면 기수 번호, 주간 정산이면 {@code null}
 * @param members 멤버마다의 금액
 */
public record SettlementView(SettlementPeriod period, LocalDate periodStart, LocalDate periodEnd, Instant createdAt,
		@Nullable LocalDate previousPeriodStart, @Nullable Integer seasonSeq, List<MemberAmount> members) {

	public SettlementView {
		Objects.requireNonNull(period, "period");
		Objects.requireNonNull(periodStart, "periodStart");
		Objects.requireNonNull(periodEnd, "periodEnd");
		Objects.requireNonNull(createdAt, "createdAt");
		members = List.copyOf(members);
	}

	/**
	 * 한 사람의 정산.
	 *
	 * @param userId 사용자 ID
	 * @param login GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
	 * @param active 지금 멤버인지
	 * @param deleted 계정을 삭제했는지
	 * @param amountOwed 낼 돈. 음수면 더 낸 것이다. 벌금 방식 기수가 없었으면 {@code null}
	 * @param amountRefundable 돌려받을 돈. 음수면 모자란 것이다. 보증금 방식 기수가 없었으면 {@code null}
	 * @param change 앞 주간 정산 뒤의 변동. 기수 정산이면 {@code null}
	 */
	public record MemberAmount(long userId, String login, boolean active, boolean deleted, @Nullable Long amountOwed,
			@Nullable Long amountRefundable, @Nullable AmountChange change) {

		public MemberAmount {
			Objects.requireNonNull(login, "login");
		}

	}

	/** 앞 주간 정산 뒤에 늘어난 금액. 줄었으면 음수다. */
	public record AmountChange(@Nullable Long owed, @Nullable Long refundable, long charged, long reversed, long paid,
			long deposited, long refunded) {

	}

}
