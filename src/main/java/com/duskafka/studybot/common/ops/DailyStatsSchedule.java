package com.duskafka.studybot.common.ops;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 운영 지표의 하루 합계를 DB에 더하는 스케줄 진입점 (S24). 주기는 {@code studybot.ops.stats.cron}(기본 매분 15초)이다. 테스트는 {@code "-"}로 끄고
 * {@link DailyStats#flush}를 직접 부른다. 서버마다 자기 메모리를 내보내야 하니 ShedLock을 쓰지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyStatsSchedule {

	private final DailyStats stats;

	@Scheduled(cron = "${studybot.ops.stats.cron:15 * * * * *}")
	public void runScheduled() {
		try {
			this.stats.flush();
		}
		catch (RuntimeException ex) {
			log.warn("운영 지표의 하루 합계를 남기지 못했어요. 다음 실행에서 다시 해요", ex);
		}
	}

}
