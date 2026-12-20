package com.duskafka.studybot.github;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.github.GithubApiStub.Delivery;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import com.duskafka.studybot.github.recovery.RecoveryRun;
import com.duskafka.studybot.github.recovery.WebhookRecoveryJob;
import com.duskafka.studybot.github.recovery.WebhookRecoverySchedule;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.StudyDaySolveRow;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * S19 수용 기준: 웹훅 누락 복구 (5.14 처리 순서 1, R3·R4). 웹훅 하나를 일부러 버리고(우리 서버에 보내지 않고 GitHub 전달 목록에는 실패로
 * 둠) 복구 작업이 재전송을 요청하게 한 뒤, GitHub가 같은 GUID로 다시 보내는 것을 실제 수신({@code POST /webhooks/github})으로 흉내 낸다.
 * GitHub API는 {@link GithubApiStub}가 흉내 낸다.
 *
 * <p>스터디는 {@link StudyDayRows#standardStudy}: 서울, 기준 시각 00:00, 유예 30분, 목표 1문제, 1기 11-01~11-28. 11-20의 판정 시각은
 * 11-21 00:40이다 (R9).
 *
 * <p>사람이 정함 (2026-12-20 S19 세션): 재전송 기록·확인 지점은 새 테이블 둘, GUID당 3번까지, 처음 3일·이후 확인 지점 5분 앞부터, 수신함에
 * 이미 그 GUID가 있으면 요청하지 않음, 지표는 요청 수 + 메운 수.
 */
@ExtendWith(OutputCaptureExtension.class)
class WebhookRecoveryIntegrationTest extends WebhookTestSupport {

	private static final String BOJ_MESSAGE = "[Bronze V] Title: A+B, Time: 0 ms, Memory: 14164 KB -BaekjoonHub";

	private static final String BOJ_FILE = "백준/Bronze/1000. A＋B/A＋B.java";

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final Instant JUDGE_AT = seoul(NOV_21, 0, 40);

	private static final AtomicLong NEXT_GITHUB_DELIVERY_ID = new AtomicLong(60_000_000_000L);

	private static final String REQUESTS = "studybot.webhook.recovery.requests";

	private static final String RECOVERED = "studybot.webhook.recovery.recovered";

	private static final String GAVE_UP = "studybot.webhook.recovery.gave_up";

	private static final String RUNS = "studybot.webhook.recovery.runs";

	@Autowired
	private WebhookRecoveryJob job;

	@Autowired
	private WebhookRecoverySchedule schedule;

	@Autowired
	private DailyJudgmentBatch judgmentBatch;

	@Autowired
	private MeterRegistry meterRegistry;

	private GithubConnectionRows connections;

	private StudyDayRows studyDays;

	/** 테스트가 직접 넣은 수신함 행. 끝나면 지운다 (다른 테스트의 워커·지표에 섞이지 않게). */
	private final List<Long> insertedInboxIds = new ArrayList<>();

	@BeforeEach
	void setUp() {
		pushHandler.passThrough();
		connections = new GithubConnectionRows(jdbc);
		studyDays = new StudyDayRows(jdbc);
		GithubApiStub.reset();
		cleanRecoveryRows();
	}

	@AfterEach
	void tearDown() {
		GithubApiStub.reset();
		cleanRecoveryRows();
		for (Long inboxId : insertedInboxIds) {
			jdbc.sql("delete from studybot.webhook_inbox where id = :id").param("id", inboxId).update();
		}
		insertedInboxIds.clear();
	}

	// --- 버린 웹훅을 메운다 ---

	@Test
	@DisplayName("S19: 웹훅 하나를 버리면(전달 목록에 실패) 재전송을 요청하고, 다시 온 전달(같은 GUID)로 풀이가 원래 전달 시각·RECOVERY로 반영된다")
	void droppedPushIsRedeliveredAndRecordedAtOriginalTime() {
		Pusher pusher = newPusher("s19-dropped");
		Dropped dropped = drop(pusher, seoul(NOV_20, 21, 0));
		double acceptedBefore = counter(REQUESTS, "result", "accepted");
		double recoveredBefore = counter(RECOVERED, "event", "push");

		clock.setInstant(seoul(NOV_20, 21, 4));
		RecoveryRun run = job.run();

		assertThat(run.listed()).isTrue();
		assertThat(run.accepted()).isEqualTo(1);
		assertThat(GithubApiStub.redeliverRequests(dropped.githubDeliveryId())).singleElement()
			.satisfies(request -> assertThat(request.getHeader("Authorization")).startsWith("Bearer "));
		assertThat(redelivery(dropped.guid()).orElseThrow().status()).isEqualTo("REQUESTED");
		assertThat(solveRows(pusher)).as("재전송 작업은 직접 처리하지 않는다").isEmpty();

		clock.setInstant(seoul(NOV_20, 21, 5));
		redeliver(dropped);

		InboxRow inbox = onlyInboxRow(dropped.guid());
		assertThat(inbox.status()).isEqualTo("PROCESSED");
		assertThat(inbox.receivedAt()).as("수신함에는 재전송이 온 시각").isEqualTo(seoul(NOV_20, 21, 5));
		assertThat(solveRows(pusher)).singleElement().satisfies(solve -> {
			assertThat(solve.source()).isEqualTo("RECOVERY");
			assertThat(solve.receivedAt()).as("인정 시각은 원래 전달 시각 (R3)").isEqualTo(seoul(NOV_20, 21, 0));
		});
		assertThat(daysOf(pusher)).containsExactly(NOV_20);
		RedeliveryRow received = redelivery(dropped.guid()).orElseThrow();
		assertThat(received.status()).isEqualTo("RECEIVED");
		assertThat(received.receivedInboxId()).isEqualTo(inbox.id());
		assertThat(counter(REQUESTS, "result", "accepted") - acceptedBefore).isEqualTo(1.0);
		assertThat(counter(RECOVERED, "event", "push") - recoveredBefore).as("메운 수 (10.2 누락률)").isEqualTo(1.0);
	}

	@Test
	@DisplayName("S19: 유예 끝 직전(00:29) push의 첫 전달이 실패하고 재전송이 유예가 끝난 뒤·전날 판정 전(00:35)에 오면 풀이는 전날로 간다")
	void graceEdgeRedeliveryBeforeJudgmentGoesToPreviousDay() {
		Pusher pusher = newPusher("s19-grace");
		Dropped dropped = drop(pusher, seoul(NOV_21, 0, 29));
		clock.setInstant(seoul(NOV_21, 0, 34));
		job.run();

		clock.setInstant(seoul(NOV_21, 0, 35));
		redeliver(dropped);

		assertThat(solveRows(pusher)).singleElement().satisfies(solve -> {
			assertThat(solve.source()).isEqualTo("RECOVERY");
			assertThat(solve.receivedAt()).isEqualTo(seoul(NOV_21, 0, 29));
		});
		assertThat(daysOf(pusher)).containsExactly(NOV_20);
		clock.setInstant(JUDGE_AT);
		judgmentBatch.judgeStudy(pusher.study().studyId());
		assertThat(memberDay(pusher, NOV_20).result()).isEqualTo("SUCCESS");
		assertThat(memberDay(pusher, NOV_20).resultSource()).isEqualTo("BATCH");
	}

	@Test
	@DisplayName("S19: 같은 경우에 재전송이 전날 판정(00:40, 실패) 뒤 00:50에 오면 풀이는 전날로 가고 전날이 다시 판정된다 (R4 '늦게 처리된 풀이')")
	void graceEdgeRedeliveryAfterFailedJudgmentCorrectsPreviousDay() {
		Pusher pusher = newPusher("s19-grace-fail");
		Dropped dropped = drop(pusher, seoul(NOV_21, 0, 29));
		clock.setInstant(JUDGE_AT);
		judgmentBatch.judgeStudy(pusher.study().studyId());
		assertThat(memberDay(pusher, NOV_20).result()).isEqualTo("FAIL");

		clock.setInstant(seoul(NOV_21, 0, 49));
		job.run();
		clock.setInstant(seoul(NOV_21, 0, 50));
		redeliver(dropped);

		MemberDayRow corrected = memberDay(pusher, NOV_20);
		assertThat(corrected.result()).isEqualTo("SUCCESS");
		assertThat(corrected.resultSource()).isEqualTo("LATE_SOLVE");
		assertThat(corrected.judgedAt()).as("판정 시각은 그대로").isEqualTo(JUDGE_AT);
		assertThat(daysOf(pusher)).containsExactly(NOV_20);
		assertThat(solveRows(pusher)).singleElement().satisfies(solve -> {
			assertThat(solve.source()).isEqualTo("RECOVERY");
			assertThat(solve.receivedAt()).isEqualTo(seoul(NOV_21, 0, 29));
		});
	}

	@Test
	@DisplayName("S19: 23:59(그날 본 구간)의 원래 전달이 실패하고 재전송이 그날 판정 뒤에 오면 풀이는 그날로 가고 그날이 다시 판정된다")
	void mainSectionRedeliveryAfterJudgmentCorrectsThatDay() {
		Pusher pusher = newPusher("s19-main");
		Dropped dropped = drop(pusher, seoul(NOV_20, 23, 59));
		clock.setInstant(JUDGE_AT);
		judgmentBatch.judgeStudy(pusher.study().studyId());
		assertThat(memberDay(pusher, NOV_20).result()).isEqualTo("FAIL");

		clock.setInstant(seoul(NOV_21, 0, 49));
		job.run();
		clock.setInstant(seoul(NOV_21, 0, 50));
		redeliver(dropped);

		MemberDayRow corrected = memberDay(pusher, NOV_20);
		assertThat(corrected.result()).isEqualTo("SUCCESS");
		assertThat(corrected.resultSource()).isEqualTo("LATE_SOLVE");
		assertThat(corrected.judgedAt()).isEqualTo(JUDGE_AT);
		assertThat(daysOf(pusher)).containsExactly(NOV_20);
		assertThat(solveRows(pusher)).singleElement().satisfies(solve -> {
			assertThat(solve.source()).isEqualTo("RECOVERY");
			assertThat(solve.receivedAt()).isEqualTo(seoul(NOV_20, 23, 59));
		});
	}

	@Test
	@DisplayName("S19: 원래 전달 시각에 멤버였으면 재전송을 처리하기 전에 탈퇴해도 센다 (인정 시각의 멤버십, R4·R14)")
	void membershipAtOriginalTimeCountsAfterLeaving() {
		Pusher pusher = newPusher("s19-left");
		Dropped dropped = drop(pusher, seoul(NOV_20, 21, 0));
		studyDays.leave(pusher.study().membershipId(), seoul(NOV_20, 21, 10));

		clock.setInstant(seoul(NOV_20, 21, 19));
		job.run();
		clock.setInstant(seoul(NOV_20, 21, 20));
		redeliver(dropped);

		assertThat(daysOf(pusher)).containsExactly(NOV_20);
	}

	@Test
	@DisplayName("S19: 다시 온 전달이 또 와도 풀이는 하나다 (T2와 같은 조건: 같은 전달 ID). 메운 수도 한 번만 센다")
	void sameRedeliveryTwiceRecordsOneSolve() {
		Pusher pusher = newPusher("s19-twice");
		Dropped dropped = drop(pusher, seoul(NOV_20, 21, 0));
		clock.setInstant(seoul(NOV_20, 21, 4));
		job.run();
		double recoveredBefore = counter(RECOVERED, "event", "push");

		clock.setInstant(seoul(NOV_20, 21, 5));
		redeliver(dropped);
		clock.setInstant(seoul(NOV_20, 21, 6));
		assertThat(sendSigned("push", dropped.guid(), dropped.body())).as("이미 받은 전달 (T2)").hasStatus(200);

		assertThat(inboxRows(dropped.guid())).hasSize(1);
		assertThat(solveRows(pusher)).hasSize(1);
		assertThat(counter(RECOVERED, "event", "push") - recoveredBefore).isEqualTo(1.0);
	}

	@Test
	@DisplayName("S19: 다시 온 전달의 처리가 실패해(FAILED) 다음 시도에서 처리돼도 원래 전달 시각·RECOVERY로 남는다")
	void redeliveryProcessingFailureIsRetriedAsRecovery() {
		Pusher pusher = newPusher("s19-retry-processing");
		Dropped dropped = drop(pusher, seoul(NOV_20, 21, 0));
		clock.setInstant(seoul(NOV_20, 21, 4));
		job.run();
		studyDayAssignment.willThrow(new IllegalStateException("테스트: 배정 실패"));

		clock.setInstant(seoul(NOV_20, 21, 5));
		redeliver(dropped);
		InboxRow failed = onlyInboxRow(dropped.guid());
		assertThat(failed.status()).isEqualTo("FAILED");
		assertThat(redelivery(dropped.guid()).orElseThrow().status()).as("처리와 함께 롤백").isEqualTo("REQUESTED");

		studyDayAssignment.reset();
		clock.setInstant(Objects.requireNonNull(failed.nextAttemptAt()));
		inboxProcessor.process(failed.id());

		assertThat(onlyInboxRow(dropped.guid()).status()).isEqualTo("PROCESSED");
		assertThat(solveRows(pusher)).singleElement().satisfies(solve -> {
			assertThat(solve.source()).isEqualTo("RECOVERY");
			assertThat(solve.receivedAt()).isEqualTo(seoul(NOV_20, 21, 0));
		});
		assertThat(redelivery(dropped.guid()).orElseThrow().status()).isEqualTo("RECEIVED");
	}

	@Test
	@DisplayName("S19: 우리가 이미 받은 전달은 GitHub 목록에 실패로 남아도(응답만 늦음) 재전송을 요청하지 않는다")
	void deliveryAlreadyInInboxIsNotRequested() {
		Pusher pusher = newPusher("s19-received");
		String guid = newDeliveryId();
		long githubDeliveryId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		clock.setInstant(seoul(NOV_20, 21, 0));
		assertThat(sendSigned("push", guid, pushBody(pusher))).hasStatus(202);
		GithubApiStub.stubDeliveries(new Delivery(githubDeliveryId, guid, seoul(NOV_20, 21, 0), false,
				"timed out", 0, "push"));
		GithubApiStub.stubRedeliver(githubDeliveryId, 202);

		clock.setInstant(seoul(NOV_20, 21, 4));
		RecoveryRun run = job.run();

		assertThat(run.listed()).isTrue();
		assertThat(GithubApiStub.redeliverRequests()).isEmpty();
		assertThat(redelivery(guid)).isEmpty();
		assertThat(solveRows(pusher)).singleElement().satisfies(solve -> assertThat(solve.source()).isEqualTo("GITHUB"));
	}

	@Test
	@DisplayName("S19: 성공한 전달(OK)과 성공한 재전송이 있는 GUID는 요청하지 않는다")
	void succeededDeliveriesAreNotRequested() {
		Instant now = seoul(NOV_20, 21, 4);
		long okId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		long redeliveredId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		String redeliveredGuid = newDeliveryId();
		GithubApiStub.stubDeliveries(
				Delivery.okRedelivery(NEXT_GITHUB_DELIVERY_ID.incrementAndGet(), redeliveredGuid, now.minusSeconds(60)),
				Delivery.ok(okId, newDeliveryId(), now.minusSeconds(120)),
				Delivery.failed(redeliveredId, redeliveredGuid, now.minusSeconds(180)));
		clock.setInstant(now);

		job.run();

		assertThat(GithubApiStub.redeliverRequests()).isEmpty();
	}

	@Test
	@DisplayName("S19: 3일이 지난 실패 전달은 재전송을 요청하지 않는다 (3일 안의 것은 요청한다)")
	void deliveryOlderThanThreeDaysIsNotRequested() {
		Instant now = seoul(NOV_20, 21, 4);
		long recentId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		long expiredId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		GithubApiStub.stubDeliveries(
				Delivery.failed(recentId, newDeliveryId(), now.minus(Duration.ofDays(3)).plus(Duration.ofMinutes(10))),
				Delivery.failed(expiredId, newDeliveryId(), now.minus(Duration.ofDays(3)).minus(Duration.ofMinutes(1))));
		GithubApiStub.stubRedeliver(recentId, 202);
		GithubApiStub.stubRedeliver(expiredId, 202);
		clock.setInstant(now);

		job.run();

		assertThat(GithubApiStub.redeliverRequests(recentId)).hasSize(1);
		assertThat(GithubApiStub.redeliverRequests(expiredId)).isEmpty();
	}

	// --- 겹친 실행 ---

	@Test
	@DisplayName("S19: 작업이 두 서버에서 겹쳐 돌아도(ShedLock) 둘째 실행은 아무것도 하지 않고, 같은 전달을 두 번 요청하지 않는다")
	void overlappingScheduledRunsRequestOnce() throws Exception {
		deleteLock();
		Dropped dropped = drop(newPusher("s19-shedlock"), seoul(NOV_20, 21, 0));
		clock.setInstant(seoul(NOV_20, 21, 4));
		CountDownLatch inRequest = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		GithubApiStub.beforeNextRedeliverResponse(() -> {
			inRequest.countDown();
			awaitRelease(release);
		});
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			Future<?> first = executor.submit(schedule::runScheduled);
			assertThat(inRequest.await(30, TimeUnit.SECONDS)).isTrue();

			schedule.runScheduled();

			assertThat(GithubApiStub.deliveriesRequests()).as("둘째 실행은 목록도 읽지 않았다").hasSize(1);
			release.countDown();
			first.get(30, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
			deleteLock();
		}
		assertThat(GithubApiStub.redeliverRequests(dropped.githubDeliveryId())).hasSize(1);
	}

	@Test
	@DisplayName("S19: 잠금 없이 작업 두 번이 겹쳐도(잠금이 풀린 뒤 등) 요청 기록을 먼저 잡은 쪽만 요청한다")
	void overlappingJobRunsRequestOnce() throws Exception {
		Dropped dropped = drop(newPusher("s19-overlap"), seoul(NOV_20, 21, 0));
		clock.setInstant(seoul(NOV_20, 21, 4));
		CountDownLatch inRequest = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		GithubApiStub.beforeNextRedeliverResponse(() -> {
			inRequest.countDown();
			awaitRelease(release);
		});
		ExecutorService executor = Executors.newSingleThreadExecutor();
		RecoveryRun second;
		try {
			Future<RecoveryRun> first = executor.submit(job::run);
			assertThat(inRequest.await(30, TimeUnit.SECONDS)).isTrue();

			second = job.run();

			release.countDown();
			assertThat(first.get(30, TimeUnit.SECONDS).accepted()).isEqualTo(1);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}
		assertThat(second.listed()).isTrue();
		assertThat(second.accepted() + second.failed()).isZero();
		assertThat(GithubApiStub.redeliverRequests(dropped.githubDeliveryId())).hasSize(1);
	}

	// --- 확인 지점 ---

	@Test
	@DisplayName("S19: 처음에는 3일 앞까지 보고, 볼 범위보다 오래된 전달이 나오면 다음 쪽을 읽지 않는다. 확인 지점은 실행 시작 시각이 된다")
	void firstRunLooksBackThreeDaysAndStopsPaging() {
		Instant now = seoul(NOV_20, 21, 4);
		long newestId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		long secondPageId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		GithubApiStub.stubDeliveriesPage(null, "page-2",
				Delivery.failed(newestId, newDeliveryId(), now.minus(Duration.ofHours(1))));
		GithubApiStub.stubDeliveriesPage("page-2", "page-3",
				Delivery.failed(secondPageId, newDeliveryId(), now.minus(Duration.ofDays(2))),
				Delivery.ok(NEXT_GITHUB_DELIVERY_ID.incrementAndGet(), newDeliveryId(),
						now.minus(Duration.ofDays(3)).minus(Duration.ofHours(1))));
		GithubApiStub.stubDeliveriesPage("page-3", null);
		GithubApiStub.stubRedeliver(newestId, 202);
		GithubApiStub.stubRedeliver(secondPageId, 202);
		clock.setInstant(now);

		RecoveryRun run = job.run();

		assertThat(run.listed()).isTrue();
		assertThat(run.seen()).isEqualTo(2);
		assertThat(GithubApiStub.redeliverRequests(newestId)).hasSize(1);
		assertThat(GithubApiStub.redeliverRequests(secondPageId)).hasSize(1);
		List<LoggedRequest> listRequests = GithubApiStub.deliveriesRequests();
		assertThat(listRequests).hasSize(2);
		assertThat(listRequests.getFirst().getUrl()).contains("per_page=100").doesNotContain("cursor");
		assertThat(listRequests.get(1).getUrl()).contains("cursor=page-2");
		assertThat(checkpoint()).contains(now);
	}

	@Test
	@DisplayName("S19: 확인 지점이 갱신되어 다음 실행은 그 5분 앞부터의 전달만 본다")
	void nextRunLooksOnlyAfterCheckpointWithOverlap() {
		Instant first = seoul(NOV_20, 21, 4);
		GithubApiStub.stubDeliveries();
		clock.setInstant(first);
		job.run();
		assertThat(checkpoint()).contains(first);

		long newId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		long overlapId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		long beforeCheckpointId = NEXT_GITHUB_DELIVERY_ID.incrementAndGet();
		GithubApiStub.reset();
		GithubApiStub.stubDeliveriesPage(null, "next",
				Delivery.failed(newId, newDeliveryId(), first.plus(Duration.ofMinutes(10))),
				Delivery.failed(overlapId, newDeliveryId(), first.minus(Duration.ofMinutes(3))),
				Delivery.failed(beforeCheckpointId, newDeliveryId(), first.minus(Duration.ofMinutes(10))));
		GithubApiStub.stubDeliveriesPage("next", null);
		GithubApiStub.stubRedeliver(newId, 202);
		GithubApiStub.stubRedeliver(overlapId, 202);
		GithubApiStub.stubRedeliver(beforeCheckpointId, 202);
		Instant second = first.plus(Duration.ofMinutes(15));
		clock.setInstant(second);

		job.run();

		assertThat(GithubApiStub.redeliverRequests(newId)).hasSize(1);
		assertThat(GithubApiStub.redeliverRequests(overlapId)).as("5분 겹침 안").hasSize(1);
		assertThat(GithubApiStub.redeliverRequests(beforeCheckpointId)).as("지난 확인 지점 5분 앞보다 오래됨").isEmpty();
		assertThat(GithubApiStub.deliveriesRequests()).as("다음 쪽은 읽지 않았다").hasSize(1);
		assertThat(checkpoint()).contains(second);
	}

	// --- 재시도 ---

	@Test
	@DisplayName("S19: 재전송 요청이 실패하면 다음 실행에서 다시 요청하고, 3번 실패하면 더 요청하지 않는다 (GAVE_UP, 경고 로그·지표)")
	void failedRequestIsRetriedUpToThreeTimesThenGivenUp(CapturedOutput output) {
		Dropped dropped = drop(newPusher("s19-retry"), seoul(NOV_20, 21, 0));
		GithubApiStub.stubRedeliver(dropped.githubDeliveryId(), 500);
		double failedBefore = counter(REQUESTS, "result", "failed");
		double gaveUpBefore = counter(GAVE_UP);

		for (int i = 1; i <= 4; i++) {
			clock.setInstant(seoul(NOV_20, 21, 4).plus(Duration.ofMinutes(15L * (i - 1))));
			job.run();
			if (i < 3) {
				RedeliveryRow row = redelivery(dropped.guid()).orElseThrow();
				assertThat(row.status()).isEqualTo("PENDING");
				assertThat(row.requestCount()).isEqualTo(i);
			}
		}

		assertThat(GithubApiStub.redeliverRequests(dropped.githubDeliveryId())).hasSize(3);
		RedeliveryRow gaveUp = redelivery(dropped.guid()).orElseThrow();
		assertThat(gaveUp.status()).isEqualTo("GAVE_UP");
		assertThat(gaveUp.requestCount()).isEqualTo(3);
		assertThat(counter(REQUESTS, "result", "failed") - failedBefore).isEqualTo(3.0);
		assertThat(counter(GAVE_UP) - gaveUpBefore).isEqualTo(1.0);
		assertThat(output.getOut()).contains("WARN").contains("guid=" + dropped.guid());
	}

	@Test
	@DisplayName("S19: 요청해서 다시 온 전달도 실패하면(목록에 실패한 재전송) 다음 실행에서 다시 요청한다")
	void failedRedeliveredAttemptIsRequestedAgain() {
		Dropped dropped = drop(newPusher("s19-redelivery-failed"), seoul(NOV_20, 21, 0));
		Instant firstRun = seoul(NOV_20, 21, 4);
		clock.setInstant(firstRun);
		job.run();
		assertThat(redelivery(dropped.guid()).orElseThrow().status()).isEqualTo("REQUESTED");

		GithubApiStub.stubDeliveries(
				Delivery.failedRedelivery(NEXT_GITHUB_DELIVERY_ID.incrementAndGet(), dropped.guid(),
						firstRun.plusSeconds(5)),
				Delivery.failed(dropped.githubDeliveryId(), dropped.guid(), dropped.deliveredAt()));
		clock.setInstant(firstRun.plus(Duration.ofMinutes(15)));
		job.run();

		assertThat(GithubApiStub.redeliverRequests(dropped.githubDeliveryId())).hasSize(2);
		RedeliveryRow row = redelivery(dropped.guid()).orElseThrow();
		assertThat(row.status()).isEqualTo("REQUESTED");
		assertThat(row.requestCount()).isEqualTo(2);
	}

	@Test
	@DisplayName("S19: 요청할 차례로 남은 전달이 그사이 3일을 넘기면 더 요청하지 않는다 (GAVE_UP)")
	void pendingDeliveryPastThreeDaysIsGivenUp() {
		Dropped dropped = drop(newPusher("s19-expired"), seoul(NOV_20, 21, 0));
		GithubApiStub.stubRedeliver(dropped.githubDeliveryId(), 500);
		clock.setInstant(seoul(NOV_20, 21, 4));
		job.run();
		assertThat(redelivery(dropped.guid()).orElseThrow().status()).isEqualTo("PENDING");

		GithubApiStub.stubDeliveries();
		clock.setInstant(dropped.deliveredAt().plus(Duration.ofDays(3)).plusSeconds(1));
		job.run();

		assertThat(GithubApiStub.redeliverRequests(dropped.githubDeliveryId())).hasSize(1);
		assertThat(redelivery(dropped.guid()).orElseThrow().status()).isEqualTo("GAVE_UP");
	}

	@Test
	@DisplayName("S19: 요청했지만(202) 다시 오지 않은 전달은 원래 전달이 3일을 넘기면 더 기다리지 않는다 (GAVE_UP, 경고 로그·지표)")
	void requestedDeliveryThatNeverComesBackIsGivenUpAfterThreeDays(CapturedOutput output) {
		Dropped dropped = drop(newPusher("s19-never-back"), seoul(NOV_20, 21, 0));
		clock.setInstant(seoul(NOV_20, 21, 4));
		job.run();
		assertThat(redelivery(dropped.guid()).orElseThrow().status()).isEqualTo("REQUESTED");
		double gaveUpBefore = counter(GAVE_UP);

		GithubApiStub.stubDeliveries();
		clock.setInstant(dropped.deliveredAt().plus(Duration.ofDays(3)).plusSeconds(1));
		RecoveryRun run = job.run();

		assertThat(run.gaveUp()).isEqualTo(1);
		assertThat(redelivery(dropped.guid()).orElseThrow().status()).isEqualTo("GAVE_UP");
		assertThat(GithubApiStub.redeliverRequests(dropped.githubDeliveryId())).hasSize(1);
		assertThat(counter(GAVE_UP) - gaveUpBefore).isEqualTo(1.0);
		assertThat(output.getOut()).contains("WARN").contains("guid=" + dropped.guid());
	}

	@Test
	@DisplayName("S19: 재전송 요청에 GitHub가 응답 없이 연결을 끊으면 요청한 채로 남기지 않고 다시 요청할 차례로 돌린다")
	void requestWithoutResponseReturnsToPending() {
		Dropped dropped = drop(newPusher("s19-unexpected"), seoul(NOV_20, 21, 0));
		GithubApiStub.stubRedeliverFault(dropped.githubDeliveryId());
		clock.setInstant(seoul(NOV_20, 21, 4));

		RecoveryRun run = job.run();

		assertThat(run.failed()).isEqualTo(1);
		RedeliveryRow row = redelivery(dropped.guid()).orElseThrow();
		assertThat(row.status()).isEqualTo("PENDING");
		assertThat(row.requestCount()).isEqualTo(1);
	}

	// --- GitHub 장애 ---

	@Test
	@DisplayName("S19: 전달 목록 조회가 실패하면 작업만 실패로 남고(확인 지점 그대로, 요청 없음, 지표) 웹훅 수신은 정상이다")
	void listFailureFailsOnlyTheJob() {
		Instant before = seoul(NOV_20, 20, 49);
		GithubApiStub.stubDeliveries();
		clock.setInstant(before);
		job.run();
		GithubApiStub.reset();
		GithubApiStub.stubDeliveriesFailure(500);
		double failedRunsBefore = counter(RUNS, "result", "list_failed");
		clock.setInstant(seoul(NOV_20, 21, 4));

		RecoveryRun run = job.run();

		assertThat(run.listed()).isFalse();
		assertThat(checkpoint()).contains(before);
		assertThat(GithubApiStub.redeliverRequests()).isEmpty();
		assertThat(counter(RUNS, "result", "list_failed") - failedRunsBefore).isEqualTo(1.0);
		Pusher pusher = newPusher("s19-list-failed");
		clock.setInstant(seoul(NOV_20, 21, 5));
		String guid = newDeliveryId();
		assertThat(sendSigned("push", guid, pushBody(pusher))).hasStatus(202);
		assertThat(onlyInboxRow(guid).status()).isEqualTo("PROCESSED");
	}

	@Test
	@DisplayName("S19: GitHub가 느린 동안에도(전달 목록 응답 대기) 웹훅 수신·처리와 다른 API는 정상이다 (6장 ⑥)")
	void slowGithubDoesNotBlockWebhooks() throws Exception {
		Pusher pusher = newPusher("s19-slow");
		clock.setInstant(seoul(NOV_20, 21, 4));
		GithubApiStub.stubDeliveries();
		CountDownLatch inList = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		GithubApiStub.beforeNextDeliveriesResponse(() -> {
			inList.countDown();
			awaitRelease(release);
		});
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			Future<RecoveryRun> running = executor.submit(job::run);
			assertThat(inList.await(30, TimeUnit.SECONDS)).isTrue();

			String guid = newDeliveryId();
			assertThat(sendSigned("push", guid, pushBody(pusher))).hasStatus(202);
			assertThat(onlyInboxRow(guid).status()).isEqualTo("PROCESSED");
			assertThat(mvc.get().uri("/actuator/health")).as("웹훅이 아닌 API").hasStatus(200);
			assertThat(running).as("작업은 아직 GitHub를 기다린다").isNotDone();

			release.countDown();
			await().atMost(Duration.ofSeconds(30)).until(running::isDone);
			assertThat(running.get().listed()).isTrue();
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}
	}

	// --- S19 리뷰 반영 (PR #103 CodeRabbit) ---

	@Test
	@DisplayName("S19 리뷰: 수신함에 이미 있는 GUID의 기록이 요청할 차례로 한 번의 요청 한도(100개)만큼 남아 있어도 그 뒤의 새 누락 전달을 요청한다 (한도는 수신함에 없는 것에 쓴다)")
	void pendingRowsAlreadyInInboxDoNotUseUpRequestLimit() {
		clock.setInstant(seoul(NOV_20, 20, 0));
		List<String> alreadyInInbox = new ArrayList<>();
		for (int i = 0; i < 100; i++) {
			String guid = newDeliveryId();
			insertInboxRow(guid, "FAILED");
			insertRedelivery(guid, seoul(NOV_20, 20, 0));
			alreadyInInbox.add(guid);
		}
		Dropped dropped = drop(newPusher("s19-limit"), seoul(NOV_20, 21, 0));

		clock.setInstant(seoul(NOV_20, 21, 4));
		RecoveryRun run = job.run();

		assertThat(run.accepted()).isEqualTo(1);
		assertThat(GithubApiStub.redeliverRequests(dropped.githubDeliveryId())).hasSize(1);
		assertThat(GithubApiStub.redeliverRequests()).hasSize(1);
		assertThat(redelivery(alreadyInInbox.getFirst()).orElseThrow().status())
			.as("수신함에서 아직 처리 중인 GUID는 워커가 RECEIVED로 바꾼다")
			.isEqualTo("PENDING");
	}

	@Test
	@DisplayName("S19 리뷰: 재전송 기록의 GUID가 수신함에서 처리를 마쳤으면(처리함·무시함) 작업이 RECEIVED로 바꾸고 요청하지 않는다. 3일이 지나도 그만둔 것(GAVE_UP)으로 세지 않는다")
	void recordsAlreadyFinishedInInboxAreMarkedReceived() {
		clock.setInstant(seoul(NOV_20, 21, 0));
		String processed = newDeliveryId();
		long processedInbox = insertInboxRow(processed, "PROCESSED");
		insertRedelivery(processed, seoul(NOV_20, 20, 0));
		String ignored = newDeliveryId();
		long ignoredInbox = insertInboxRow(ignored, "IGNORED");
		insertRedelivery(ignored, seoul(NOV_20, 20, 0));
		String expired = newDeliveryId();
		long expiredInbox = insertInboxRow(expired, "PROCESSED");
		insertRedelivery(expired, seoul(NOV_20, 20, 0).minus(Duration.ofDays(3)));
		GithubApiStub.stubDeliveries();
		double gaveUpBefore = counter(GAVE_UP);
		double recoveredBefore = counter(RECOVERED, "event", "push");

		clock.setInstant(seoul(NOV_20, 21, 4));
		job.run();

		assertThat(redelivery(processed)).hasValue(new RedeliveryRow("RECEIVED", 0, processedInbox));
		assertThat(redelivery(ignored)).hasValue(new RedeliveryRow("RECEIVED", 0, ignoredInbox));
		assertThat(redelivery(expired)).hasValue(new RedeliveryRow("RECEIVED", 0, expiredInbox));
		assertThat(GithubApiStub.redeliverRequests()).isEmpty();
		assertThat(counter(GAVE_UP) - gaveUpBefore).isZero();
		assertThat(counter(RECOVERED, "event", "push") - recoveredBefore).as("메운 수는 워커가 다시 온 전달을 처리할 때만 센다")
			.isZero();
	}

	@Test
	@DisplayName("S19 리뷰: 원래 전달이 3일을 넘겼어도 그 GUID가 수신함에서 아직 처리 중(FAILED)이면 작업이 그만두지(GAVE_UP) 않고 요청하지도 않는다")
	void expiredRecordsStillProcessingInInboxAreNotGivenUp() {
		clock.setInstant(seoul(NOV_20, 21, 0));
		Instant longAgo = seoul(NOV_20, 20, 0).minus(Duration.ofDays(3));
		String pending = newDeliveryId();
		insertInboxRow(pending, "FAILED");
		insertRedelivery(pending, longAgo);
		String requested = newDeliveryId();
		insertInboxRow(requested, "FAILED");
		insertRequestedRedelivery(requested, longAgo, longAgo.plus(Duration.ofMinutes(4)));
		GithubApiStub.stubDeliveries();
		double gaveUpBefore = counter(GAVE_UP);

		clock.setInstant(seoul(NOV_20, 21, 4));
		job.run();

		assertThat(redelivery(pending)).hasValue(new RedeliveryRow("PENDING", 0, null));
		assertThat(redelivery(requested)).hasValue(new RedeliveryRow("REQUESTED", 1, null));
		assertThat(GithubApiStub.redeliverRequests()).isEmpty();
		assertThat(counter(GAVE_UP) - gaveUpBefore).isZero();
	}

	@Test
	@DisplayName("S19 리뷰: 요청해서 다시 온 전달의 처리가 DEAD가 되면 기록은 REQUESTED로 남아 3일이 지나도 그만두지 않고, 관리자가 다시 처리하면 원래 전달 시각·RECOVERY로 들어가고 메운 수에 센다")
	void deadRedeliveryReprocessedByAdminIsCountedAsRecovered() {
		Pusher pusher = newPusher("s19-dead-reprocess");
		Dropped dropped = drop(pusher, seoul(NOV_20, 21, 0));
		clock.setInstant(seoul(NOV_20, 21, 4));
		job.run();
		studyDayAssignment.willThrow(new IllegalStateException("테스트: 배정 실패"));
		clock.setInstant(seoul(NOV_20, 21, 5));
		redeliver(dropped);
		long inboxId = onlyInboxRow(dropped.guid()).id();
		markDead(inboxId);
		studyDayAssignment.reset();
		GithubApiStub.stubDeliveries();
		double gaveUpBefore = counter(GAVE_UP);
		double recoveredBefore = counter(RECOVERED, "event", "push");

		// 원래 전달 3일과 요청 뒤 유예(1시간)를 모두 넘긴 때
		clock.setInstant(seoul(NOV_20, 21, 0).plus(Duration.ofDays(3)).plus(Duration.ofHours(2)));
		job.run();

		assertThat(redelivery(dropped.guid())).as("처리를 마치지 못한 전달은 받은 것으로 바꾸지 않는다")
			.hasValue(new RedeliveryRow("REQUESTED", 1, null));
		assertThat(counter(GAVE_UP) - gaveUpBefore).as("수신함에 있는 GUID는 그만두지 않는다").isZero();
		assertThat(GithubApiStub.redeliverRequests(dropped.githubDeliveryId())).as("다시 요청하지 않는다").hasSize(1);

		inboxProcessor.reprocess(inboxId);

		assertThat(onlyInboxRow(dropped.guid()).status()).isEqualTo("PROCESSED");
		assertThat(solveRows(pusher)).singleElement().satisfies(solve -> {
			assertThat(solve.source()).isEqualTo("RECOVERY");
			assertThat(solve.receivedAt()).isEqualTo(seoul(NOV_20, 21, 0));
		});
		assertThat(redelivery(dropped.guid())).hasValue(new RedeliveryRow("RECEIVED", 1, inboxId));
		assertThat(counter(RECOVERED, "event", "push") - recoveredBefore).as("RECOVERY 풀이와 같은 수").isEqualTo(1.0);
	}

	// --- 도우미 ---

	private Pusher newPusher(String login) {
		clock.setInstant(seoul(NOV_20, 9, 0));
		TestUser user = connections.newUser(login, clock.instant());
		long installationId = connections.insertLinkedInstallation(user, clock.instant());
		long repoId = GithubConnectionRows.newRepoId();
		connections.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE", clock.instant());
		TestStudy study = studyDays.standardStudy(user.id());
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", NOV_19)
			.param("id", study.studyId())
			.update();
		return new Pusher(user.id(), repoId, study);
	}

	private byte[] pushBody(Pusher pusher) {
		return PushPayloads.push(pusher.repoId(), PushPayloads.MAIN, List.of(Commit.adding(BOJ_MESSAGE, BOJ_FILE)));
	}

	/**
	 * 그 시각의 push 전달이 우리 서버에 닿지 못했다: 보내지 않고, GitHub 전달 목록에 실패로 둔다. 재전송 요청은 202로 받아들인다.
	 */
	private Dropped drop(Pusher pusher, Instant deliveredAt) {
		Dropped dropped = new Dropped(newDeliveryId(), NEXT_GITHUB_DELIVERY_ID.incrementAndGet(), deliveredAt,
				pushBody(pusher));
		GithubApiStub.stubDeliveries(Delivery.failed(dropped.githubDeliveryId(), dropped.guid(), deliveredAt));
		GithubApiStub.stubRedeliver(dropped.githubDeliveryId(), 202);
		return dropped;
	}

	/** GitHub가 재전송한다: 같은 GUID·같은 본문으로 지금 시각에 보낸다. 보내기 도우미가 워커처럼 처리한다. */
	private void redeliver(Dropped dropped) {
		assertThat(sendSigned("push", dropped.guid(), dropped.body())).hasStatus(202);
	}

	private List<SolveRow> solveRows(Pusher pusher) {
		return jdbc.sql("select source, received_at from studybot.solve_records where user_id = :userId order by id")
			.param("userId", pusher.userId())
			.query((rs, rowNum) -> new SolveRow(rs.getString("source"),
					rs.getObject("received_at", OffsetDateTime.class).toInstant()))
			.list();
	}

	private List<LocalDate> daysOf(Pusher pusher) {
		return studyDays.studyDaySolves(pusher.study().studyId(), pusher.userId())
			.stream()
			.map(StudyDaySolveRow::studyDay)
			.toList();
	}

	private MemberDayRow memberDay(Pusher pusher, LocalDate day) {
		return jdbc.sql("""
				select result, result_source, judged_at from studybot.member_days
				where study_id = :studyId and user_id = :userId and study_day = :day
				""")
			.param("studyId", pusher.study().studyId())
			.param("userId", pusher.userId())
			.param("day", day)
			.query((rs, rowNum) -> new MemberDayRow(rs.getString("result"), rs.getString("result_source"),
					rs.getObject("judged_at", OffsetDateTime.class) == null ? null
							: rs.getObject("judged_at", OffsetDateTime.class).toInstant()))
			.single();
	}

	/** 수신함 행을 바로 넣는다 (원본은 빈 객체, 처리하지 않을 행). */
	private long insertInboxRow(String guid, String status) {
		long id = jdbc.sql("""
				insert into studybot.webhook_inbox
					(source, delivery_id, event_type, payload, received_at, status, attempts, next_attempt_at, processed_at)
				values ('GITHUB', :guid, 'push', cast('{}' as jsonb), :now, :status, :attempts, :nextAttemptAt, :processedAt)
				returning id
				""")
			.param("guid", guid)
			.param("now", Timestamp.from(clock.instant()))
			.param("status", status)
			.param("attempts", "RECEIVED".equals(status) ? 0 : 1)
			.param("nextAttemptAt", "FAILED".equals(status) ? Timestamp.from(clock.instant().plus(Duration.ofDays(365)))
					: null)
			.param("processedAt", "PROCESSED".equals(status) ? Timestamp.from(clock.instant()) : null)
			.query(Long.class)
			.single();
		insertedInboxIds.add(id);
		return id;
	}

	/** 요청할 차례(PENDING)인 재전송 기록을 바로 넣는다. */
	private void insertRedelivery(String guid, Instant originalDeliveredAt) {
		jdbc.sql("""
				insert into studybot.webhook_redeliveries
					(delivery_guid, event_type, github_delivery_id, original_delivered_at, status, request_count, created_at,
					updated_at)
				values (:guid, 'push', :githubDeliveryId, :deliveredAt, 'PENDING', 0, :now, :now)
				""")
			.param("guid", guid)
			.param("githubDeliveryId", NEXT_GITHUB_DELIVERY_ID.incrementAndGet())
			.param("deliveredAt", Timestamp.from(originalDeliveredAt))
			.param("now", Timestamp.from(clock.instant()))
			.update();
	}

	/** 요청한 것(REQUESTED, 1번)인 재전송 기록을 바로 넣는다. */
	private void insertRequestedRedelivery(String guid, Instant originalDeliveredAt, Instant requestedAt) {
		jdbc.sql("""
				insert into studybot.webhook_redeliveries
					(delivery_guid, event_type, github_delivery_id, original_delivered_at, status, request_count,
					first_requested_at, last_requested_at, created_at, updated_at)
				values (:guid, 'push', :githubDeliveryId, :deliveredAt, 'REQUESTED', 1, :requestedAt, :requestedAt, :now, :now)
				""")
			.param("guid", guid)
			.param("githubDeliveryId", NEXT_GITHUB_DELIVERY_ID.incrementAndGet())
			.param("deliveredAt", Timestamp.from(originalDeliveredAt))
			.param("requestedAt", Timestamp.from(requestedAt))
			.param("now", Timestamp.from(clock.instant()))
			.update();
	}

	/** 수신함 행이 여섯 번 실패해 더 시도하지 않는 것(DEAD)이 된 것처럼 바꾼다 (S18 워커의 상한). */
	private void markDead(long inboxId) {
		jdbc.sql("""
				update studybot.webhook_inbox set status = 'DEAD', attempts = 6, next_attempt_at = null
				where id = :id and status = 'FAILED'
				""").param("id", inboxId).update();
	}

	private Optional<RedeliveryRow> redelivery(String guid) {
		return jdbc.sql("""
				select status, request_count, received_inbox_id from studybot.webhook_redeliveries
				where delivery_guid = :guid
				""")
			.param("guid", guid)
			.query((rs, rowNum) -> new RedeliveryRow(rs.getString("status"), rs.getInt("request_count"),
					rs.getObject("received_inbox_id", Long.class)))
			.optional();
	}

	private Optional<Instant> checkpoint() {
		return jdbc.sql("select checked_until from studybot.webhook_recovery_checkpoint")
			.query((rs, rowNum) -> rs.getObject("checked_until", OffsetDateTime.class).toInstant())
			.optional();
	}

	private void cleanRecoveryRows() {
		jdbc.sql("delete from studybot.webhook_redeliveries").update();
		jdbc.sql("delete from studybot.webhook_recovery_checkpoint").update();
	}

	private void deleteLock() {
		jdbc.sql("delete from studybot.shedlock").update();
	}

	private double counter(String name, String... tags) {
		Counter counter = meterRegistry.find(name).tags(tags).counter();
		return counter == null ? 0.0 : counter.count();
	}

	private static void awaitRelease(CountDownLatch latch) {
		try {
			if (!latch.await(60, TimeUnit.SECONDS)) {
				throw new IllegalStateException("테스트가 60초 안에 놓아 주지 않았어요");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("놓아 주기를 기다리다 인터럽트됐어요", ex);
		}
	}

	private record Pusher(long userId, long repoId, TestStudy study) {
	}

	private record Dropped(String guid, long githubDeliveryId, Instant deliveredAt, byte[] body) {
	}

	private record SolveRow(String source, Instant receivedAt) {
	}

	private record MemberDayRow(@Nullable String result, @Nullable String resultSource, @Nullable Instant judgedAt) {
	}

	private record RedeliveryRow(String status, int requestCount, @Nullable Long receivedInboxId) {
	}

}
