package com.duskafka.studybot.github.inbox;

import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.inbox.HandlingResult;
import com.duskafka.studybot.common.inbox.InboxDelivery;
import com.duskafka.studybot.common.inbox.WebhookSource;
import com.duskafka.studybot.github.ops.WebhookAlerts;
import com.duskafka.studybot.github.persistence.WebhookInbox;
import com.duskafka.studybot.github.persistence.WebhookInboxRepository;
import com.duskafka.studybot.github.persistence.WebhookInboxStatus;
import com.duskafka.studybot.github.persistence.WebhookRedeliveries;
import com.duskafka.studybot.github.persistence.WebhookRedeliveries.Redelivery;
import com.duskafka.studybot.github.webhook.GithubEvent;
import com.duskafka.studybot.github.webhook.GithubEventHandlers;
import com.duskafka.studybot.github.webhook.GithubWebhookEvent;
import com.duskafka.studybot.github.webhook.WebhookFailureDescription;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 수신함 행 하나를 처리한다 (S18 만들 것 2·3·5, 5.3 P2). 워커({@link InboxWorker})와 관리자 재처리({@link #reprocess})가 부른다. 처리기는
 * P1과 같은 것({@link GithubEventHandlers})이고, 처리기에는 처음 받은 시각을 넘긴다 (풀이 인정 시각, D5, 5.3 push 처리 순서 6).
 *
 * <p><b>GitHub가 아닌 소스 (S29, 결정 제안서 022):</b> 카카오톡 공유 결과의 행은 그 소스의 처리기({@link InboxHandlers})로 처리한다.
 * 잠금, 재시도, DEAD 알림, 지표, 관리자 재처리는 GitHub 행과 같다. 아래의 준비와 재전송 알아보기는 GitHub 행에만 있다.
 *
 * <p>워커의 처리({@link #process})는 트랜잭션을 둘로 나눈다. 트랜잭션 경계를 코드에서 보이게 하려고 {@link TransactionTemplate}을 쓴다.
 * <ol>
 * <li><b>준비 (S19):</b> 잠그기 전에 행을 읽어 처리기의 준비 단계({@link GithubEventHandlers#prepare})를 트랜잭션 밖에서 부른다. push의 빈
 * 커밋 목록을 GitHub API로 보완하는 일이다 (S19 만들 것 4). GitHub를 기다리는 동안 행 잠금·DB 연결을 잡지 않는다. 준비가 실패하면 처리 실패와
 * 같이 남긴다 (아래 실패 기록, 사람이 정함 2026-12-20 S19 세션 "처리 실패로 재시도"). 잠그기 전에 읽어서, 준비한 뒤 잠글 때까지 행 상태나
 * 연결이 바뀔 수 있다 (예: 관리자 재처리가 RECEIVED를 보고 준비를 건너뛰었는데 그사이 워커가 FAILED를 남김). 그래서 처리기가 처리할 때 준비
 * 결과가 지금 상태와 맞는지 보고, 맞지 않으면 처리 실패로 알려 다음 시도에서 다시 준비하게 한다 (push, S19 리뷰 반영). 관리자 재처리도 준비는
 * 요청에 묶인 EntityManager 밖에서 한다 ({@link #reprocess}, open-in-view).</li>
 * <li><b>처리:</b> 행을 {@code FOR NO KEY UPDATE SKIP LOCKED}로 잠그고({@link WebhookInboxRepository#claim}) 처리기를 부른 뒤, 같은
 * 트랜잭션에서 PROCESSED·IGNORED로 바꾼다. 처리 결과와 상태가 함께 커밋되거나 함께 롤백된다 (5.3 P2 그림). 다른 워커가 잡고 있거나 처리할
 * 차례가 아니면 건너뛴다.</li>
 * <li><b>실패 기록:</b> 처리 트랜잭션이 예외로 끝나면(커밋 실패, 스택 넘침 포함) 롤백된 뒤 새 트랜잭션에서 시도 횟수를 올리고 FAILED(다음 시도 시각)나
 * DEAD로 남긴다 ({@link InboxRetryPolicy}). 이것도 실패하면 로그만 남긴다. 행은 그대로라 다음 실행이 다시 가져간다.</li>
 * </ol>
 * 처리 중 서버가 죽으면 처리 트랜잭션이 끝나지 않아 롤백되고 잠금이 풀린다. 행은 처리 전 상태 그대로라 다음 실행이 다시 처리한다. 처리기는
 * 멱등이라 결과는 한 번만 남는다 ({@link com.duskafka.studybot.github.webhook.GithubEventHandler}).
 *
 * <p><b>재전송 알아보기 (S19 만들 것 2):</b> 처리 트랜잭션에서 전달 GUID로 누락 복구의 재전송 기록({@link WebhookRedeliveries})을 찾는다.
 * 처음 요청한 시각 뒤에 받은 행이면 재전송으로 보고, 처리기에 원래 전달 시각을 인정 시각으로 넘기고 복구 표시를 한다 (R3, 출처
 * {@code RECOVERY}). 재전송은 원래와 같은 GUID로 오고 재전송임을 알리는 헤더가 없어서다. 요청하기 전에 받은 행(원래 전달이 늦게 닿음)은
 * 재전송이 아니다. 어느 쪽이든 기록을 RECEIVED로 바꿔 더 요청하지 않게 하고, 재전송을 처음 RECEIVED로 바꾼 처리만 커밋 뒤 '메운 수'로 센다.
 * 처리 지연 지표는 지금처럼 받은 시각 기준이다.
 *
 * <p><b>DEAD 알림:</b> 행이 DEAD가 되면 커밋한 뒤 ERROR 로그 한 줄과 지표 {@code studybot.webhook.inbox.dead}를 남긴다 (사람이 정함
 * 2026-12-18 S18 세션 "오류 로그 + 지표". 운영 채널 알림은 S24). 관리자 재처리로 DEAD 행이 또 실패하면 이미 알린 행이라 다시 알리지 않는다.
 *
 * <p><b>잠금 순서:</b> 수신함 행 → (처리기 안) 사용자 행 {@code FOR KEY SHARE} → 멤버 일 행 (결정 제안서 007). 수신함 행을 다른 행보다 뒤에
 * 잠그는 쓰기는 없다. 원본 정리(R16)는 수신함 행만 바꾼다. 그래서 워커의 수신함 행 잠금이 배정(5.5)·판정(5.10)의 멤버 일 잠금과 교착하지
 * 않는다.
 */
@Slf4j
@Component
public class InboxProcessor {

	/** 다시 처리할 수 없음: 실패한(FAILED)·더 시도하지 않는(DEAD) 행이 아님 (409 {@code code}). 이름은 S15 그대로다. */
	public static final String INBOX_NOT_FAILED = "INBOX_NOT_FAILED";

	/** 다시 처리할 수 없음: 원본을 이미 지움 (409 {@code code}). */
	public static final String INBOX_PAYLOAD_PURGED = "INBOX_PAYLOAD_PURGED";

	/** 처리를 기다리던 행의 원본이 이미 지워져 DEAD로 둘 때의 오류 내용. */
	static final String PAYLOAD_PURGED_ERROR = "원본(payload)을 이미 지워(받은 지 14일, R16) 처리할 수 없어요";

	/** 관리자가 다시 처리할 수 있는 상태. */
	private static final Set<WebhookInboxStatus> REPROCESSABLE = Set.of(WebhookInboxStatus.FAILED,
			WebhookInboxStatus.DEAD);

	private final WebhookInboxRepository inboxRepository;

	private final GithubEventHandlers handlers;

	private final InboxHandlers sourceHandlers;

	private final InboxRetryPolicy retryPolicy;

	private final InboxMetrics metrics;

	private final WebhookRedeliveries redeliveries;

	private final WebhookAlerts opsAlerts;

	private final JsonMapper jsonMapper;

	private final Clock clock;

	private final TransactionTemplate newTransaction;

	private final EntityManagerFactory entityManagerFactory;

	InboxProcessor(WebhookInboxRepository inboxRepository, GithubEventHandlers handlers, InboxHandlers sourceHandlers,
			InboxRetryPolicy retryPolicy, InboxMetrics metrics, WebhookRedeliveries redeliveries, WebhookAlerts opsAlerts,
			JsonMapper jsonMapper, Clock clock, PlatformTransactionManager transactionManager,
			EntityManagerFactory entityManagerFactory) {
		this.inboxRepository = inboxRepository;
		this.handlers = handlers;
		this.sourceHandlers = sourceHandlers;
		this.retryPolicy = retryPolicy;
		this.metrics = metrics;
		this.redeliveries = redeliveries;
		this.opsAlerts = opsAlerts;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
		this.newTransaction = new TransactionTemplate(transactionManager);
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.entityManagerFactory = entityManagerFactory;
	}

	/**
	 * 처리할 차례인 행(RECEIVED, 다음 시도 시각이 지난 FAILED)을 처리한다. 런타임 예외를 던지지 않는다. 처리기가 {@link Error}를 던지면(서버가
	 * 죽는 것과 같음) 롤백하고 그대로 던진다. 처리기가 (준비나 처리에서) 낸 {@link StackOverflowError}만은 처리 실패로 남긴다. 서버가 아니라 그
	 * 행의 내용 때문에 나고, 남기지 않으면 가장 오래된 행이라 다음 실행이 또 먼저 가져가서 뒤의 행이 모두 멈춘다.
	 */
	public InboxOutcome process(long inboxId) {
		Prepared prepared;
		try {
			prepared = prepare(inboxId, this::isDue);
		}
		catch (RuntimeException ex) {
			log.error("처리할 수신함 행을 가져오지 못했어요. 다음 실행에서 다시 해요: inbox={}", inboxId, ex);
			return InboxOutcome.UNRECORDED;
		}
		if (prepared instanceof Prepared.Failed failed) {
			log.error("웹훅 처리 준비에 실패했어요: delivery={}, event={}, inbox={}, attempt={}", failed.claim().deliveryId(),
					failed.claim().eventType(), inboxId, failed.claim().attempts() + 1, failed.cause());
			return recordFailure(failed.claim(), failed.cause(), false).outcome();
		}
		@Nullable JsonNode supplement = prepared instanceof Prepared.Ready ready ? ready.supplement() : null;
		AtomicReference<@Nullable Claim> claimed = new AtomicReference<>();
		Processed processed;
		try {
			processed = Objects
				.requireNonNull(this.newTransaction.execute(status -> processClaimed(inboxId, supplement, claimed)));
		}
		catch (RuntimeException | StackOverflowError ex) {
			Claim claim = claimed.get();
			if (claim == null) {
				log.error("처리할 수신함 행을 가져오지 못했어요. 다음 실행에서 다시 해요: inbox={}", inboxId, ex);
				return InboxOutcome.UNRECORDED;
			}
			log.error("웹훅 처리에 실패했어요: delivery={}, event={}, inbox={}, attempt={}", claim.deliveryId(),
					claim.eventType(), inboxId, claim.attempts() + 1, ex);
			return recordFailure(claim, ex, false).outcome();
		}
		return switch (processed) {
			case Processed.Skipped skipped -> InboxOutcome.SKIPPED;
			case Processed.Dead dead -> {
				alertDead(dead.claim(), dead.claim().attempts() + 1, PAYLOAD_PURGED_ERROR);
				yield InboxOutcome.DEAD;
			}
			case Processed.Done done -> {
				this.metrics.processed(done.claim().eventType(), done.result(),
						Duration.between(done.claim().receivedAt(), done.processedAt()));
				countRecovered(done.claim(), done.recovered());
				yield done.result() == HandlingResult.PROCESSED ? InboxOutcome.PROCESSED : InboxOutcome.IGNORED;
			}
		};
	}

	/**
	 * 잠그기 전에 행을 읽어 처리기의 준비 단계를 트랜잭션 밖에서 부른다 (머리말 '준비'). 행이 없거나, 고른 상태가 아니거나, 원본을 지웠거나, 받지
	 * 않는 이벤트면 준비하지 않는다. 그런 행은 잠근 뒤 원래 규칙대로 건너뛰거나 거절하거나 실패로 남는다. GitHub가 아닌
	 * 소스의 행도 준비할 것이 없다.
	 *
	 * @throws RuntimeException 행을 읽지 못함 (DB 장애)
	 */
	private Prepared prepare(long inboxId, Predicate<WebhookInbox> eligible) {
		PreRead preRead = this.newTransaction.execute(status -> {
			Optional<WebhookInbox> found = this.inboxRepository.findById(inboxId);
			if (found.isEmpty() || !eligible.test(found.get()) || found.get().getSource() != WebhookSource.GITHUB) {
				return null;
			}
			WebhookInbox inbox = found.get();
			Optional<GithubEvent> event = GithubEvent.fromHeader(inbox.getEventType());
			Optional<String> payloadJson = this.inboxRepository.findPayload(inboxId);
			if (event.isEmpty() || payloadJson.isEmpty()) {
				return null;
			}
			return new PreRead(Claim.of(inbox), new GithubWebhookEvent(inbox.getId(), inbox.getDeliveryId(),
					event.get(), this.jsonMapper.readTree(payloadJson.get()), inbox.getReceivedAt()));
		});
		if (preRead == null) {
			return new Prepared.Skipped();
		}
		try {
			return new Prepared.Ready(this.handlers.prepare(preRead.event()));
		}
		catch (RuntimeException | StackOverflowError ex) {
			return new Prepared.Failed(preRead.claim(), ex);
		}
	}

	/**
	 * 관리자 재처리의 준비를 요청에 묶인 EntityManager 밖에서 부른다. 관리자 재처리는 HTTP 요청 안에서 돌고 {@code spring.jpa.open-in-view}가
	 * 켜져 있어, 그대로 부르면 준비의 조회가 요청의 EntityManager를 쓴다. 그러면 두 가지가 틀어진다 (S19 리뷰 반영 2차·3차).
	 * <ul>
	 * <li>그 EntityManager는 요청이 끝날 때까지 DB 연결을 놓지 않아(Spring의 Hibernate 연결 처리 {@code DELAYED_ACQUISITION_AND_HOLD}),
	 * GitHub 응답을 기다리는 동안 연결을 잡는다 (머리말 '준비').</li>
	 * <li>잠근 뒤의 조회({@link WebhookInboxRepository#findForUpdate}, 처리기의 연결 조회)가 DB의 지금 값 대신 준비 때 올린 엔티티를 돌려준다.
	 * 준비하는 사이 워커가 끝낸 행을 옛 FAILED로 보고 다시 처리하거나, 바뀐 기본 브랜치를 보지 못한다.</li>
	 * </ul>
	 * 그래서 준비하는 동안만 요청의 EntityManager를 스레드에서 떼어 두고, 준비가 워커처럼 조회마다 EntityManager를 새로 열고 닫게 한다. 끝나면
	 * 다시 붙인다 (요청이 끝날 때 open-in-view가 떼어 닫는다). 트랜잭션이나 트랜잭션 동기화 범위 안에서 불렸으면 그 범위가 붙인 것일 수 있어
	 * 떼지 않는다 (떼면 그 범위가 멈추거나 끝날 때 다시 떼려다 실패한다). 떼어도 요청의 EntityManager가 이미 얻은 연결은 놓지 않으니, 요청 안에서
	 * 재처리 전에 그 EntityManager로 DB를 읽지 않아야 한다 (지금 관리자 컨트롤러는 세션의 로그인 사용자만 쓴다). 워커({@link #process})는
	 * 요청 밖이라 부를 필요가 없다.
	 */
	private Prepared prepareOutsideRequest(long inboxId) {
		boolean inTransactionScope = TransactionSynchronizationManager.isSynchronizationActive()
				|| TransactionSynchronizationManager.isActualTransactionActive();
		Object requestBound = inTransactionScope ? null
				: TransactionSynchronizationManager.unbindResourceIfPossible(this.entityManagerFactory);
		try {
			return prepare(inboxId, inbox -> REPROCESSABLE.contains(inbox.getStatus()));
		}
		finally {
			if (requestBound != null) {
				TransactionSynchronizationManager.bindResource(this.entityManagerFactory, requestBound);
			}
		}
	}

	/** 워커가 처리할 차례인 행인지 ({@link WebhookInboxRepository#claim}의 조건과 같다). */
	private boolean isDue(WebhookInbox inbox) {
		return inbox.getStatus() == WebhookInboxStatus.RECEIVED || (inbox.getStatus() == WebhookInboxStatus.FAILED
				&& inbox.getNextAttemptAt() != null && !inbox.getNextAttemptAt().isAfter(this.clock.instant()));
	}

	private Processed processClaimed(long inboxId, @Nullable JsonNode supplement,
			AtomicReference<@Nullable Claim> claimed) {
		if (this.inboxRepository.claim(inboxId, this.clock.instant()).isEmpty()) {
			return new Processed.Skipped();
		}
		WebhookInbox inbox = reload(inboxId);
		Claim claim = Claim.of(inbox);
		claimed.set(claim);
		Optional<String> payloadJson = this.inboxRepository.findPayload(inboxId);
		if (payloadJson.isEmpty()) {
			// 처리를 기다리던 중 14일이 지나 원본을 지웠다(R16). 다시 시도해도 처리할 수 없다 (S18 PR 판단 기록).
			inbox.markDead(PAYLOAD_PURGED_ERROR);
			this.opsAlerts.deadWithoutPayload(claim.inboxId(), claim.deliveryId(), claim.eventType());
			return new Processed.Dead(claim);
		}
		Handled handled = handle(inbox, payloadJson.get(), supplement);
		Instant processedAt = this.clock.instant();
		markFinished(reload(inboxId), handled.result(), processedAt);
		return new Processed.Done(claim, handled.result(), processedAt, handled.recovered());
	}

	/**
	 * 실패한({@code FAILED})·더 시도하지 않는({@code DEAD}) 행을 같은 처리기로 같은 요청 안에서 다시 처리한다 (관리자 도구, S15 만들 것 5, S18
	 * 만들 것 5, 5.17). 사람이 정함 (2026-12-18 S18 세션 "같은 요청에서 처리").
	 *
	 * <ul>
	 * <li>행을 잠그고 그 안에서 상태를 본다. 워커가 처리 중이면 끝날 때까지 기다린다. 두 관리자가 동시에 눌러도 한 번만 처리하고, 나중 요청은
	 * 409다. FAILED 행은 다음 시도 시각 전이어도 다시 처리한다.</li>
	 * <li>시도 횟수는 이어서 센다.</li>
	 * <li>또 실패하면 그 트랜잭션은 되돌리고 새 트랜잭션에서 남긴다. DEAD 행은 DEAD 그대로(자동 재시도 없음, 다시 알리지 않음), FAILED 행은
	 * 워커와 같은 규칙(다음 시도 시각, {@value InboxRetryPolicy#MAX_ATTEMPTS}번째 실패면 DEAD)이다. 그 실패도 남기지 못하면 행은 그대로이고
	 * 오류를 던진다 (응답 500).</li>
	 * <li>받은 시각보다 늦게 처리하니 그 사이 판정된 날은 배정이 자동 정정한다 (R4 '늦게 처리된 풀이').</li>
	 * <li>준비(잠그기 전)는 요청에 묶인 EntityManager 밖에서 한다 ({@link #prepareOutsideRequest}).</li>
	 * </ul>
	 *
	 * @throws IllegalStateException 다시 처리하다 실패했고 그 실패를 남기지 못함
	 * @throws NotFoundException 없는 행
	 * @throws ConflictException {@value #INBOX_NOT_FAILED}(FAILED·DEAD가 아님), {@value #INBOX_PAYLOAD_PURGED}(14일이 지나 원본을 비움,
	 * R16)
	 */
	public ReprocessOutcome reprocess(long inboxId) {
		Prepared prepared = prepareOutsideRequest(inboxId);
		if (prepared instanceof Prepared.Failed failed) {
			return reprocessFailed(inboxId, failed.claim(), failed.cause());
		}
		@Nullable JsonNode supplement = prepared instanceof Prepared.Ready ready ? ready.supplement() : null;
		AtomicReference<@Nullable Claim> claimed = new AtomicReference<>();
		Reprocessed reprocessed;
		try {
			reprocessed = Objects
				.requireNonNull(this.newTransaction.execute(status -> reprocessLocked(inboxId, supplement, claimed)));
		}
		catch (RuntimeException | StackOverflowError ex) {
			Claim claim = claimed.get();
			if (claim == null) {
				throw ex;
			}
			return reprocessFailed(inboxId, claim, ex);
		}
		return switch (reprocessed) {
			case Reprocessed.Done done -> {
				countRecovered(done.claim(), done.recovered());
				yield done.outcome();
			}
			case Reprocessed.Missing missing -> throw new NotFoundException("수신함 행을 찾을 수 없어요.");
			case Reprocessed.NotRetryable notRetryable -> throw new ConflictException(INBOX_NOT_FAILED,
					"실패한(FAILED)·더 시도하지 않는(DEAD) 행만 다시 처리할 수 있어요. 지금 상태: " + notRetryable.status());
			case Reprocessed.Purged purged -> throw new ConflictException(INBOX_PAYLOAD_PURGED,
					"받은 지 14일이 지나 원본을 지운 행이라 다시 처리할 수 없어요.");
		};
	}

	/** 다시 처리하다(준비 포함) 실패했다. 실패를 남기고 남긴 뒤의 행을 돌려준다. */
	private ReprocessOutcome reprocessFailed(long inboxId, Claim claim, Throwable ex) {
		log.error("웹훅을 다시 처리하다 실패했어요: inbox={}, delivery={}, event={}", inboxId, claim.deliveryId(),
				claim.eventType(), ex);
		if (recordFailure(claim, ex, claim.status() == WebhookInboxStatus.DEAD) == Recorded.UNRECORDED) {
			// 지난 시도 횟수·오류를 이번 결과처럼 돌려주지 않는다. 기록 트랜잭션이 실패하면 오류로 알리던 S15와 같다
			throw new IllegalStateException("다시 처리한 실패를 수신함에 남기지 못했어요: inbox=" + inboxId, ex);
		}
		return Objects.requireNonNull(this.newTransaction.execute(status -> outcomeOf(this.inboxRepository
			.findById(inboxId)
			.orElseThrow(() -> new IllegalStateException("수신함 행이 없어요: " + inboxId)))));
	}

	private Reprocessed reprocessLocked(long inboxId, @Nullable JsonNode supplement,
			AtomicReference<@Nullable Claim> claimed) {
		Optional<WebhookInbox> found = this.inboxRepository.findForUpdate(inboxId);
		if (found.isEmpty()) {
			return new Reprocessed.Missing();
		}
		WebhookInbox inbox = found.get();
		if (inbox.getStatus() != WebhookInboxStatus.FAILED && inbox.getStatus() != WebhookInboxStatus.DEAD) {
			return new Reprocessed.NotRetryable(inbox.getStatus());
		}
		Optional<String> payloadJson = this.inboxRepository.findPayload(inboxId);
		if (payloadJson.isEmpty()) {
			return new Reprocessed.Purged();
		}
		Claim claim = Claim.of(inbox);
		claimed.set(claim);
		Handled handled = handle(inbox, payloadJson.get(), supplement);
		WebhookInbox finished = reload(inboxId);
		markFinished(finished, handled.result(), this.clock.instant());
		log.info("웹훅을 다시 처리했어요: inbox={}, event={}, result={}", inboxId, finished.getEventType(), handled.result());
		return new Reprocessed.Done(outcomeOf(finished), claim, handled.recovered());
	}

	/**
	 * 처리기를 부른 뒤 결과를 남길 행을 다시 읽는다. 처리기의 네이티브 쓰기가 영속성 컨텍스트를 비우면({@code clearAutomatically}) 앞서 읽은
	 * 엔티티는 분리돼 바꿔도 저장되지 않는다 (예: 설치 처리기). 행은 이 트랜잭션이 잠그고 있어 그사이 바뀌지 않는다.
	 */
	private WebhookInbox reload(long inboxId) {
		return this.inboxRepository.findById(inboxId)
			.orElseThrow(() -> new IllegalStateException("잠근 수신함 행이 없어요: " + inboxId));
	}

	/** 소스에 맞는 처리기를 부른다 (머리말 'GitHub가 아닌 소스'). */
	private Handled handle(WebhookInbox inbox, String payloadJson, @Nullable JsonNode supplement) {
		if (inbox.getSource() == WebhookSource.GITHUB) {
			return handleGithub(inbox, payloadJson, supplement);
		}
		InboxDelivery delivery = new InboxDelivery(inbox.getId(), inbox.getDeliveryId(), inbox.getEventType(),
				this.jsonMapper.readTree(payloadJson), inbox.getReceivedAt());
		return new Handled(this.sourceHandlers.handle(inbox.getSource(), delivery), false);
	}

	/**
	 * GitHub 이벤트의 처리기를 부른다. 누락 복구가 요청한 재전송이면 원래 전달 시각과 복구 표시를 넘기고, 재전송 기록을 RECEIVED로 바꾼다 (머리말
	 * '재전송 알아보기').
	 */
	private Handled handleGithub(WebhookInbox inbox, String payloadJson, @Nullable JsonNode supplement) {
		GithubEvent githubEvent = GithubEvent.fromHeader(inbox.getEventType())
			.orElseThrow(() -> new IllegalStateException("처리기가 없는 이벤트예요: " + inbox.getEventType()));
		long inboxId = inbox.getId();
		Instant receivedAt = inbox.getReceivedAt();
		GithubWebhookEvent event = new GithubWebhookEvent(inboxId, inbox.getDeliveryId(), githubEvent,
				this.jsonMapper.readTree(payloadJson), receivedAt)
			.withSupplement(supplement);
		Optional<Redelivery> redelivery = this.redeliveries.findByGuid(inbox.getDeliveryId());
		boolean recovered = redelivery.filter(found -> isRedelivered(found, inbox)).isPresent();
		if (recovered) {
			event = event.recoveredFrom(redelivery.get().originalDeliveredAt());
		}
		HandlingResult result = this.handlers.handle(event);
		boolean newlyReceived = redelivery.isPresent()
				&& this.redeliveries.markReceived(redelivery.get().id(), inboxId, this.clock.instant());
		if (recovered) {
			log.info("누락 복구로 다시 온 웹훅을 원래 전달 시각으로 처리했어요: inbox={}, delivery={}, event={}, deliveredAt={}",
					inboxId, inbox.getDeliveryId(), inbox.getEventType(), redelivery.get().originalDeliveredAt());
		}
		return new Handled(result, recovered && newlyReceived);
	}

	/**
	 * 재전송을 요청한 뒤에 받은 행인지. 원래 전달 시각은 받은 시각보다 앞이어야 한다 (인정 시각이 받은 시각보다 늦어지지 않게). 이벤트가 다르면
	 * 같은 GUID여도 재전송이 아니다.
	 */
	private static boolean isRedelivered(Redelivery redelivery, WebhookInbox inbox) {
		Instant firstRequestedAt = redelivery.firstRequestedAt();
		return firstRequestedAt != null && !firstRequestedAt.isAfter(inbox.getReceivedAt())
				&& redelivery.originalDeliveredAt().isBefore(inbox.getReceivedAt())
				&& redelivery.eventType().equals(inbox.getEventType());
	}

	/** '메운 수' 지표: 재전송을 처음 RECEIVED로 바꾼 처리가 커밋된 뒤 센다. */
	private void countRecovered(Claim claim, boolean recovered) {
		if (recovered) {
			this.metrics.recovered(claim.eventType());
		}
	}

	private static void markFinished(WebhookInbox inbox, HandlingResult result, Instant processedAt) {
		switch (result) {
			case PROCESSED -> inbox.markProcessed(processedAt);
			case IGNORED -> inbox.markIgnored(processedAt);
		}
	}

	/**
	 * 처리 트랜잭션이 롤백된 뒤 실패를 남긴다.
	 *
	 * @param staysDead 관리자가 다시 처리한 DEAD 행이라 DEAD로 남기고 다시 알리지 않는지
	 */
	private Recorded recordFailure(Claim claim, Throwable cause, boolean staysDead) {
		this.metrics.failed(claim.eventType());
		int attempts = claim.attempts() + 1;
		boolean dead = staysDead || this.retryPolicy.isExhausted(attempts);
		Instant failedAt = this.clock.instant();
		Instant nextAttemptAt = dead ? null : this.retryPolicy.nextAttemptAt(failedAt, attempts);
		String error = WebhookInbox.truncateError(WebhookFailureDescription.of(cause));
		WebhookInboxStatus status = dead ? WebhookInboxStatus.DEAD : WebhookInboxStatus.FAILED;
		int updated;
		try {
			updated = Objects.requireNonNull(this.newTransaction.execute(tx -> {
				int recorded = this.inboxRepository.recordFailure(claim.inboxId(), claim.status().name(), claim.attempts(),
						status.name(), nextAttemptAt, error);
				if (recorded > 0 && dead && !staysDead) {
					// 운영 채널 알림은 DEAD와 같은 트랜잭션에서 남긴다 (S24). 하나만 남는 일이 없다.
					this.opsAlerts.dead(claim.inboxId(), claim.deliveryId(), claim.eventType());
				}
				return recorded;
			}));
		}
		catch (RuntimeException ex) {
			log.error("웹훅 처리 실패를 수신함에 남기지 못했어요. 행은 그대로예요 (워커가 고르는 행이면 다음 실행이 다시 가져가요): delivery={}, inbox={}",
					claim.deliveryId(), claim.inboxId(), ex);
			return Recorded.UNRECORDED;
		}
		if (updated == 0) {
			log.warn("롤백한 사이에 다른 처리가 이 행의 결과를 먼저 남겨 실패를 남기지 않았어요: inbox={}", claim.inboxId());
			return Recorded.SUPERSEDED;
		}
		if (!dead) {
			return Recorded.FAILED;
		}
		if (!staysDead) {
			alertDead(claim, attempts, error);
		}
		return Recorded.DEAD;
	}

	/** 커밋한 뒤 남기는 DEAD의 ERROR 로그 한 줄과 지표 (머리말). 운영 채널 알림은 DEAD로 바꾸는 트랜잭션에서 남긴다 (S24). */
	private void alertDead(Claim claim, int attempts, String error) {
		this.metrics.dead(claim.eventType());
		log.error("수신함 행이 DEAD가 됐어요. 더 자동으로 다시 시도하지 않아요. 원인을 고친 뒤 관리자 도구로 다시 처리하세요 "
				+ "(docs/ops/runbooks/webhook-replay.md): inbox={}, delivery={}, event={}, attempts={}, lastError={}",
				claim.inboxId(), claim.deliveryId(), claim.eventType(), attempts, error);
	}

	private static ReprocessOutcome outcomeOf(WebhookInbox inbox) {
		return new ReprocessOutcome(inbox.getId(), inbox.getStatus(), inbox.getAttempts(), inbox.getLastError());
	}

	/** 다시 처리한 뒤의 수신함 행. */
	public record ReprocessOutcome(long inboxId, WebhookInboxStatus status, int attempts, @Nullable String lastError) {
	}

	/** 처리기의 결과와, 재전송을 처음 RECEIVED로 바꿨는지. */
	private record Handled(HandlingResult result, boolean recovered) {
	}

	/** 준비하려고 잠그지 않고 읽은 행과 처리기에 넘길 이벤트. */
	private record PreRead(Claim claim, GithubWebhookEvent event) {
	}

	/** 트랜잭션 밖 준비의 결과. */
	private sealed interface Prepared {

		/** 준비하지 않았다 (머리말). */
		record Skipped() implements Prepared {
		}

		/** 준비했다. 처리기가 덧붙일 값이 없으면 {@code null}이다. */
		record Ready(@Nullable JsonNode supplement) implements Prepared {
		}

		/** 준비가 실패했다. 읽었을 때의 행으로 실패를 남긴다. */
		record Failed(Claim claim, Throwable cause) implements Prepared {
		}

	}

	/** 처리하려고 잠갔을 때의 행. 실패를 남길 때 그사이 바뀌지 않았는지 이것으로 본다. */
	private record Claim(long inboxId, String deliveryId, String eventType, Instant receivedAt,
			WebhookInboxStatus status, int attempts) {

		static Claim of(WebhookInbox inbox) {
			return new Claim(inbox.getId(), inbox.getDeliveryId(), inbox.getEventType(), inbox.getReceivedAt(),
					inbox.getStatus(), inbox.getAttempts());
		}

	}

	/** 처리 트랜잭션의 결과. */
	private sealed interface Processed {

		record Skipped() implements Processed {
		}

		record Dead(Claim claim) implements Processed {
		}

		record Done(Claim claim, HandlingResult result, Instant processedAt, boolean recovered) implements Processed {
		}

	}

	/** 실패를 남긴 결과. */
	private enum Recorded {

		FAILED(InboxOutcome.FAILED), DEAD(InboxOutcome.DEAD), UNRECORDED(InboxOutcome.UNRECORDED),
		SUPERSEDED(InboxOutcome.SKIPPED);

		private final InboxOutcome outcome;

		Recorded(InboxOutcome outcome) {
			this.outcome = outcome;
		}

		InboxOutcome outcome() {
			return this.outcome;
		}

	}

	/** 잠근 행을 본 결과. 거절은 트랜잭션 밖에서 예외로 바꾼다(처리기의 실패와 섞이지 않게). */
	private sealed interface Reprocessed {

		record Done(ReprocessOutcome outcome, Claim claim, boolean recovered) implements Reprocessed {
		}

		record Missing() implements Reprocessed {
		}

		record NotRetryable(WebhookInboxStatus status) implements Reprocessed {
		}

		record Purged() implements Reprocessed {
		}

	}

}
