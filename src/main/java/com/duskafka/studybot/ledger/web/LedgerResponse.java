package com.duskafka.studybot.ledger.web;

import com.duskafka.studybot.ledger.service.LedgerView;
import com.duskafka.studybot.ledger.service.LedgerView.MemberBalance;
import com.duskafka.studybot.ledger.service.SeasonBalance;
import com.duskafka.studybot.study.PenaltyType;
import com.duskafka.studybot.study.SeasonPenalty;
import com.duskafka.studybot.study.SeasonStatus;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.web.PagedModel;

/**
 * 스터디의 원장 (S20 원장 조회, 화면 11).
 *
 * @param studyId 스터디 ID
 * @param currentSeasonId 지금 기수. 1기 전이면 1기다
 * @param seasons 기수와 벌금 방식, 번호 순서
 * @param balances 멤버마다의 잔액. 지금 멤버와, 나갔지만 원장 줄이 있는 사람이다
 * @param formerMembers 나갔고 원장 줄이 없는 사람. 방장이 뒤늦게 받은 돈을 적을 때 고른다. 보는 사람이 방장이 아니면 비어 있다
 * @param entries 원장 줄 한 페이지, 최근 것부터
 */
record LedgerResponse(long studyId, long currentSeasonId, List<LedgerSeason> seasons, List<LedgerBalance> balances,
		List<LedgerFormerMember> formerMembers, PagedModel<LedgerEntryResponse> entries) {

	static LedgerResponse from(LedgerView view) {
		long currentSeasonId = view.seasons()
			.stream()
			.filter(SeasonPenalty::current)
			.findFirst()
			.orElseThrow()
			.seasonId();
		return new LedgerResponse(view.studyId(), currentSeasonId,
				view.seasons().stream().map(LedgerSeason::from).toList(),
				view.balances().stream().map(LedgerBalance::from).toList(),
				view.formerMembers()
					.stream()
					.map(member -> new LedgerFormerMember(member.userId(), member.login(), member.deleted()))
					.toList(),
				new PagedModel<>(view.lines().map(LedgerEntryResponse::from)));
	}

	/**
	 * 나갔고 원장 줄이 없는 사람.
	 *
	 * @param userId 사용자 ID
	 * @param login GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
	 * @param deleted 계정을 삭제했는지. 화면이 번호로 구별하고 메모에 개인정보를 적지 말라고 알린다
	 */
	record LedgerFormerMember(long userId, String login, boolean deleted) {

	}

	/**
	 * 기수와 벌금 방식.
	 *
	 * @param id 기수 ID
	 * @param seq 기수 번호
	 * @param startDay 시작일
	 * @param endDay 끝 날짜 (포함)
	 * @param status 기수 상태
	 * @param penaltyType 벌금 방식
	 * @param started 시작했는지. 시작한 기수에만 기록할 수 있다
	 */
	record LedgerSeason(long id, int seq, LocalDate startDay, LocalDate endDay, SeasonStatus status,
			PenaltyType penaltyType, boolean started) {

		static LedgerSeason from(SeasonPenalty season) {
			return new LedgerSeason(season.seasonId(), season.seq(), season.startDay(), season.endDay(),
					season.status(), season.penaltyType(), season.started());
		}

	}

	/**
	 * 한 사람의 잔액 (R12).
	 *
	 * @param userId 사용자 ID
	 * @param login GitHub 로그인 이름. 탈퇴한 사용자는 익명화한 값이다
	 * @param avatarUrl 아바타 주소. 없으면 {@code null}
	 * @param active 지금 멤버인지
	 * @param deleted 계정을 삭제했는지
	 * @param amountOwed 벌금 방식 기수들의 낼 돈(원). 음수면 더 낸 것이다. 시작한 벌금 방식 기수가 없으면 {@code null}
	 * @param amountRefundable 보증금 방식 기수들의 돌려받을 돈(원). 음수면 그만큼 모자란 것이다. 시작한 보증금 방식 기수가 없으면
	 * {@code null}
	 * @param seasons 원장 줄이 있는 기수마다의 합
	 */
	record LedgerBalance(long userId, String login, @Nullable String avatarUrl, boolean active,
			boolean deleted, @Nullable Long amountOwed, @Nullable Long amountRefundable, List<LedgerSeasonBalance> seasons) {

		static LedgerBalance from(MemberBalance balance) {
			return new LedgerBalance(balance.userId(), balance.login(), balance.avatarUrl(), balance.active(),
					balance.deleted(), balance.amountOwed(), balance.amountRefundable(),
					balance.seasons().stream().map(LedgerSeasonBalance::from).toList());
		}

	}

	/**
	 * 한 기수의 원장 합과 잔액.
	 *
	 * @param seasonId 기수 ID
	 * @param charged 벌금의 합
	 * @param reversed 되돌린 벌금의 합
	 * @param paid 납부의 합
	 * @param deposited 받은 보증금의 합
	 * @param refunded 환급의 합
	 * @param balance 그 기수의 벌금 방식에 따른 낼 돈이나 돌려받을 돈. 벌금 방식이 없으면 {@code null}
	 */
	record LedgerSeasonBalance(long seasonId, long charged, long reversed, long paid, long deposited, long refunded,
			@Nullable Long balance) {

		static LedgerSeasonBalance from(SeasonBalance season) {
			return new LedgerSeasonBalance(season.seasonId(), season.charged(), season.reversed(), season.paid(),
					season.deposited(), season.refunded(), season.balance());
		}

	}

}
