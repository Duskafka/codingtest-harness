package com.duskafka.studybot.ledger.settlement;

import com.duskafka.studybot.ledger.SettlementPeriod;
import com.duskafka.studybot.ledger.persistence.SettlementStore;
import com.duskafka.studybot.ledger.persistence.SettlementStore.StoredSettlement;
import com.duskafka.studybot.study.PenaltyType;
import com.duskafka.studybot.study.SeasonPenalty;
import com.duskafka.studybot.study.SeasonSettled;
import com.duskafka.studybot.study.StudyPenalties;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기수의 정산이 확정되면 그 기수의 스냅샷을 남긴다 (S21 만들 것 1, R13, 5.13). 확정한 트랜잭션 안에서 받는다 ({@link SeasonSettled}). 벌금 방식이
 * '없음'인 기수는 정산할 것이 없어 남기지 않는다 (사람이 정함 2026-12-22 S21 세션 "벌금 기수가 있었으면 만듦"). S21을 배포하기 전에 이미 확정된 기수는
 * 이벤트가 없어서 스냅샷도 없다 (사람이 정함 2026-12-22 "만들지 않음").
 */
@Component
@RequiredArgsConstructor
class SeasonSettlementRecorder {

	private final StudyPenalties studyPenalties;

	private final SettlementStore settlements;

	private final SettlementSnapshots snapshots;

	private final Clock clock;

	@EventListener
	@Transactional(propagation = Propagation.MANDATORY)
	public void on(SeasonSettled event) {
		SeasonPenalty season = this.studyPenalties.seasonsOf(event.studyId())
			.stream()
			.filter(candidate -> candidate.seasonId() == event.seasonId())
			.findFirst()
			.orElseThrow(() -> new IllegalStateException("확정된 기수가 없어요: " + event.seasonId()));
		if (season.penaltyType() == PenaltyType.NONE) {
			return;
		}
		SettlementSnapshot snapshot = this.snapshots.season(event.studyId(), season);
		this.settlements.insertIfAbsent(event.studyId(), new StoredSettlement(SettlementPeriod.SEASON, season.startDay(),
				season.endDay(), this.snapshots.write(snapshot), this.clock.instant()));
	}

}
