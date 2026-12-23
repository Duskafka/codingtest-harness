package com.duskafka.studybot.verification.ops;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 식별 실패율 확인의 스케줄 진입점 (S24). 주기는 {@code studybot.ops.alert.check-cron}(기본 5분마다)이고 ShedLock으로 한 서버만 돈다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class VerificationOpsSchedule {

	private final IdentificationFailureCheck failureCheck;

	@Scheduled(cron = "${studybot.ops.alert.check-cron:0 3/5 * * * *}")
	@SchedulerLock(name = "ops-identification-failure-check", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
	public void runScheduled() {
		try {
			this.failureCheck.run();
		}
		catch (RuntimeException ex) {
			log.error("식별 실패율을 확인하지 못했어요. 다음 실행에서 다시 해요", ex);
		}
	}

}
