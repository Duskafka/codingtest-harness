package com.duskafka.studybot.notification.reminder;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 두 번째 마감 전 알림 생성의 스케줄 진입점 (S28 만들 것 1).
 *
 * <ul>
 * <li>주기는 {@code studybot.notification.second-reminder.cron}(기본 1분마다 40초)이다. 첫 알림(0초)이 먼저 돌게 한다. 테스트는 {@code "-"}로 끄고
 * {@link SecondReminderGenerator}를 직접 부른다.</li>
 * <li>잠금 시간은 첫 알림({@link ReminderSchedule})과 같다. 두 번 돌아도 알림은 하나다 (T15).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class SecondReminderSchedule {

	/** ShedLock 잠금 이름. */
	static final String LOCK_NAME = "second-reminder";

	private final SecondReminderGenerator generator;

	@Scheduled(cron = "${studybot.notification.second-reminder.cron:40 * * * * *}")
	@SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
	public void runScheduled() {
		this.generator.run();
	}

}
