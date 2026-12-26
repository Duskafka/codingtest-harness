package com.duskafka.studybot.github.inbox;

import com.duskafka.studybot.common.inbox.InboxIntake;
import com.duskafka.studybot.common.inbox.WebhookSource;
import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 확인한 웹훅을 수신함에 {@code RECEIVED}로 남긴다 (5.3 P2, D21, S18 만들 것 1). GitHub 웹훅과 카카오톡 공유 결과(S29)가 함께 쓴다. 같은 요청 안에서 처리하지
 * 않는다. 처리·재시도는 수신함 워커({@link InboxWorker})가 한다. 그래서 GitHub의 10초(5.3), 카카오의 3초(5.9) 응답은 저장만으로 지킨다.
 *
 * <p>수신함 INSERT만 하는 트랜잭션을 커밋한다. 이미 있는 전달이면 아무것도 하지 않는다 (T2). 저장하지 못하면
 * {@link WebhookStorageUnavailableException}(503)이다.
 *
 * <p>디스코드 명령(S30)은 {@link #recordHandled}로 부르는 쪽 트랜잭션에 들어가 {@code PROCESSED}로 남긴다. 처리는 부르는 쪽이 한다 (결정 제안서
 * 023).
 */
@Slf4j
@Component
class WebhookInboxIntake implements InboxIntake {

	private final WebhookInboxRepository inboxRepository;

	private final Clock clock;

	private final TransactionTemplate newTransaction;

	WebhookInboxIntake(WebhookInboxRepository inboxRepository, Clock clock,
			PlatformTransactionManager transactionManager) {
		this.inboxRepository = inboxRepository;
		this.clock = clock;
		this.newTransaction = new TransactionTemplate(transactionManager);
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	@Override
	public Receipt receive(WebhookSource source, String deliveryId, String eventType, String payloadJson) {
		Instant receivedAt = this.clock.instant();
		if (store(source, deliveryId, eventType, payloadJson, receivedAt).isEmpty()) {
			log.info("이미 받은 웹훅이라 다시 남기지 않아요: delivery={}, event={}", deliveryId, eventType);
			return Receipt.DUPLICATE;
		}
		return Receipt.ACCEPTED;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public Receipt recordHandled(WebhookSource source, String deliveryId, String eventType, String payloadJson) {
		if (this.inboxRepository
			.insertHandledIfAbsent(source.name(), deliveryId, eventType, payloadJson, this.clock.instant())
			.isEmpty()) {
			log.info("이미 처리한 웹훅이라 다시 처리하지 않아요: source={}, delivery={}, event={}", source, deliveryId, eventType);
			return Receipt.DUPLICATE;
		}
		return Receipt.ACCEPTED;
	}

	/** @return 새 행의 ID. 이미 받은 전달이면 빈 값 */
	private Optional<Long> store(WebhookSource source, String deliveryId, String eventType, String payloadJson,
			Instant receivedAt) {
		try {
			return Objects.requireNonNull(this.newTransaction.execute(status -> this.inboxRepository
				.insertIfAbsent(source.name(), deliveryId, eventType, payloadJson, receivedAt)));
		}
		catch (DataAccessException | TransactionException ex) {
			log.error("웹훅을 수신함에 저장하지 못했어요: delivery={}, event={}", deliveryId, eventType, ex);
			throw new WebhookStorageUnavailableException(ex);
		}
	}

}
