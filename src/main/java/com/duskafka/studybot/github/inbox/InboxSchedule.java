package com.duskafka.studybot.github.inbox;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 수신함 워커와 수신함 건수 지표의 스케줄 진입점 (S18 만들 것 2·6).
 *
 * <ul>
 * <li>워커는 {@code studybot.github.inbox.cron}(기본 1초마다)이고, 돌 때마다 묶음이 꽉 차는 동안 이어서 처리한다
 * ({@link InboxWorker#drain}). 같은 서버 안에서는 앞 실행이 끝난 뒤 다음 실행이 돈다(cron 작업은 겹쳐 돌지 않음). 서버가 여러 대여도
 * {@code SKIP LOCKED}로 서로 다른 행을 처리해 ShedLock을 쓰지 않는다.</li>
 * <li>대기·FAILED·DEAD 행 수는 {@code studybot.github.inbox.metrics-cron}(기본 매분 30초)에 센다. 서버마다 세지만 읽기만 한다.</li>
 * </ul>
 * 테스트는 둘 다 {@code "-"}로 끄고 {@link InboxProcessor}·{@link InboxWorker}·{@link InboxMetrics}를 직접 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class InboxSchedule {

	private final InboxWorker worker;

	private final InboxMetrics metrics;

	@Scheduled(cron = "${studybot.github.inbox.cron:* * * * * *}")
	void processDue() {
		try {
			this.worker.drain();
		}
		catch (RuntimeException ex) {
			log.error("수신함 워커가 처리할 행을 고르지 못했어요. 다음 실행에서 다시 해요", ex);
		}
	}

	@Scheduled(cron = "${studybot.github.inbox.metrics-cron:30 * * * * *}")
	void refreshMetrics() {
		try {
			this.metrics.refreshRowCounts();
		}
		catch (RuntimeException ex) {
			log.error("수신함 건수 지표를 세지 못했어요. 다음 실행에서 다시 해요", ex);
		}
	}

}
