package com.duskafka.studybot.notification.retention;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 알림 기록 정리의 스케줄 진입점 (S15 만들 것 8, security.md 9.8).
 *
 * <ul>
 * <li>주기는 {@code studybot.notification.retention.cron}(기본 매시 47분)이다. 보관 기간이 날 단위라 한 시간 늦어도 괜찮고, 정각과 웹훅 원본
 * 정리(41분)에 겹치지 않게 47분에 둔다. 테스트는 {@code "-"}로 끄고 정리 작업을 직접 부른다.</li>
 * <li>서버가 여러 대여도 한 번만 돈다 (ShedLock). 정리는 멱등이라 두 번 돌아도 결과는 같다.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationRetentionSchedule {

	/** ShedLock 잠금 이름. */
	static final String LOCK_NAME = "notification-retention";

	private final NotificationRetention retention;

	@Scheduled(cron = "${studybot.notification.retention.cron:0 47 * * * *}")
	@SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
	public void runScheduled() {
		try {
			int deleted = this.retention.deleteExpired();
			if (deleted > 0) {
				log.info("만든 지 90일이 지난 알림 기록을 지웠어요: {}행", deleted);
			}
		}
		catch (RuntimeException ex) {
			log.error("알림 기록을 지우지 못했어요. 다음 실행에서 다시 해요", ex);
		}
	}

}
