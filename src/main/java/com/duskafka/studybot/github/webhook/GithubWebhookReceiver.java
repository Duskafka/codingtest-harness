package com.duskafka.studybot.github.webhook;

import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.github.persistence.WebhookInbox;
import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import com.duskafka.studybot.github.persistence.WebhookInboxStatus;
import com.duskafka.studybot.github.persistence.WebhookSource;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 서명을 확인한 웹훅을 수신함에 남기고 같은 요청 안에서 처리한다 (5.3 P1, D21). 트랜잭션은 셋으로 나눈다.
 *
 * <ol>
 * <li><b>저장:</b> 수신함 INSERT만 하는 트랜잭션을 먼저 커밋한다. 이미 있는 전달이면 아무것도 하지 않는다 (T2).
 * 저장하지 못하면 503이다.</li>
 * <li><b>처리:</b> 새 트랜잭션에서 처리기를 부르고, 같은 트랜잭션에서 수신함을 PROCESSED·IGNORED로 바꾼다.
 * 처리 결과와 상태가 함께 커밋되거나 함께 롤백된다 (P2 워커 그림의 "처리 결과 반영과 상태 PROCESSED를 한 트랜잭션으로"와 같다).</li>
 * <li><b>실패 기록:</b> 처리 트랜잭션이 예외로 끝나면(커밋 실패 포함) 롤백된 뒤 또 새 트랜잭션에서 FAILED와 오류 종류를 남긴다
 * ({@link WebhookFailureDescription}, 메시지는 로그에만). 이것도 실패하면 로그만 남긴다. 행은 RECEIVED로 남는다.</li>
 * </ol>
 *
 * 처리가 어떻게 끝나든 받기는 성공이다 (응답 202). 트랜잭션 경계를 코드에서 보이게 하려고 {@link TransactionTemplate}을 쓴다.
 */
@Slf4j
@Component
public class GithubWebhookReceiver {

	/** 받은 결과. */
	enum Receipt {

		/** 새 전달이라 남기고 처리했다 (처리 결과는 수신함 상태에 있다). */
		ACCEPTED,

		/** 이미 받은 전달이라 아무것도 하지 않았다. */
		DUPLICATE

	}

	private final WebhookInboxRepository inboxRepository;

	private final GithubEventHandlers handlers;

	private final Clock clock;

	private final TransactionTemplate newTransaction;

	private final JsonMapper jsonMapper;

	GithubWebhookReceiver(WebhookInboxRepository inboxRepository, GithubEventHandlers handlers, Clock clock,
			PlatformTransactionManager transactionManager, JsonMapper jsonMapper) {
		this.inboxRepository = inboxRepository;
		this.handlers = handlers;
		this.clock = clock;
		this.jsonMapper = jsonMapper;
		this.newTransaction = new TransactionTemplate(transactionManager);
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/**
	 * @param payload 본문 JSON (처리기에 넘긴다)
	 * @param payloadJson 본문 원문 (수신함에 남긴다)
	 * @throws WebhookStorageUnavailableException 수신함에 저장하지 못함 (DB 장애)
	 */
	Receipt receive(GithubEvent event, String deliveryId, JsonNode payload, String payloadJson) {
		Instant receivedAt = clock.instant();
		Long inboxId = store(event, deliveryId, payloadJson, receivedAt);
		if (inboxId == null) {
			log.info("이미 받은 웹훅이라 처리하지 않아요: delivery={}, event={}", deliveryId, event.headerValue());
			return Receipt.DUPLICATE;
		}
		process(new GithubWebhookEvent(inboxId, deliveryId, event, payload, receivedAt));
		return Receipt.ACCEPTED;
	}

	/**
	 * 실패한({@code FAILED}) 수신함 행을 같은 처리기로 다시 처리한다 (관리자 도구, S15 만들 것 5, 5.17). 처리기에는 처음 받은 시각을 그대로
	 * 넘긴다 (풀이 인정 시각, D5). 처리기는 멱등이다 ({@link GithubEventHandler}).
	 *
	 * <ul>
	 * <li>행을 잠그고 그 안에서 상태를 본다. 두 관리자가 동시에 눌러도 한 번만 처리하고, 나중 요청은 409다.</li>
	 * <li>처리하다 또 실패하면 그 트랜잭션은 되돌리고, 새 트랜잭션에서 FAILED로 남긴 채 시도 횟수와 오류를 갱신한다.</li>
	 * </ul>
	 *
	 * @throws NotFoundException 없는 행
	 * @throws ConflictException {@code INBOX_NOT_FAILED}(실패한 행이 아님), {@code INBOX_PAYLOAD_PURGED}(14일이 지나 원본을 비움, R16)
	 */
	public ReprocessOutcome reprocess(long inboxId) {
		Reprocessed reprocessed;
		try {
			reprocessed = Objects.requireNonNull(newTransaction.execute(status -> reprocessLocked(inboxId)));
		}
		catch (RuntimeException ex) {
			log.error("웹훅을 다시 처리하다 실패했어요: inbox={}", inboxId, ex);
			return recordRetryFailure(inboxId, ex);
		}
		return switch (reprocessed) {
			case Reprocessed.Done done -> done.outcome();
			case Reprocessed.Missing missing -> throw new NotFoundException("수신함 행을 찾을 수 없어요.");
			case Reprocessed.NotFailed notFailed -> throw new ConflictException(INBOX_NOT_FAILED,
					"실패한(FAILED) 행만 다시 처리할 수 있어요. 지금 상태: " + notFailed.status());
			case Reprocessed.Purged purged -> throw new ConflictException(INBOX_PAYLOAD_PURGED,
					"받은 지 14일이 지나 원본을 지운 행이라 다시 처리할 수 없어요.");
		};
	}

	/** 다시 처리할 수 없음: 실패한 행이 아님 (409 {@code code}). */
	public static final String INBOX_NOT_FAILED = "INBOX_NOT_FAILED";

	/** 다시 처리할 수 없음: 원본을 이미 지움 (409 {@code code}). */
	public static final String INBOX_PAYLOAD_PURGED = "INBOX_PAYLOAD_PURGED";

	private Reprocessed reprocessLocked(long inboxId) {
		Optional<WebhookInbox> found = inboxRepository.findForUpdate(inboxId);
		if (found.isEmpty()) {
			return new Reprocessed.Missing();
		}
		WebhookInbox inbox = found.get();
		if (inbox.getStatus() != WebhookInboxStatus.FAILED) {
			return new Reprocessed.NotFailed(inbox.getStatus());
		}
		Optional<String> payloadJson = inboxRepository.findPayload(inboxId);
		if (payloadJson.isEmpty()) {
			return new Reprocessed.Purged();
		}
		GithubEvent event = GithubEvent.fromHeader(inbox.getEventType())
			.orElseThrow(() -> new IllegalStateException("처리기가 없는 이벤트예요: " + inbox.getEventType()));
		GithubWebhookEvent webhookEvent = new GithubWebhookEvent(inboxId, inbox.getDeliveryId(), event,
				jsonMapper.readTree(payloadJson.get()), inbox.getReceivedAt());
		inbox.reopenFailed();
		HandlingResult result = handle(webhookEvent);
		Instant processedAt = clock.instant();
		switch (result) {
			case PROCESSED -> inbox.markProcessed(processedAt);
			case IGNORED -> inbox.markIgnored(processedAt);
		}
		log.info("웹훅을 다시 처리했어요: inbox={}, event={}, result={}", inboxId, event.headerValue(), result);
		return new Reprocessed.Done(outcomeOf(inbox));
	}

	private ReprocessOutcome recordRetryFailure(long inboxId, RuntimeException cause) {
		return Objects.requireNonNull(newTransaction.execute(status -> {
			WebhookInbox inbox = inboxRepository.findForUpdate(inboxId)
				.orElseThrow(() -> new IllegalStateException("수신함 행이 없어요: " + inboxId));
			if (inbox.getStatus() == WebhookInboxStatus.FAILED) {
				inbox.recordRetryFailure(WebhookFailureDescription.of(cause));
			}
			return outcomeOf(inbox);
		}));
	}

	private static ReprocessOutcome outcomeOf(WebhookInbox inbox) {
		return new ReprocessOutcome(inbox.getId(), inbox.getStatus(), inbox.getAttempts(), inbox.getLastError());
	}

	/** 다시 처리한 뒤의 수신함 행. */
	public record ReprocessOutcome(long inboxId, WebhookInboxStatus status, int attempts, @Nullable String lastError) {
	}

	/** 잠근 행을 본 결과. 거절은 트랜잭션 밖에서 예외로 바꾼다(처리기의 실패와 섞이지 않게). */
	private sealed interface Reprocessed {

		record Done(ReprocessOutcome outcome) implements Reprocessed {
		}

		record Missing() implements Reprocessed {
		}

		record NotFailed(WebhookInboxStatus status) implements Reprocessed {
		}

		record Purged() implements Reprocessed {
		}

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

	private void process(GithubWebhookEvent event) {
		try {
			newTransaction.executeWithoutResult(status -> {
				HandlingResult result = handle(event);
				WebhookInbox inbox = loadInbox(event);
				Instant processedAt = clock.instant();
				switch (result) {
					case PROCESSED -> inbox.markProcessed(processedAt);
					case IGNORED -> inbox.markIgnored(processedAt);
				}
			});
		}
		catch (RuntimeException ex) {
			log.error("웹훅 처리에 실패했어요: delivery={}, event={}, inbox={}", event.deliveryId(), event.event().headerValue(),
					event.inboxId(), ex);
			recordFailure(event, ex);
		}
	}

	private HandlingResult handle(GithubWebhookEvent event) {
		// 받는 이벤트는 모두 처리기가 있어야 앱이 뜬다 (GithubEventHandlers#requireAllEvents, S08 만들 것 7).
		GithubEventHandler handler = handlers.find(event.event())
			.orElseThrow(() -> new IllegalStateException("처리기가 없는 이벤트예요: " + event.event().headerValue()));
		HandlingResult result = handler.handle(event);
		if (result == null) {
			throw new IllegalStateException("처리기가 결과를 돌려주지 않았어요: " + handler.getClass().getName());
		}
		return result;
	}

	private void recordFailure(GithubWebhookEvent event, RuntimeException cause) {
		try {
			newTransaction.executeWithoutResult(status -> loadInbox(event).markFailed(WebhookFailureDescription.of(cause)));
		}
		catch (RuntimeException ex) {
			log.error("웹훅 처리 실패를 수신함에 남기지 못했어요. 행은 RECEIVED로 남아요: delivery={}, inbox={}",
					event.deliveryId(), event.inboxId(), ex);
		}
	}

	private WebhookInbox loadInbox(GithubWebhookEvent event) {
		return inboxRepository.findById(event.inboxId())
			.orElseThrow(() -> new IllegalStateException("수신함 행이 없어요: " + event.inboxId()));
	}

}
