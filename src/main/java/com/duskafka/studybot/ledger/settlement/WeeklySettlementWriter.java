package com.duskafka.studybot.ledger.settlement;

import com.duskafka.studybot.ledger.SettlementPeriod;
import com.duskafka.studybot.ledger.WeeklySettled;
import com.duskafka.studybot.ledger.persistence.SettlementStore;
import com.duskafka.studybot.ledger.persistence.SettlementStore.StoredSettlement;
import com.duskafka.studybot.study.PenaltyType;
import com.duskafka.studybot.study.SeasonPenalty;
import com.duskafka.studybot.study.SettlementWeeks;
import com.duskafka.studybot.study.SettlementWeeks.DueWeek;
import com.duskafka.studybot.study.StudyPenalties;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 스터디 하나의 주간 정산을 한 트랜잭션으로 남긴다 (S21 만들 것 1). 스냅샷과 알림 행({@link WeeklySettled}를 받는 쪽)이 함께 커밋되거나 함께
 * 롤백된다.
 */
@Component
@RequiredArgsConstructor
class WeeklySettlementWriter {

	private final SettlementWeeks settlementWeeks;

	private final StudyPenalties studyPenalties;

	private final SettlementStore settlements;

	private final SettlementSnapshots snapshots;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	/**
	 * 만들 주가 있고 아직 없으면 남긴다. 스터디 행을 잠그고 하니 겹친 실행은 앞 실행이 끝난 뒤에 보고 그만둔다. UNIQUE가 마지막으로 막는다.
	 *
	 * @return 새로 남겼는지
	 */
	@Transactional
	public boolean settle(long studyId) {
		Optional<DueWeek> found = this.settlementWeeks.lockDue(studyId);
		if (found.isEmpty()) {
			return false;
		}
		DueWeek due = found.get();
		LocalDate start = due.week().startDay();
		LocalDate end = due.week().endDay();
		Optional<StoredSettlement> previous = this.settlements.latest(studyId, SettlementPeriod.WEEK);
		if (previous.isPresent() && !previous.get().periodStart().isBefore(start)) {
			return false;
		}
		List<SeasonPenalty> seasons = this.studyPenalties.seasonsOf(studyId);
		if (!hasPenaltyBy(end, seasons)) {
			return false;
		}
		SettlementSnapshot snapshot = this.snapshots.weekly(studyId, seasons, previous.orElse(null));
		boolean inserted = this.settlements.insertIfAbsent(studyId, new StoredSettlement(SettlementPeriod.WEEK, start, end,
				this.snapshots.write(snapshot), this.clock.instant()));
		if (inserted) {
			this.events.publishEvent(new WeeklySettled(studyId, due.studyName(), due.mode(), due.ownerUserId(), start, end,
					due.week().nextSettleAt()));
		}
		return inserted;
	}

	/**
	 * 그 주까지 시작한 기수 가운데 벌금이나 보증금 방식이 있는지 (사람이 정함 2026-12-22 S21 세션 "벌금 기수가 있었으면 만듦"). 그 주 뒤에 시작한 기수는
	 * 보지 않는다. 보면 벌금 기수가 시작된 날에 지난주 정산이 뒤늦게 생긴다.
	 */
	private static boolean hasPenaltyBy(LocalDate end, List<SeasonPenalty> seasons) {
		return seasons.stream()
			.anyMatch(season -> season.started() && !season.startDay().isAfter(end)
					&& season.penaltyType() != PenaltyType.NONE);
	}

}
