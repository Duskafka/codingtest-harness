package com.duskafka.studybot.ledger.web;

import com.duskafka.studybot.ledger.SettlementPeriod;
import com.duskafka.studybot.ledger.settlement.SettlementView;
import com.duskafka.studybot.ledger.settlement.SettlementView.AmountChange;
import com.duskafka.studybot.ledger.settlement.SettlementView.MemberAmount;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.web.PagedModel;

/**
 * 스터디의 정산 한 페이지 (S21, 화면 11). 프론트가 쓰는 계약이라 S21 PR 판단 기록 '꼭 봐 주세요'다.
 *
 * @param studyId 스터디 ID
 * @param period 기간의 종류
 * @param settlements 정산, 최근 것부터
 */
record SettlementListResponse(long studyId, SettlementPeriod period, PagedModel<SettlementResponse> settlements) {

	static SettlementListResponse from(long studyId, SettlementPeriod period, Page<SettlementView> page) {
		return new SettlementListResponse(studyId, period, new PagedModel<>(page.map(SettlementResponse::from)));
	}

	/**
	 * 정산 하나. 만든 시점의 스냅샷이고 이후의 정정·납부는 다음 정산에 나온다 (5.11).
	 *
	 * @param periodStart 첫 스터디 일. 주간이면 월요일이다
	 * @param periodEnd 마지막 스터디 일 (포함)
	 * @param createdAt 만든 시각
	 * @param previousPeriodStart 변동을 셀 때 견준 앞 주간 정산의 시작일. 첫 주간 정산(처음부터의 합)과 기수 정산은 {@code null}
	 * @param seasonSeq 기수 정산이면 기수 번호, 주간 정산이면 {@code null}
	 * @param members 멤버마다의 금액
	 */
	record SettlementResponse(LocalDate periodStart, LocalDate periodEnd, Instant createdAt,
			@Nullable LocalDate previousPeriodStart, @Nullable Integer seasonSeq, List<SettlementMember> members) {

		static SettlementResponse from(SettlementView view) {
			return new SettlementResponse(view.periodStart(), view.periodEnd(), view.createdAt(), view.previousPeriodStart(),
					view.seasonSeq(), view.members().stream().map(SettlementMember::from).toList());
		}

	}

	/**
	 * 한 사람의 정산.
	 *
	 * @param userId 사용자 ID
	 * @param login 지금의 GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
	 * @param active 지금 멤버인지
	 * @param deleted 계정을 삭제했는지
	 * @param amountOwed 낼 돈(원). 음수면 더 낸 것이다. 벌금 방식 기수가 없었으면 {@code null}
	 * @param amountRefundable 돌려받을 돈(원). 음수면 모자란 것이다. 보증금 방식 기수가 없었으면 {@code null}
	 * @param change 앞 주간 정산 뒤의 변동. 기수 정산이면 {@code null}
	 */
	record SettlementMember(long userId, String login, boolean active, boolean deleted, @Nullable Long amountOwed,
			@Nullable Long amountRefundable, @Nullable SettlementChange change) {

		static SettlementMember from(MemberAmount member) {
			return new SettlementMember(member.userId(), member.login(), member.active(), member.deleted(),
					member.amountOwed(), member.amountRefundable(), SettlementChange.from(member.change()));
		}

	}

	/**
	 * 앞 주간 정산 뒤의 변동(원). 줄었으면 음수다. '앞 정산의 잔액 + 변동 = 이번 잔액'이다.
	 *
	 * @param owed 낼 돈의 변동. 낼 돈이 {@code null}이면 {@code null}
	 * @param refundable 돌려받을 돈의 변동. 돌려받을 돈이 {@code null}이면 {@code null}
	 * @param charged 늘어난 벌금
	 * @param reversed 되돌린 벌금
	 * @param paid 납부
	 * @param deposited 받은 보증금
	 * @param refunded 환급
	 */
	record SettlementChange(@Nullable Long owed, @Nullable Long refundable, long charged, long reversed, long paid,
			long deposited, long refunded) {

		static @Nullable SettlementChange from(@Nullable AmountChange change) {
			return change == null ? null
					: new SettlementChange(change.owed(), change.refundable(), change.charged(), change.reversed(),
							change.paid(), change.deposited(), change.refunded());
		}

	}

}
