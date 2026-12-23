package com.duskafka.studybot.github.recovery;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 누락 복구 작업의 스케줄 진입점 (S19 만들 것 1, 5.14 "15분마다 (ShedLock)"). {@code studybot.github.recovery.cron}(기본 매시 4·19·34·49분)에
 * 돈다. 정각을 피했다. 서버가 여러 대여도 ShedLock으로 한 번만 돈다 ({@code common.scheduling.SchedulingConfiguration}). {@code "-"}면 끈다.
 *
 * <p>작업 안의 GitHub API 실패는 작업이 로그·지표로 남기고 끝낸다. 그래도 새는 예외는 여기서 로그만 남긴다. 스케줄 스레드는 풀이라(6개,
 * application.yaml) 이 작업이 GitHub를 기다리는 동안에도 수신함 워커·판정 배치는 돈다 (6장 ⑥).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebhookRecoverySchedule {

	/** ShedLock 잠금 이름. */
	static final String LOCK_NAME = "webhook-recovery";

	private final WebhookRecoveryJob job;

	/**
	 * 잠금은 최대 14분이다. 서버가 작업 중에 죽어도 다음 실행(15분 뒤)은 잡는다. 최소 1분은 서버 시계가 조금 달라 같은 회차를 두 서버가 연달아
	 * 돌지 않게 한다.
	 */
	@Scheduled(cron = "${studybot.github.recovery.cron:0 4/15 * * * *}")
	@SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT14M", lockAtLeastFor = "PT1M")
	public void runScheduled() {
		try {
			this.job.run();
		}
		catch (RuntimeException ex) {
			log.error("웹훅 누락 복구 작업이 실패했어요. 다음 실행에서 다시 해요", ex);
		}
	}

}
