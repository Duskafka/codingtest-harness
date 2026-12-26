package com.duskafka.studybot.github;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.common.inbox.HandlingResult;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import com.duskafka.studybot.github.inbox.InboxMetrics;
import com.duskafka.studybot.github.inbox.InboxOutcome;
import com.duskafka.studybot.github.inbox.InboxWorker;
import com.duskafka.studybot.github.webhook.GithubWebhookEvent;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * S18 수용 기준: 수신함 워커 (5.3 P2, D21, architecture 6장 ①). 수신은 저장만 하고 202로 답하고, 워커가 처리·재시도하고 한도를 넘으면
 * {@code DEAD}로 둔다.
 *
 * <p>워커 스케줄은 테스트에서 꺼 두고 처리기({@code InboxProcessor})와 워커({@link InboxWorker})를 직접 부른다. 공유 DB에 다른 테스트가 남긴
 * 행이 있을 수 있으니 단언은 이 테스트의 전달 ID로만 한다.
 */
@ExtendWith(OutputCaptureExtension.class)
class InboxWorkerIntegrationTest extends WebhookTestSupport {

	private static final byte[] PUSH = payload("push.json");

	private static final String BOJ_MESSAGE = "[Bronze V] Title: A+B, Time: 0 ms, Memory: 14164 KB -BaekjoonHub";

	private static final String BOJ_FILE = "백준/Bronze/1000. A＋B/A＋B.java";

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final Instant T0 = Instant.parse("2026-11-20T03:00:00Z");

	@Autowired
	private InboxWorker worker;

	@Autowired
	private InboxMetrics inboxMetrics;

	@Autowired
	private MeterRegistry meterRegistry;

	private GithubConnectionRows connections;

	private StudyDayRows studyDays;

	@BeforeEach
	void setUp() {
		connections = new GithubConnectionRows(jdbc);
		studyDays = new StudyDayRows(jdbc);
	}

	// --- 수신은 저장만 ---

	@Test
	@DisplayName("S18: 서명이 맞는 push를 받으면 처리하기 전에 202로 답한다. 행은 RECEIVED이고 처리기는 아직 불리지 않는다")
	void receivingOnlyStoresTheDelivery() {
		clock.setInstant(T0);
		String delivery = newDeliveryId();

		assertThat(sendSignedWithoutProcessing("push", delivery, PUSH)).hasStatus(202);

		InboxRow row = onlyInboxRow(delivery);
		assertThat(row.status()).isEqualTo("RECEIVED");
		assertThat(row.attempts()).isZero();
		assertThat(row.nextAttemptAt()).isNull();
		assertThat(row.processedAt()).isNull();
		assertThat(row.receivedAt()).isEqualTo(T0);
		assertThat(pushCallsFor(delivery)).isEmpty();
	}

	@Test
	@DisplayName("S18: 202 뒤 다른 스레드에서 도는 워커가 행을 처리하고 풀이가 반영된다 (Awaitility)")
	void workerProcessesTheDeliveryAfterTheResponse() throws Exception {
		clock.setInstant(seoul(NOV_21, 9, 0));
		pushHandler.passThrough();
		Pusher pusher = newPusher("s18-async");
		String delivery = newDeliveryId();

		assertThat(sendSignedWithoutProcessing("push", delivery, pushOf(pusher))).hasStatus(202);
		assertThat(onlyInboxRow(delivery).status()).isEqualTo("RECEIVED");
		assertThat(solveRecordCount(pusher)).isZero();

		AtomicBoolean stop = new AtomicBoolean();
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			Future<?> loop = executor.submit(() -> {
				while (!stop.get()) {
					worker.runOnce();
					Thread.sleep(20);
				}
				return null;
			});
			await().atMost(Duration.ofSeconds(20))
				.untilAsserted(() -> assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED"));
			stop.set(true);
			loop.get(10, TimeUnit.SECONDS);
		}
		finally {
			stop.set(true);
			executor.shutdownNow();
		}

		assertThat(solveRecordCount(pusher)).isEqualTo(1);
		assertThat(studyDays.solvedCount(pusher.study().studyId(), pusher.userId(), NOV_21)).isEqualTo(1);
		assertThat(onlyInboxRow(delivery).attempts()).isEqualTo(1);
	}

	@Test
	@DisplayName("S18: 워커 둘이 같은 행을 동시에 가져가려 해도 한 번만 처리한다 (SKIP LOCKED)")
	void twoWorkersProcessARowOnce() throws Exception {
		clock.setInstant(T0);
		String delivery = newDeliveryId();
		CountDownLatch inHandler = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		pushHandler.willDo(event -> {
			inHandler.countDown();
			awaitQuietly(release);
			return HandlingResult.PROCESSED;
		});
		sendSignedWithoutProcessing("push", delivery, PUSH);
		long id = onlyInboxRow(delivery).id();

		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<InboxOutcome> first = executor.submit(() -> inboxProcessor.process(id));
			assertThat(inHandler.await(10, TimeUnit.SECONDS)).isTrue();
			Future<InboxOutcome> second = executor.submit(() -> inboxProcessor.process(id));
			assertThat(second.get(10, TimeUnit.SECONDS)).as("잠긴 행은 건너뛴다").isEqualTo(InboxOutcome.SKIPPED);
			release.countDown();
			assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(InboxOutcome.PROCESSED);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}

		assertThat(pushCallsFor(delivery)).hasSize(1);
		InboxRow row = onlyInboxRow(delivery);
		assertThat(row.status()).isEqualTo("PROCESSED");
		assertThat(row.attempts()).isEqualTo(1);
	}

	@Test
	@DisplayName("S18: 워커 실행 둘이 동시에 돌아도 이 테스트의 행들은 한 번씩만 처리한다")
	void concurrentWorkerRunsProcessEachRowOnce() throws Exception {
		clock.setInstant(T0);
		List<String> deliveries = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			String delivery = newDeliveryId();
			deliveries.add(delivery);
			sendSignedWithoutProcessing("push", delivery, PUSH);
		}
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			List<Future<?>> runs = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				runs.add(executor.submit(() -> {
					go.await();
					// 공유 DB에 남은 다른 행이 앞에 있을 수 있어, 이 테스트의 행이 다 처리될 때까지 돈다.
					for (int round = 0; round < 50 && !allProcessed(deliveries); round++) {
						worker.runOnce();
					}
					return null;
				}));
			}
			go.countDown();
			for (Future<?> run : runs) {
				run.get(60, TimeUnit.SECONDS);
			}
		}
		finally {
			executor.shutdownNow();
		}

		assertThat(deliveries).allSatisfy(delivery -> {
			assertThat(pushCallsFor(delivery)).hasSize(1);
			assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
			assertThat(onlyInboxRow(delivery).attempts()).isEqualTo(1);
		});
	}

	@Test
	@DisplayName("S18: 처리할 행이 한 묶음(10행)보다 많으면 한 번 돌 때 묶음이 꽉 차는 동안 다음 묶음을 이어서 처리한다 (측정 뒤 사람이 정함, 2026-12-19)")
	void drainTakesTheNextBatchWhileBatchesAreFull() {
		clock.setInstant(T0);
		List<String> deliveries = new ArrayList<>();
		for (int i = 0; i < 15; i++) {
			String delivery = newDeliveryId();
			deliveries.add(delivery);
			sendSignedWithoutProcessing("push", delivery, PUSH);
		}

		worker.drain();

		assertThat(deliveries).allSatisfy(delivery -> {
			assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
			assertThat(pushCallsFor(delivery)).hasSize(1);
		});
	}

	// --- 처리 중 재시작 ---

	@Test
	@DisplayName("S18: 처리 중 서버가 죽어 트랜잭션이 끝나지 않으면 행은 RECEIVED로 남고, 다시 처리하면 풀이는 한 번만 남는다")
	void crashDuringProcessingLeavesTheRowForTheNextRun() {
		clock.setInstant(seoul(NOV_21, 9, 0));
		Pusher pusher = newPusher("s18-crash");
		String delivery = newDeliveryId();
		AtomicInteger calls = new AtomicInteger();
		pushHandler.willDo(event -> {
			HandlingResult result = pushHandler.delegate(event);
			if (calls.incrementAndGet() == 1) {
				// 풀이 기록을 쓴 뒤, 커밋 전에 프로세스가 죽은 것처럼 실패도 남기지 못하고 끝난다.
				throw new SimulatedCrash();
			}
			return result;
		});
		sendSignedWithoutProcessing("push", delivery, pushOf(pusher));
		long id = onlyInboxRow(delivery).id();

		assertThatThrownBy(() -> inboxProcessor.process(id)).isInstanceOf(SimulatedCrash.class);

		InboxRow afterCrash = onlyInboxRow(delivery);
		assertThat(afterCrash.status()).isEqualTo("RECEIVED");
		assertThat(afterCrash.attempts()).isZero();
		assertThat(solveRecordCount(pusher)).as("커밋 전이라 풀이 기록도 롤백").isZero();

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.PROCESSED);

		assertThat(solveRecordCount(pusher)).isEqualTo(1);
		assertThat(studyDays.solvedCount(pusher.study().studyId(), pusher.userId(), NOV_21)).isEqualTo(1);
		assertThat(onlyInboxRow(delivery).attempts()).isEqualTo(1);
	}

	// --- 재시도와 DEAD ---

	@Test
	@DisplayName("S18: 실패하면 FAILED·attempts 1이고 30초 뒤로 다음 시도 시각을 정한다. 그 전에는 가져가지 않는다")
	void failureSchedulesARetry() {
		clock.setInstant(T0);
		pushHandler.willDo(event -> {
			throw new IllegalStateException("일시 실패");
		});
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		long id = onlyInboxRow(delivery).id();

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.FAILED);

		InboxRow failed = onlyInboxRow(delivery);
		assertThat(failed.status()).isEqualTo("FAILED");
		assertThat(failed.attempts()).isEqualTo(1);
		assertThat(failed.nextAttemptAt()).isEqualTo(T0.plusSeconds(30));
		assertThat(failed.lastError()).isEqualTo("java.lang.IllegalStateException");
		assertThat(failed.processedAt()).isNull();

		clock.setInstant(T0.plusSeconds(29));
		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.SKIPPED);
		assertThat(pushCallsFor(delivery)).hasSize(1);
	}

	@Test
	@DisplayName("S18 후속: 처리하다 스택이 넘친 행은 실패로 남아 나중에 다시 하고, 뒤의 행을 막지 않는다")
	void stackOverflowIsRecordedAsAFailureAndDoesNotBlockTheQueue() {
		clock.setInstant(T0);
		String overflowing = newDeliveryId();
		String next = newDeliveryId();
		pushHandler.willDo(event -> {
			if (event.deliveryId().equals(overflowing)) {
				throw new StackOverflowError();
			}
			return HandlingResult.PROCESSED;
		});
		sendSignedWithoutProcessing("push", overflowing, PUSH);
		sendSignedWithoutProcessing("push", next, PUSH);

		worker.drain();

		InboxRow failed = onlyInboxRow(overflowing);
		assertThat(failed.status()).isEqualTo("FAILED");
		assertThat(failed.attempts()).isEqualTo(1);
		assertThat(failed.nextAttemptAt()).isEqualTo(T0.plusSeconds(30));
		assertThat(failed.lastError()).isEqualTo("java.lang.StackOverflowError");
		assertThat(onlyInboxRow(next).status()).isEqualTo("PROCESSED");
	}

	@Test
	@DisplayName("S18 후속: 처리하기 전의 준비에서 스택이 넘쳐도 실패로 남는다 (워커, 관리자 재처리)")
	void stackOverflowWhilePreparingIsRecorded() {
		clock.setInstant(T0);
		pushHandler.willFailToPrepare(new StackOverflowError());
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		long id = onlyInboxRow(delivery).id();

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.FAILED);
		assertThat(onlyInboxRow(delivery)).satisfies(row -> {
			assertThat(row.attempts()).isEqualTo(1);
			assertThat(row.lastError()).isEqualTo("java.lang.StackOverflowError");
		});

		assertThat(inboxProcessor.reprocess(id).status().name()).isEqualTo("FAILED");
		assertThat(onlyInboxRow(delivery).attempts()).isEqualTo(2);
		assertThat(pushCallsFor(delivery)).isEmpty();
	}

	@Test
	@DisplayName("S18 후속: 관리자가 다시 처리하다 스택이 넘쳐도 실패로 남는다")
	void stackOverflowWhileReprocessingIsRecorded() {
		clock.setInstant(T0);
		pushHandler.willDo(event -> {
			throw new StackOverflowError();
		});
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		long id = onlyInboxRow(delivery).id();
		jdbc.sql("update studybot.webhook_inbox set status = 'DEAD', attempts = 6 where id = :id").param("id", id).update();

		assertThat(inboxProcessor.reprocess(id).status().name()).isEqualTo("DEAD");

		InboxRow row = onlyInboxRow(delivery);
		assertThat(row.attempts()).isEqualTo(7);
		assertThat(row.lastError()).isEqualTo("java.lang.StackOverflowError");
	}

	@Test
	@DisplayName("S18: 다음 시도 시각이 지난 FAILED 행을 다시 처리해 성공하면 PROCESSED가 되고 다음 시도 시각과 오류를 지운다")
	void dueFailedRowIsRetried() {
		clock.setInstant(T0);
		AtomicInteger calls = new AtomicInteger();
		pushHandler.willDo(event -> {
			if (calls.incrementAndGet() == 1) {
				throw new IllegalStateException("일시 실패");
			}
			return HandlingResult.PROCESSED;
		});
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		long id = onlyInboxRow(delivery).id();
		inboxProcessor.process(id);

		clock.setInstant(T0.plusSeconds(30));
		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.PROCESSED);

		InboxRow row = onlyInboxRow(delivery);
		assertThat(row.status()).isEqualTo("PROCESSED");
		assertThat(row.attempts()).isEqualTo(2);
		assertThat(row.nextAttemptAt()).isNull();
		assertThat(row.lastError()).isNull();
		assertThat(row.processedAt()).isEqualTo(T0.plusSeconds(30));
		assertThat(pushCallsFor(delivery)).extracting(GithubWebhookEvent::receivedAt).containsOnly(T0);
	}

	@Test
	@DisplayName("S18: 실패할 때마다 30초·1분·2분·4분·8분 뒤에 다시 시도하고, 6번째 실패(재시도 5회 초과)에 DEAD가 된다. DEAD는 다시 가져가지 않는다")
	void retriesBackOffExponentiallyThenDie(CapturedOutput output) {
		clock.setInstant(T0);
		pushHandler.willDo(event -> {
			throw new IllegalStateException("계속 실패");
		});
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		long id = onlyInboxRow(delivery).id();
		double deadBefore = deadCount();

		List<Duration> backoffs = List.of(Duration.ofSeconds(30), Duration.ofMinutes(1), Duration.ofMinutes(2),
				Duration.ofMinutes(4), Duration.ofMinutes(8));
		for (int attempt = 1; attempt <= 5; attempt++) {
			assertThat(inboxProcessor.process(id)).as("시도 %d", attempt).isEqualTo(InboxOutcome.FAILED);
			InboxRow row = onlyInboxRow(delivery);
			assertThat(row.attempts()).isEqualTo(attempt);
			assertThat(row.nextAttemptAt()).as("시도 %d 뒤", attempt).isEqualTo(clock.instant().plus(backoffs.get(attempt - 1)));
			clock.setInstant(row.nextAttemptAt());
		}

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.DEAD);

		InboxRow dead = onlyInboxRow(delivery);
		assertThat(dead.status()).isEqualTo("DEAD");
		assertThat(dead.attempts()).isEqualTo(6);
		assertThat(dead.nextAttemptAt()).isNull();
		assertThat(dead.lastError()).isEqualTo("java.lang.IllegalStateException");
		assertThat(deadCount() - deadBefore).as("DEAD 지표").isEqualTo(1.0);
		assertThat(occurrences(output.getOut(), "ERROR.*수신함 행이 DEAD가 됐어요.*inbox=" + id + "\\b")).as("DEAD 알림 한 번")
			.isEqualTo(1);

		clock.advance(Duration.ofDays(1));
		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.SKIPPED);
		assertThat(pushCallsFor(delivery)).hasSize(6);
		assertThat(occurrences(output.getOut(), "ERROR.*수신함 행이 DEAD가 됐어요.*inbox=" + id + "\\b")).isEqualTo(1);
	}

	@Test
	@DisplayName("S18: 실패를 남기는 중에 DB가 끊기면 행은 RECEIVED로 남고, 다음 실행이 다시 처리한다")
	void unrecordedFailureIsRetriedByTheNextRun() {
		clock.setInstant(T0);
		AtomicInteger calls = new AtomicInteger();
		pushHandler.willDo(event -> {
			if (calls.incrementAndGet() == 1) {
				databaseOutage.start();
				throw new IllegalStateException("처리 중 DB 장애");
			}
			return HandlingResult.PROCESSED;
		});
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		long id = onlyInboxRow(delivery).id();

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.UNRECORDED);
		databaseOutage.stop();
		InboxRow left = onlyInboxRow(delivery);
		assertThat(left.status()).isEqualTo("RECEIVED");
		assertThat(left.attempts()).isZero();

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.PROCESSED);
		assertThat(onlyInboxRow(delivery).attempts()).isEqualTo(1);
	}

	@Test
	@DisplayName("S18: 관리자 재처리가 또 실패하고 그 실패도 남기지 못하면 지난 결과를 돌려주지 않고 오류를 낸다")
	void unrecordedReprocessFailureIsAnError() {
		clock.setInstant(T0);
		pushHandler.willDo(event -> {
			throw new IllegalStateException("첫 실패");
		});
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		long id = onlyInboxRow(delivery).id();
		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.FAILED);
		pushHandler.willDo(event -> {
			databaseOutage.failNextConnections(1);
			throw new IllegalStateException("다시 처리해도 실패");
		});

		assertThatThrownBy(() -> inboxProcessor.reprocess(id)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("inbox=" + id);

		InboxRow left = onlyInboxRow(delivery);
		assertThat(left.status()).isEqualTo("FAILED");
		assertThat(left.attempts()).as("이번 실패는 남지 않았다").isEqualTo(1);
		assertThat(pushCallsFor(delivery)).hasSize(2);
	}

	@Test
	@DisplayName("S18: 처리했거나 무시한 행은 다시 가져가지 않는다")
	void finishedRowsAreNotPickedAgain() {
		clock.setInstant(T0);
		String processed = newDeliveryId();
		String ignored = newDeliveryId();
		sendSignedWithoutProcessing("push", processed, PUSH);
		inboxProcessor.process(onlyInboxRow(processed).id());
		pushHandler.willDo(event -> HandlingResult.IGNORED);
		sendSignedWithoutProcessing("push", ignored, PUSH);
		inboxProcessor.process(onlyInboxRow(ignored).id());

		assertThat(inboxProcessor.process(onlyInboxRow(processed).id())).isEqualTo(InboxOutcome.SKIPPED);
		assertThat(inboxProcessor.process(onlyInboxRow(ignored).id())).isEqualTo(InboxOutcome.SKIPPED);
		assertThat(onlyInboxRow(ignored).status()).isEqualTo("IGNORED");
		assertThat(pushCallsFor(processed)).hasSize(1);
		assertThat(pushCallsFor(ignored)).hasSize(1);
	}

	@Test
	@DisplayName("S18: 처리를 기다리는 행의 원본이 이미 지워졌으면(14일) 처리할 수 없어 DEAD로 둔다")
	void pendingRowWithPurgedPayloadDies() {
		clock.setInstant(T0);
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		long id = onlyInboxRow(delivery).id();
		jdbc.sql("update studybot.webhook_inbox set payload = null where id = :id").param("id", id).update();

		assertThat(inboxProcessor.process(id)).isEqualTo(InboxOutcome.DEAD);

		InboxRow row = onlyInboxRow(delivery);
		assertThat(row.status()).isEqualTo("DEAD");
		assertThat(row.attempts()).isEqualTo(1);
		assertThat(row.lastError()).contains("원본");
		assertThat(pushCallsFor(delivery)).isEmpty();
	}

	// --- 지표 ---

	@Test
	@DisplayName("S18: 처리 지연(처리한 시각 − 받은 시각)을 타이머로, 처리 결과를 카운터로 낸다")
	void processingDelayAndResultsAreMeasured() {
		clock.setInstant(T0);
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		Timer delay = meterRegistry.get("studybot.webhook.inbox.delay").timer();
		long countBefore = delay.count();
		double totalBefore = delay.totalTime(TimeUnit.MILLISECONDS);
		double processedBefore = counter("studybot.webhook.inbox.processed", "event", "push", "result", "PROCESSED");

		clock.advance(Duration.ofSeconds(5));
		inboxProcessor.process(onlyInboxRow(delivery).id());

		assertThat(delay.count() - countBefore).isEqualTo(1);
		assertThat(delay.totalTime(TimeUnit.MILLISECONDS) - totalBefore).isEqualTo(5000.0);
		assertThat(counter("studybot.webhook.inbox.processed", "event", "push", "result", "PROCESSED") - processedBefore)
			.isEqualTo(1.0);
	}

	@Test
	@DisplayName("S18: 실패 횟수를 카운터로 내고, 대기·FAILED·DEAD 행 수를 게이지로 낸다")
	void failuresAndRowCountsAreMeasured() {
		clock.setInstant(T0);
		pushHandler.willDo(event -> {
			throw new IllegalStateException("실패");
		});
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, PUSH);
		double failedBefore = counter("studybot.webhook.inbox.failed", "event", "push");

		inboxProcessor.process(onlyInboxRow(delivery).id());
		inboxMetrics.refreshRowCounts();

		assertThat(counter("studybot.webhook.inbox.failed", "event", "push") - failedBefore).isEqualTo(1.0);
		for (String status : List.of("RECEIVED", "FAILED", "DEAD")) {
			Gauge gauge = meterRegistry.get("studybot.webhook.inbox.rows").tag("status", status).gauge();
			assertThat(gauge.value()).as(status).isEqualTo((double) rowsWithStatus(status));
		}
	}

	// --- 도우미 ---

	private boolean allProcessed(List<String> deliveries) {
		return deliveries.stream().allMatch(delivery -> "PROCESSED".equals(onlyInboxRow(delivery).status()));
	}

	private List<GithubWebhookEvent> pushCallsFor(String delivery) {
		return pushHandler.calls().stream().filter(event -> event.deliveryId().equals(delivery)).toList();
	}

	private double deadCount() {
		Counter counter = meterRegistry.find("studybot.webhook.inbox.dead").tag("event", "push").counter();
		return counter == null ? 0 : counter.count();
	}

	private double counter(String name, String... tags) {
		Counter counter = meterRegistry.find(name).tags(tags).counter();
		return counter == null ? 0 : counter.count();
	}

	private long rowsWithStatus(String status) {
		return jdbc.sql("select count(*) from studybot.webhook_inbox where status = :status")
			.param("status", status)
			.query(Long.class)
			.single();
	}

	private static int occurrences(String text, String regex) {
		Matcher matcher = Pattern.compile(regex).matcher(text);
		int count = 0;
		while (matcher.find()) {
			count++;
		}
		return count;
	}

	private Pusher newPusher(String login) {
		TestUser user = connections.newUser(login, clock.instant());
		long installationId = connections.insertLinkedInstallation(user, clock.instant());
		long repoId = GithubConnectionRows.newRepoId();
		connections.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE", clock.instant());
		return new Pusher(user.id(), repoId, studyDays.standardStudy(user.id()));
	}

	private static byte[] pushOf(Pusher pusher) {
		return PushPayloads.push(pusher.repoId(), PushPayloads.MAIN, List.of(Commit.adding(BOJ_MESSAGE, BOJ_FILE)));
	}

	private long solveRecordCount(Pusher pusher) {
		return jdbc.sql("select count(*) from studybot.solve_records where user_id = :userId")
			.param("userId", pusher.userId())
			.query(Long.class)
			.single();
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("놓아 주라는 신호가 오지 않았다");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private record Pusher(long userId, long repoId, TestStudy study) {
	}

	/** 처리 중 프로세스가 죽은 것을 흉내 낸다. {@link RuntimeException}이 아니라 처리기가 실패로 남기지 않는다. */
	private static final class SimulatedCrash extends Error {

		SimulatedCrash() {
			super("테스트: 처리 중 서버가 죽음");
		}

	}

}
