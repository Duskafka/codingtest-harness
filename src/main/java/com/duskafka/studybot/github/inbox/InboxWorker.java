package com.duskafka.studybot.github.inbox;

import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 수신함 워커 (S18 만들 것 2, 5.3 P2). 스케줄은 {@link InboxSchedule}이 건다 (1초마다 {@link #drain}).
 *
 * <p>한 묶음은 처리할 차례인 행(RECEIVED, 다음 시도 시각이 지난 FAILED)을 오래된 순서로 {@value #BATCH_SIZE}개까지 고르고, 행마다 따로
 * 트랜잭션으로 처리한다 ({@link InboxProcessor#process}). 고를 때는 잠그지 않고, 처리할 때 행마다 {@code FOR NO KEY UPDATE SKIP LOCKED}로
 * 잠그고 다시 확인한다. 그래서 서버가 여러 대여도 같은 행을 둘이 처리하지 않고, 한 행의 실패가 다른 행의 처리를 되돌리지 않는다. ShedLock은
 * 쓰지 않는다 (알림 발송기 선례, S13).
 *
 * <p>한 번 돌 때({@link #drain}) 묶음이 꽉 차는 동안 다음 묶음을 이어서 고른다. 1초에 한 묶음만 고르면 몰릴 때 1초에 10행씩 줄을 선다
 * (측정: push 500건이 다 처리되기까지 57초, {@code docs/experiments/S18-inbox-worker.md}). 측정 뒤 사람이 정함 (2026-12-19 S18 세션
 * "꽉 차면 다음 묶음").
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InboxWorker {

	/** 한 묶음에 고르는 행 수 (S18 PR 판단 기록). */
	static final int BATCH_SIZE = 10;

	private final WebhookInboxRepository inboxRepository;

	private final InboxProcessor processor;

	private final Clock clock;

	/**
	 * 처리할 차례인 행이 묶음보다 적어질 때까지 묶음을 이어서 처리한다. 묶음 안의 행을 하나도 처리하지 못했으면(모두 다른 워커가 잡고 있거나 실패를
	 * 남기지 못함) 멈추고 다음 실행에 맡긴다. 처리한 행은 처리할 차례에서 빠지므로(PROCESSED·IGNORED·DEAD, 다음 시도 시각이 뒤인 FAILED)
	 * 새로 들어오는 행이 없으면 끝난다.
	 *
	 * @return 처리한 행 수
	 */
	public int drain() {
		int handled = 0;
		while (true) {
			Batch batch = runBatch();
			handled += batch.handled();
			if (batch.picked() < BATCH_SIZE || batch.handled() == 0) {
				return handled;
			}
		}
	}

	/**
	 * 한 묶음만 처리한다.
	 *
	 * @return 고른 행 수 (다른 워커가 먼저 가져가 건너뛴 행 포함)
	 */
	public int runOnce() {
		return runBatch().picked();
	}

	private Batch runBatch() {
		List<Long> due = this.inboxRepository.findDueIds(this.clock.instant(), BATCH_SIZE);
		int handled = 0;
		for (long inboxId : due) {
			InboxOutcome outcome = this.processor.process(inboxId);
			if (outcome != InboxOutcome.SKIPPED && outcome != InboxOutcome.UNRECORDED) {
				handled++;
			}
		}
		return new Batch(due.size(), handled);
	}

	/**
	 * 한 묶음의 결과.
	 *
	 * @param picked 고른 행 수
	 * @param handled 처리해서 결과를 남긴 행 수 (건너뛰었거나 실패를 남기지 못한 행 제외)
	 */
	private record Batch(int picked, int handled) {

	}

}
