package com.duskafka.studybot.ledger.settlement;

import com.duskafka.studybot.ledger.persistence.LedgerEntryRepository;
import com.duskafka.studybot.ledger.persistence.LedgerEntryRepository.EntrySum;
import com.duskafka.studybot.ledger.persistence.SettlementStore.StoredSettlement;
import com.duskafka.studybot.ledger.service.MemberTotals;
import com.duskafka.studybot.ledger.settlement.SettlementSnapshot.Change;
import com.duskafka.studybot.ledger.settlement.SettlementSnapshot.Member;
import com.duskafka.studybot.ledger.settlement.SettlementSnapshot.Season;
import com.duskafka.studybot.study.SeasonPenalty;
import com.duskafka.studybot.study.StudyAccess;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 지금의 원장으로 정산 스냅샷을 계산하고 JSON으로 바꾼다 (S21 만들 것 1). 잔액은 원장 화면과 같은 계산이다 ({@link MemberTotals}, R12). 원장은 한
 * 문장으로 더해서, 계산하는 동안 들어온 줄은 통째로 들어가거나 통째로 다음 정산으로 간다.
 */
@Component
@RequiredArgsConstructor
class SettlementSnapshots {

	private final LedgerEntryRepository entries;

	private final StudyAccess studyAccess;

	private final JsonMapper jsonMapper;

	/**
	 * 주간 정산: 시작한 모든 기수의 누적 잔액과 앞 주간 정산 뒤의 변동.
	 *
	 * @param previous 앞 주간 정산. 첫 정산이면 {@code null}이고 변동은 처음부터의 합이다
	 */
	SettlementSnapshot weekly(long studyId, List<SeasonPenalty> seasons, @Nullable StoredSettlement previous) {
		Map<Long, Member> before = previous == null ? Map.of()
				: read(previous.snapshot()).members().stream().collect(Collectors.toMap(Member::userId, Function.identity()));
		List<Member> members = members(studyId, seasons).stream()
			.map(member -> new Member(member.userId(), member.amountOwed(), member.amountRefundable(),
					Change.between(before.get(member.userId()), member), member.seasons()))
			.toList();
		return new SettlementSnapshot(SettlementSnapshot.VERSION, previous == null ? null : previous.periodStart(), null,
				members);
	}

	/** 기수 정산: 그 기수의 원장만 더한다. */
	SettlementSnapshot season(long studyId, SeasonPenalty season) {
		return new SettlementSnapshot(SettlementSnapshot.VERSION, null, season.seq(), members(studyId, List.of(season)));
	}

	String write(SettlementSnapshot snapshot) {
		return this.jsonMapper.writeValueAsString(snapshot);
	}

	SettlementSnapshot read(String json) {
		return this.jsonMapper.readValue(json, SettlementSnapshot.class);
	}

	/** 지금 멤버와, 나갔지만 이 기수들에 원장 줄이 있는 사람. 변동은 비워 둔다. */
	private List<Member> members(long studyId, List<SeasonPenalty> seasons) {
		Map<Long, Integer> seqs = seasons.stream().collect(Collectors.toMap(SeasonPenalty::seasonId, SeasonPenalty::seq));
		Map<Long, List<EntrySum>> sums = this.entries.sumByUserSeasonAndType(studyId)
			.stream()
			.filter(sum -> seqs.containsKey(sum.getSeasonId()))
			.collect(Collectors.groupingBy(EntrySum::getUserId));
		return this.studyAccess.membersEver(studyId)
			.stream()
			.filter(member -> member.active() || sums.containsKey(member.userId()))
			.map(member -> {
				MemberTotals totals = MemberTotals.of(seasons, sums.getOrDefault(member.userId(), List.of()));
				return new Member(member.userId(), totals.amountOwed(), totals.amountRefundable(), null,
						totals.seasons()
							.stream()
							.map(season -> Season.of(seqs.get(season.seasonId()), season))
							.toList());
			})
			.toList();
	}

}
