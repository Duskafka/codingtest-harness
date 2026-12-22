package com.duskafka.studybot.appeal.expiry;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 이의 자동 기각의 스케줄 진입점 (S22 만들 것 5).
 *
 * <ul>
 * <li>주기는 {@code studybot.appeal.expiry.cron}(기본 10분마다)이다. 기한이 지난 결정은 작업이 돌기 전에도 거절하니, 주기는 상태와 알림이 얼마나
 * 늦을 수 있는지만 정한다. 테스트는 {@code "-"}로 끄고 {@link AppealExpiryBatch}를 직접 부른다.</li>
 * <li>서버가 여러 대여도 한 번만 돈다 (ShedLock, {@code common.scheduling.SchedulingConfiguration}).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class AppealExpirySchedule {

	/** ShedLock 잠금 이름. */
	static final String LOCK_NAME = "appeal-expiry";

	private final AppealExpiryBatch batch;

	@Scheduled(cron = "${studybot.appeal.expiry.cron:0 */10 * * * *}")
	@SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
	public void runScheduled() {
		this.batch.run();
	}

}
