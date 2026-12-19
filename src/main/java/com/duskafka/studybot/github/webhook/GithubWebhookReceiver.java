package com.duskafka.studybot.github.webhook;

import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import com.duskafka.studybot.github.persistence.WebhookSource;
import java.time.Clock;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 서명을 확인한 웹훅을 수신함에 {@code RECEIVED}로 남긴다 (5.3 P2, D21, S18 만들 것 1). 같은 요청 안에서 처리하지 않는다. 처리·재시도는
 * 수신함 워커({@code github.inbox.InboxWorker})가 한다. 그래서 GitHub의 10초 응답(5.3)은 저장만으로 지킨다.
 *
 * <p>수신함 INSERT만 하는 트랜잭션을 커밋한다. 이미 있는 전달이면 아무것도 하지 않는다 (T2). 저장하지 못하면 503이다.
 *
 * <p>P1(S06~S17)은 저장한 뒤 같은 요청 안에서 처리기를 불렀다. 그 처리·실패 기록은 워커({@code github.inbox.InboxProcessor})로 옮겼다
 * (S18).
 */
@Slf4j
@Component
public class GithubWebhookReceiver {

	/** 받은 결과. */
	enum Receipt {

		/** 새 전달이라 수신함에 남겼다. 처리는 워커가 한다. */
		ACCEPTED,

		/** 이미 받은 전달이라 아무것도 하지 않았다. */
		DUPLICATE

	}

	private final WebhookInboxRepository inboxRepository;

	private final Clock clock;

	private final TransactionTemplate newTransaction;

	GithubWebhookReceiver(WebhookInboxRepository inboxRepository, Clock clock,
			PlatformTransactionManager transactionManager) {
		this.inboxRepository = inboxRepository;
		this.clock = clock;
		this.newTransaction = new TransactionTemplate(transactionManager);
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/**
	 * @param payloadJson 본문 원문 (수신함에 남긴다. 컨트롤러가 JSON 객체인지 먼저 확인한다)
	 * @throws WebhookStorageUnavailableException 수신함에 저장하지 못함 (DB 장애)
	 */
	Receipt receive(GithubEvent event, String deliveryId, String payloadJson) {
		Instant receivedAt = clock.instant();
		Long inboxId = store(event, deliveryId, payloadJson, receivedAt);
		if (inboxId == null) {
			log.info("이미 받은 웹훅이라 다시 남기지 않아요: delivery={}, event={}", deliveryId, event.headerValue());
			return Receipt.DUPLICATE;
		}
		return Receipt.ACCEPTED;
	}

	private @Nullable Long store(GithubEvent event, String deliveryId, String payloadJson, Instant receivedAt) {
		try {
			return newTransaction.execute(status -> inboxRepository
				.insertIfAbsent(WebhookSource.GITHUB.name(), deliveryId, event.headerValue(), payloadJson, receivedAt)
				.orElse(null));
		}
		catch (DataAccessException | TransactionException ex) {
			log.error("웹훅을 수신함에 저장하지 못했어요: delivery={}, event={}", deliveryId, event.headerValue(), ex);
			throw new WebhookStorageUnavailableException(ex);
		}
	}

}
