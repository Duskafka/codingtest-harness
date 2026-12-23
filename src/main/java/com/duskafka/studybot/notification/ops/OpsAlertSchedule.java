package com.duskafka.studybot.notification.ops;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 운영 알림의 스케줄 진입점 (S24). 테스트는 모두 {@code "-"}로 끄고 작업을 직접 부른다.
 *
 * <ul>
 * <li>발송: {@code studybot.ops.alert.dispatch-cron} (기본 10초마다). SKIP LOCKED라 ShedLock을 쓰지 않는다.</li>
 * <li>실패율 급증 확인: {@code studybot.ops.alert.check-cron} (기본 5분마다, 매시 3·8·13…분). ShedLock으로 한 서버만 돈다.</li>
 * <li>오래된 알림 지우기: {@code studybot.ops.alert.retention-cron} (기본 매시 53분).</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OpsAlertSchedule {

	private final OpsAlertDispatcher dispatcher;

	private final NotificationFailureCheck failureCheck;

	private final OpsAlertRetention retention;

	@Scheduled(cron = "${studybot.ops.alert.dispatch-cron:*/10 * * * * *}")
	public void dispatch() {
		try {
			this.dispatcher.run();
		}
		catch (RuntimeException ex) {
			log.error("운영 알림을 보내지 못했어요. 다음 실행에서 다시 해요", ex);
		}
	}

	@Scheduled(cron = "${studybot.ops.alert.check-cron:0 3/5 * * * *}")
	@SchedulerLock(name = "ops-notification-failure-check", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
	public void checkFailures() {
		try {
			this.failureCheck.run();
		}
		catch (RuntimeException ex) {
			log.error("알림 실패율을 확인하지 못했어요. 다음 실행에서 다시 해요", ex);
		}
	}

	@Scheduled(cron = "${studybot.ops.alert.retention-cron:0 53 * * * *}")
	@SchedulerLock(name = "ops-alert-retention", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
	public void deleteExpired() {
		try {
			int deleted = this.retention.deleteExpired();
			if (deleted > 0) {
				log.info("남긴 지 90일이 지난 운영 알림을 지웠어요: {}행", deleted);
			}
		}
		catch (RuntimeException ex) {
			log.error("운영 알림을 지우지 못했어요. 다음 실행에서 다시 해요", ex);
		}
	}

}
