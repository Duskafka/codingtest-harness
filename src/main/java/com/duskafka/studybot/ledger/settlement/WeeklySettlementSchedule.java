package com.duskafka.studybot.ledger.settlement;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 주간 정산의 스케줄 진입점 (S21 만들 것 1).
 *
 * <ul>
 * <li>주기는 {@code studybot.settlement.cron}(기본 5분마다)이다. 정각에도 돌아서 월요일 09:00에 만든다. 테스트는 {@code "-"}로 끄고
 * {@link WeeklySettlementBatch}를 직접 부른다.</li>
 * <li>서버가 여러 대여도 한 번만 돈다 (ShedLock, {@code common.scheduling.SchedulingConfiguration}). 최대 잠금 10분은 한 번이 걸릴
 * 시간보다 길게 잡았다. 최소 잠금 1분은 서버 시계가 조금 달라 같은 때에 두 번 도는 것을 막는다. 두 번 돌아도 스냅샷과 알림은 하나다.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class WeeklySettlementSchedule {

	/** ShedLock 잠금 이름. */
	static final String LOCK_NAME = "weekly-settlement";

	private final WeeklySettlementBatch batch;

	@Scheduled(cron = "${studybot.settlement.cron:0 */5 * * * *}")
	@SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
	public void runScheduled() {
		this.batch.run();
	}

}
