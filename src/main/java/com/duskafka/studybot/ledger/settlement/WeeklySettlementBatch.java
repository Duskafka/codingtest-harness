package com.duskafka.studybot.ledger.settlement;

import com.duskafka.studybot.ledger.SettlementPeriod;
import com.duskafka.studybot.ledger.persistence.SettlementStore;
import com.duskafka.studybot.study.SettlementWeeks;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 주간 정산 작업 (S21 만들 것 1, 5.11 '월요일 09:00'). 스케줄은 {@link WeeklySettlementSchedule}이 건다 (5분마다, ShedLock).
 *
 * <ul>
 * <li>시간대가 스터디마다 달라서 요일에 맞춰 돌지 않고, 자주 돌면서 때가 된 스터디만 만든다 ({@link SettlementWeeks}).</li>
 * <li>스터디마다 트랜잭션 하나로 만든다 ({@link WeeklySettlementWriter}). 한 스터디의 오류는 다른 스터디를 막지 않는다 (판정 배치와 같은 방식).</li>
 * <li>두 번 돌아도 스냅샷과 알림은 하나다: 이미 있으면 건너뛰고, {@code (study_id, period_type, period_start)} UNIQUE가 막는다.</li>
 * </ul>
 *
 * <p>지표: {@code studybot.settlement.errors}(주간 정산에 실패한 스터디 수).
 */
@Slf4j
@Component
public class WeeklySettlementBatch {

	private final SettlementWeeks settlementWeeks;

	private final SettlementStore settlements;

	private final WeeklySettlementWriter writer;

	private final Counter errorCounter;

	WeeklySettlementBatch(SettlementWeeks settlementWeeks, SettlementStore settlements, WeeklySettlementWriter writer,
			MeterRegistry meterRegistry) {
		this.settlementWeeks = settlementWeeks;
		this.settlements = settlements;
		this.writer = writer;
		this.errorCounter = Counter.builder("studybot.settlement.errors")
			.description("주간 정산에 실패한 스터디 수")
			.register(meterRegistry);
	}

	/**
	 * 활성 스터디마다 주간 정산을 만든다.
	 *
	 * @return 새로 만든 스냅샷 수
	 */
	public int run() {
		int created = 0;
		for (long studyId : this.settlementWeeks.activeStudyIds()) {
			try {
				created += settleStudy(studyId) ? 1 : 0;
			}
			catch (RuntimeException ex) {
				log.error("주간 정산을 만들지 못했어요: study={}", studyId, ex);
				this.errorCounter.increment();
			}
		}
		if (created > 0) {
			log.info("주간 정산: {}개 만듦", created);
		}
		return created;
	}

	/**
	 * 스터디 하나의 주간 정산을 만든다. 때가 안 됐거나 이미 만들었으면 스터디 행을 잠그지 않고 끝낸다. 대부분의 실행이 여기서 끝난다.
	 *
	 * @return 새로 만들었는지
	 */
	public boolean settleStudy(long studyId) {
		boolean missing = this.settlementWeeks.due(studyId)
			.filter(due -> this.settlements.find(studyId, SettlementPeriod.WEEK, due.week().startDay()).isEmpty())
			.isPresent();
		return missing && this.writer.settle(studyId);
	}

}
