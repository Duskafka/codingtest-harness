package com.duskafka.studybot.github.retention;

import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 웹훅 원본 보관 기간 (R16, security.md 9.8 '웹훅 원본 14일', S15 만들 것 4). 받은 지 14일이 지난 행의 {@code payload}만 비운다. 원본에는
 * 커밋 작성자 이메일이 들어 있을 수 있다. 행(상태·전달 ID·시각·오류)은 장애 분석과 중복 수신 확인(T2)에 쓰니 남긴다.
 *
 * <p>{@value #BATCH_SIZE}행씩 나눠 각각 트랜잭션으로 비운다. 오래 쌓였다가 처음 돌 때도 수신함을 오래 잠그지 않는다.
 */
@Component
class WebhookPayloadRetention {

	static final Duration RETENTION = Duration.ofDays(14);

	static final int BATCH_SIZE = 500;

	private final WebhookInboxRepository inboxRepository;

	private final TransactionTemplate transaction;

	private final Clock clock;

	WebhookPayloadRetention(WebhookInboxRepository inboxRepository, PlatformTransactionManager transactionManager,
			Clock clock) {
		this.inboxRepository = inboxRepository;
		this.transaction = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/** @return 이번에 비운 행 수 */
	int purgeExpired() {
		Instant receivedBefore = this.clock.instant().minus(RETENTION);
		int total = 0;
		while (true) {
			int purged = Objects.requireNonNull(this.transaction
				.execute(status -> this.inboxRepository.purgePayloads(receivedBefore, BATCH_SIZE)));
			total += purged;
			if (purged < BATCH_SIZE) {
				return total;
			}
		}
	}

}
