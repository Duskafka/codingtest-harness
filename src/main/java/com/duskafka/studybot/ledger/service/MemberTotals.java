package com.duskafka.studybot.ledger.service;

import com.duskafka.studybot.ledger.LedgerEntryType;
import com.duskafka.studybot.ledger.persistence.LedgerEntryRepository.EntrySum;
import com.duskafka.studybot.study.PenaltyType;
import com.duskafka.studybot.study.SeasonPenalty;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * 한 사람의 원장 합 (R12). 원장 화면({@link LedgerQueryService})과 정산 스냅샷(S21)이 같은 계산을 쓴다. 낼 돈과 돌려받을 돈은 방향이 달라 따로
 * 합한다 (사람이 정함, 2026-12-21 S20 세션 "방장이 기수를 고름").
 *
 * @param amountOwed 벌금 방식 기수들의 낼 돈의 합. 음수면 더 낸 것이다. 시작한 벌금 방식 기수가 없으면 {@code null}
 * @param amountRefundable 보증금 방식 기수들의 돌려받을 돈의 합. 음수면 그만큼 모자란 것이다. 시작한 보증금 방식 기수가 없으면 {@code null}
 * @param seasons 원장 줄이 있는 기수마다의 합, 기수 번호 순서
 */
public record MemberTotals(@Nullable Long amountOwed, @Nullable Long amountRefundable, List<SeasonBalance> seasons) {

	public MemberTotals {
		seasons = List.copyOf(seasons);
	}

	/**
	 * @param seasons 합할 기수와 벌금 방식, 번호 순서. 여기 없는 기수의 줄은 빠진다
	 * @param sums 한 사람의 기수·종류마다의 합
	 */
	public static MemberTotals of(List<SeasonPenalty> seasons, Collection<EntrySum> sums) {
		Map<Long, Map<LedgerEntryType, Long>> bySeason = sums.stream()
			.collect(Collectors.groupingBy(EntrySum::getSeasonId,
					Collectors.toMap(EntrySum::getEntryType, EntrySum::getTotal)));
		List<SeasonBalance> balances = seasons.stream()
			.filter(season -> bySeason.containsKey(season.seasonId()))
			.map(season -> SeasonBalance.of(season.seasonId(), season.penaltyType(), bySeason.get(season.seasonId())))
			.toList();
		return new MemberTotals(total(PenaltyType.FINE, seasons, balances),
				total(PenaltyType.DEPOSIT_REFUND, seasons, balances), balances);
	}

	private static @Nullable Long total(PenaltyType type, List<SeasonPenalty> seasons, List<SeasonBalance> balances) {
		if (seasons.stream().noneMatch(season -> season.started() && season.penaltyType() == type)) {
			return null;
		}
		return balances.stream()
			.filter(season -> season.penaltyType() == type)
			.map(SeasonBalance::balance)
			.filter(Objects::nonNull)
			.mapToLong(Long::longValue)
			.sum();
	}

}
