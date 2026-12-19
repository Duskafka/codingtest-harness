package com.duskafka.studybot.github.inbox;

import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 수신함 워커 (S18 만들 것 2, 5.3 P2). 스케줄은 {@link InboxSchedule}이 건다 (1초마다).
 *
 * <p>한 번 돌 때 처리할 차례인 행(RECEIVED, 다음 시도 시각이 지난 FAILED)을 오래된 순서로 {@value #BATCH_SIZE}개까지 고르고, 행마다 따로
 * 트랜잭션으로 처리한다 ({@link InboxProcessor#process}). 고를 때는 잠그지 않고, 처리할 때 행마다 {@code FOR NO KEY UPDATE SKIP LOCKED}로
 * 잠그고 다시 확인한다. 그래서 서버가 여러 대여도 같은 행을 둘이 처리하지 않고, 한 행의 실패가 다른 행의 처리를 되돌리지 않는다. ShedLock은
 * 쓰지 않는다 (알림 발송기 선례, S13).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InboxWorker {

	/** 한 번에 고르는 행 수. 1초마다 돌아 1분에 600행까지 처리한다 (S18 PR 판단 기록). */
	static final int BATCH_SIZE = 10;

	private final WebhookInboxRepository inboxRepository;

	private final InboxProcessor processor;

	private final Clock clock;

	/**
	 * 한 번 돈다.
	 *
	 * @return 고른 행 수 (다른 워커가 먼저 가져가 건너뛴 행 포함)
	 */
	public int runOnce() {
		List<Long> due = this.inboxRepository.findDueIds(this.clock.instant(), BATCH_SIZE);
		for (long inboxId : due) {
			this.processor.process(inboxId);
		}
		return due.size();
	}

}
