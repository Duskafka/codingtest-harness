package com.duskafka.studybot.github;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.github.GithubApiStub.ChangedFile;
import com.duskafka.studybot.github.GithubApiStub.ComparedCommit;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import com.duskafka.studybot.github.inbox.InboxOutcome;
import com.duskafka.studybot.github.inbox.InboxProcessor.ReprocessOutcome;
import com.duskafka.studybot.github.persistence.WebhookInboxStatus;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S19 만들 것 4: 커밋 목록이 빈 push를 compare API로 보완한다 (5.3 주의할 것 '{@code commits} 목록은 잘릴 수 있어요', P2). 워커가 처리
 * 트랜잭션 밖에서 GitHub를 부르고, 받은 커밋을 같은 처리기에 넣는다. GitHub는 {@link GithubApiStub}가 흉내 낸다.
 *
 * <p>사람이 정함 (2026-12-20 S19 세션): compare + 커밋별 조회, compare·커밋 조회 실패는 처리 실패로 재시도(S18 백오프), 다시 해도 같은
 * 거절(404·422, 설치 토큰 404·403)은 보완 없이 처리하고 경고.
 */
@ExtendWith(OutputCaptureExtension.class)
class PushCommitSupplementIntegrationTest extends WebhookTestSupport {

	private static final String BOJ_MESSAGE = "[Silver I] Title: 미로 탐색, Time: 76 ms, Memory: 14532 KB -BaekjoonHub";

	private static final String BOJ_FILE = "백준/Silver/2178. 미로 탐색/미로 탐색.java";

	private static final String BOJ_README = "백준/Silver/2178. 미로 탐색/README.md";

	private static final String BOJ_MESSAGE_2 = "[Bronze V] Title: A+B, Time: 0 ms, Memory: 14164 KB -BaekjoonHub";

	private static final String BOJ_FILE_2 = "백준/Bronze/1000. A＋B/A＋B.java";

	private static final String SUPPLEMENTED = "studybot.webhook.push.commits_supplemented";

	@Autowired
	private MeterRegistry meterRegistry;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private DataSource dataSource;

	private TestUser user;

	private long installationId;

	private long repoId;

	@BeforeEach
	void setUp() {
		pushHandler.passThrough();
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		user = rows.newUser("s19-supplement", clock.instant());
		installationId = rows.insertLinkedInstallation(user, clock.instant());
		repoId = GithubConnectionRows.newRepoId();
		rows.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE", clock.instant());
		GithubApiStub.stubInstallationToken(installationId, clock.instant().plus(Duration.ofHours(1)));
	}

	@Test
	@DisplayName("S19: 커밋 목록이 빈 push에서 before와 after가 다르면 compare API로 받은 커밋이 반영된다 (커밋마다 파일은 커밋 조회로)")
	void emptyCommitListIsSupplementedFromCompare() {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		String readmeOnly = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, readmeOnly, 2,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE), new ComparedCommit(readmeOnly, "README 고침")));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, solution, ChangedFile.of(BOJ_FILE, "added"),
				ChangedFile.of(BOJ_README, "added"));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, readmeOnly, ChangedFile.of("README.md", "modified"));
		double supplementedBefore = counter(SUPPLEMENTED, "result", "supplemented");
		String delivery = newDeliveryId();

		assertThat(sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, readmeOnly)))
			.hasStatus(202);

		InboxRow inbox = onlyInboxRow(delivery);
		assertThat(inbox.status()).isEqualTo("PROCESSED");
		List<SolveRow> solves = solves();
		assertThat(solves).hasSize(1);
		SolveRow solve = solves.getFirst();
		assertThat(solve.source()).isEqualTo("GITHUB");
		assertThat(solve.status()).isEqualTo("CONFIRMED");
		assertThat(solve.platform()).isEqualTo("BOJ");
		assertThat(solve.problemNo()).isEqualTo("2178");
		assertThat(solve.commitSha()).isEqualTo(solution);
		assertThat(solve.rawPath()).isEqualTo(BOJ_FILE);
		assertThat(solve.receivedAt()).as("인정 시각은 받은 시각 그대로 (R3)").isEqualTo(inbox.receivedAt());
		assertThat(requestsContaining(GithubApiStub.compareRequests(), before)).singleElement()
			.satisfies(request -> assertThat(request.getHeader("Authorization"))
				.isEqualTo("Bearer " + GithubApiStub.tokenFor(installationId, 1)));
		assertThat(requestsContaining(GithubApiStub.commitRequests(), solution)).hasSize(1);
		assertThat(requestsContaining(GithubApiStub.commitRequests(), readmeOnly)).hasSize(1);
		assertThat(counter(SUPPLEMENTED, "result", "supplemented") - supplementedBefore).isEqualTo(1.0);
	}

	@Test
	@DisplayName("S19: 보완한 커밋에서 이름을 바꾼 파일은 새 경로로 보고, 지운 파일은 넣지 않는다 (push payload와 같게)")
	void renamedFileCountsAsNewPathAndRemovedFileIsSkipped() {
		String before = PushPayloads.newSha();
		String renamed = PushPayloads.newSha();
		String removed = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, removed, 2,
				List.of(new ComparedCommit(renamed, BOJ_MESSAGE), new ComparedCommit(removed, BOJ_MESSAGE)));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, renamed,
				new ChangedFile(BOJ_FILE, "renamed", "백준/Silver/2178/Main.java"));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, removed, ChangedFile.of(BOJ_FILE, "removed"));
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, removed));

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(solves()).singleElement().satisfies(solve -> {
			assertThat(solve.commitSha()).isEqualTo(renamed);
			assertThat(solve.rawPath()).isEqualTo(BOJ_FILE);
		});
	}

	@Test
	@DisplayName("S19: compare API가 실패하면(500) 처리 실패로 남고(FAILED, 다음 시도 시각) 다음 시도에서 보완해 반영한다")
	void compareFailureIsRetriedAsProcessingFailure() {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		GithubApiStub.stubCompareFailure(PushPayloads.FULL_NAME, before, solution, 500);
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution));

		InboxRow failed = onlyInboxRow(delivery);
		assertThat(failed.status()).isEqualTo("FAILED");
		assertThat(failed.attempts()).isEqualTo(1);
		assertThat(failed.lastError()).isEqualTo("com.duskafka.studybot.github.api.GithubApiUnavailableException");
		assertThat(failed.nextAttemptAt()).isEqualTo(clock.instant().plusSeconds(30));
		assertThat(solves()).isEmpty();

		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, solution, 1,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, solution, ChangedFile.of(BOJ_FILE, "added"));
		clock.setInstant(Objects.requireNonNull(failed.nextAttemptAt()));

		assertThat(inboxProcessor.process(failed.id())).isEqualTo(InboxOutcome.PROCESSED);

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(solves()).singleElement().satisfies(solve -> {
			assertThat(solve.commitSha()).isEqualTo(solution);
			assertThat(solve.receivedAt()).as("인정 시각은 처음 받은 시각 (D5)").isEqualTo(failed.receivedAt());
		});
	}

	@Test
	@DisplayName("S19: 커밋 조회가 실패하면(502) 처리 실패로 남는다")
	void commitLookupFailureIsProcessingFailure() {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, solution, 1,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		GithubApiStub.stubCommitFailure(PushPayloads.FULL_NAME, solution, 502);
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution));

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("FAILED");
		assertThat(solves()).isEmpty();
	}

	@Test
	@DisplayName("S19: compare API가 다시 해도 같은 답으로 거절하면(404) 보완 없이 처리하고(PROCESSED) 경고 로그와 지표를 남긴다")
	void permanentCompareRejectionIsProcessedWithoutSupplement(CapturedOutput output) {
		String before = PushPayloads.newSha();
		String after = PushPayloads.newSha();
		GithubApiStub.stubCompareFailure(PushPayloads.FULL_NAME, before, after, 404);
		double rejectedBefore = counter(SUPPLEMENTED, "result", "rejected");
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, after));

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(solves()).isEmpty();
		assertThat(output.getOut()).contains("WARN").contains("delivery=" + delivery).contains("status=404");
		assertThat(counter(SUPPLEMENTED, "result", "rejected") - rejectedBefore).isEqualTo(1.0);
	}

	@Test
	@DisplayName("S19: 설치 토큰을 받을 수 없으면(403, 정지된 설치) 보완 없이 처리하고 경고 로그를 남긴다")
	void suspendedInstallationIsProcessedWithoutSupplement(CapturedOutput output) {
		GithubApiStub.stubInstallationTokenFailure(installationId, 403);
		String before = PushPayloads.newSha();
		String after = PushPayloads.newSha();
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, after));

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(solves()).isEmpty();
		assertThat(requestsContaining(GithubApiStub.compareRequests(), before)).isEmpty();
		assertThat(output.getOut()).contains("WARN").contains("delivery=" + delivery).contains("status=403");
	}

	@Test
	@DisplayName("S19: compare가 250개까지만 주면(전체 커밋이 더 많음) 받은 커밋만 반영하고 경고 로그를 남긴다")
	void truncatedCompareRecordsReturnedCommitsAndWarns(CapturedOutput output) {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		String after = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, after, 300,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, solution, ChangedFile.of(BOJ_FILE, "added"));
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, after));

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(solves()).singleElement().satisfies(solve -> assertThat(solve.commitSha()).isEqualTo(solution));
		assertThat(output.getOut()).contains("WARN").contains("delivery=" + delivery).contains("total=300");
	}

	@Test
	@DisplayName("S19: 커밋이 있는 push, before가 0인 push(새 브랜치), 기본 브랜치가 아닌 push, 연결하지 않은 레포의 push는 GitHub를 부르지 않는다")
	void noGithubCallWhenSupplementDoesNotApply() {
		String withCommitsBefore = PushPayloads.newSha();
		Commit commit = Commit.adding(BOJ_MESSAGE, BOJ_FILE);
		String otherBranchBefore = PushPayloads.newSha();
		String unlinkedBefore = PushPayloads.newSha();

		sendSigned("push", newDeliveryId(), pushWithCommit(withCommitsBefore, commit));
		sendSigned("push", newDeliveryId(),
				PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, PushPayloads.ZERO_SHA, PushPayloads.newSha()));
		sendSigned("push", newDeliveryId(),
				PushPayloads.withoutCommits(repoId, "refs/heads/feature", otherBranchBefore, PushPayloads.newSha()));
		sendSigned("push", newDeliveryId(), PushPayloads.withoutCommits(GithubConnectionRows.newRepoId(),
				PushPayloads.MAIN, unlinkedBefore, PushPayloads.newSha()));

		assertThat(requestsContaining(GithubApiStub.compareRequests(), withCommitsBefore)).isEmpty();
		assertThat(requestsContaining(GithubApiStub.compareRequests(), PushPayloads.ZERO_SHA)).isEmpty();
		assertThat(requestsContaining(GithubApiStub.compareRequests(), otherBranchBefore)).isEmpty();
		assertThat(requestsContaining(GithubApiStub.compareRequests(), unlinkedBefore)).isEmpty();
		assertThat(GithubApiStub.tokenRequests(installationId)).isEmpty();
		assertThat(solves()).singleElement().satisfies(solve -> assertThat(solve.commitSha()).isEqualTo(commit.sha()));
	}

	@Test
	@DisplayName("S19: 워커가 compare 응답을 기다리는 동안에도 웹훅 수신(202)과 다른 API는 정상이다 (수신은 GitHub를 부르지 않음, 6장 ⑥)")
	void slowCompareDoesNotBlockReceivingOrOtherApis() throws Exception {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, solution, 1,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, solution, ChangedFile.of(BOJ_FILE, "added"));
		String slowDelivery = newDeliveryId();
		assertThat(sendSignedWithoutProcessing("push", slowDelivery,
				PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution)))
			.hasStatus(202);
		long slowInboxId = onlyInboxRow(slowDelivery).id();
		CountDownLatch inCompare = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		GithubApiStub.beforeNextCompareResponse(() -> {
			inCompare.countDown();
			awaitRelease(release);
		});
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			Future<InboxOutcome> worker = executor.submit(() -> inboxProcessor.process(slowInboxId));
			assertThat(inCompare.await(30, TimeUnit.SECONDS)).isTrue();

			String other = newDeliveryId();
			assertThat(sendSignedWithoutProcessing("push", other,
					PushPayloads.push(repoId, PushPayloads.MAIN, List.of(Commit.adding(BOJ_MESSAGE, BOJ_FILE)))))
				.hasStatus(202);
			assertThat(inboxProcessor.process(onlyInboxRow(other).id())).as("다른 행은 그대로 처리된다")
				.isEqualTo(InboxOutcome.PROCESSED);
			assertThat(mvc.get().uri("/actuator/health")).hasStatus(200);
			assertThat(worker).as("보완은 아직 GitHub를 기다린다").isNotDone();

			release.countDown();
			assertThat(worker.get(30, TimeUnit.SECONDS)).isEqualTo(InboxOutcome.PROCESSED);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}
		assertThat(solves()).extracting(SolveRow::commitSha).contains(solution);
	}

	// --- S19 리뷰 반영 (PR #103 CodeRabbit) ---

	@Test
	@DisplayName("S19 리뷰: 보완을 준비하는 사이 레포가 다른 사람에게 연결되면 앞 연결의 설치 권한으로 받은 커밋을 새 사람의 풀이로 남기지 않고 처리 실패로 남긴다. 다음 시도는 새 연결로 보완한다")
	void linkChangedWhilePreparingIsRetriedWithNewLink() {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, solution, 1,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, solution, ChangedFile.of(BOJ_FILE, "added"));
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		TestUser next = rows.newUser("s19-next-owner", clock.instant());
		long nextInstallation = rows.insertLinkedInstallation(next, clock.instant());
		GithubApiStub.stubInstallationToken(nextInstallation, clock.instant().plus(Duration.ofHours(1)));
		GithubApiStub.beforeNextCompareResponse(() -> {
			jdbc.sql("update studybot.linked_repositories set status = 'INACTIVE' where repo_id = :repoId and status = 'ACTIVE'")
				.param("repoId", repoId)
				.update();
			rows.insertLink(next, nextInstallation, repoId, next.login() + "/algorithm", "ACTIVE", clock.instant());
		});
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution));

		InboxRow failed = onlyInboxRow(delivery);
		assertThat(failed.status()).isEqualTo("FAILED");
		assertThat(solvesOf(user.id())).isEmpty();
		assertThat(solvesOf(next.id())).as("앞 연결의 설치 권한으로 받은 커밋을 새 사람에게 남기지 않는다").isEmpty();

		clock.setInstant(Objects.requireNonNull(failed.nextAttemptAt()));
		assertThat(inboxProcessor.process(failed.id())).isEqualTo(InboxOutcome.PROCESSED);

		assertThat(solvesOf(next.id())).singleElement()
			.satisfies(solve -> assertThat(solve.commitSha()).isEqualTo(solution));
		assertThat(requestsContaining(GithubApiStub.compareRequests(), before)).last()
			.satisfies(request -> assertThat(request.getHeader("Authorization"))
				.isEqualTo("Bearer " + GithubApiStub.tokenFor(nextInstallation, 1)));
	}

	@Test
	@DisplayName("S19 리뷰: 관리자 재처리가 아직 RECEIVED인 행을 읽어 준비를 건너뛴 뒤 워커가 FAILED를 남기면, 재처리는 커밋 없는 PROCESSED로 끝내지 않고 처리 실패로 남긴다. 다음 시도에서 보완한다")
	void reprocessThatSkippedPreparationDoesNotFinishWithoutSupplement() throws Exception {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, solution, 1,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, solution, ChangedFile.of(BOJ_FILE, "added"));
		String delivery = newDeliveryId();
		assertThat(sendSignedWithoutProcessing("push", delivery,
				PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution)))
			.hasStatus(202);
		long inboxId = onlyInboxRow(delivery).id();
		CountDownLatch workerHoldsRow = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		TransactionTemplate workerTransaction = new TransactionTemplate(transactionManager);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			// 워커가 이 행을 잠그고 실패(FAILED)를 남기는 중이다. 아직 커밋하지 않았다.
			Future<?> worker = executor.submit(() -> workerTransaction.executeWithoutResult(status -> {
				jdbc.sql("select id from studybot.webhook_inbox where id = :id for update")
					.param("id", inboxId)
					.query(Long.class)
					.single();
				jdbc.sql("""
						update studybot.webhook_inbox set status = 'FAILED', attempts = 1, next_attempt_at = :next,
							last_error = 'S19 테스트: 워커가 실패를 남김'
						where id = :id
						""").param("next", Timestamp.from(clock.instant().plusSeconds(30))).param("id", inboxId).update();
				workerHoldsRow.countDown();
				awaitRelease(release);
			}));
			assertThat(workerHoldsRow.await(30, TimeUnit.SECONDS)).isTrue();
			Future<ReprocessOutcome> reprocess = executor.submit(() -> inboxProcessor.reprocess(inboxId));
			awaitLockWait();

			release.countDown();
			worker.get(30, TimeUnit.SECONDS);
			ReprocessOutcome outcome = reprocess.get(30, TimeUnit.SECONDS);

			assertThat(outcome.status()).as("보완하지 않은 빈 push를 PROCESSED로 끝내지 않는다")
				.isEqualTo(WebhookInboxStatus.FAILED);
			assertThat(outcome.attempts()).isEqualTo(2);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}
		assertThat(solves()).isEmpty();

		InboxRow failed = onlyInboxRow(delivery);
		clock.setInstant(Objects.requireNonNull(failed.nextAttemptAt()));
		assertThat(inboxProcessor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED);
		assertThat(solves()).singleElement().satisfies(solve -> assertThat(solve.commitSha()).isEqualTo(solution));
	}

	@Test
	@DisplayName("S19 리뷰: secondary rate limit 403(retry-after 없음, x-ratelimit-remaining 남음)은 보완 없이 끝내지 않고 처리 실패로 남아 다시 시도한다")
	void secondaryRateLimitIsRetriedAsProcessingFailure() {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		GithubApiStub.stubCompareSecondaryRateLimit(PushPayloads.FULL_NAME, before, solution);
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution));

		InboxRow failed = onlyInboxRow(delivery);
		assertThat(failed.status()).isEqualTo("FAILED");
		assertThat(failed.lastError()).isEqualTo("com.duskafka.studybot.github.api.GithubApiUnavailableException");
		assertThat(solves()).isEmpty();
	}

	@Test
	@DisplayName("S19 리뷰: 바뀐 파일이 300개를 넘는 커밋은 다음 쪽(Link rel=next)까지 읽어 뒤쪽의 풀이 파일도 반영한다")
	void commitFilesOnLaterPagesAreRead() {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, solution, 1,
				List.of(new ComparedCommit(solution, "풀이 올림")));
		GithubApiStub.stubCommitFilesPages(PushPayloads.FULL_NAME, repoId, solution,
				List.of(notes(300), List.of(ChangedFile.of(BOJ_FILE, "added"))));
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution));

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(solves()).filteredOn(solve -> BOJ_FILE.equals(solve.rawPath())).singleElement().satisfies(solve -> {
			assertThat(solve.commitSha()).isEqualTo(solution);
			assertThat(solve.problemNo()).isEqualTo("2178");
		});
		assertThat(requestsContaining(GithubApiStub.repositoryIdRequests(), "page=2")).hasSize(1);
	}

	@Test
	@DisplayName("S19 리뷰: 커밋의 바뀐 파일이 GitHub 한도(3000개)에 닿으면 받은 파일만 넣고 경고 로그를 남긴다")
	void commitFilesAtGithubLimitAreRecordedWithWarning(CapturedOutput output) {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, solution, 1,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		List<ChangedFile> files = new ArrayList<>();
		files.add(ChangedFile.of(BOJ_FILE, "added"));
		files.addAll(notes(2999));
		GithubApiStub.stubCommitFilesPages(PushPayloads.FULL_NAME, repoId, solution, List.of(files));
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution));

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(solves()).extracting(SolveRow::rawPath).contains(BOJ_FILE);
		assertThat(output.getOut()).contains("WARN").contains("delivery=" + delivery).contains("files=3000");
	}

	@Test
	@DisplayName("S19 리뷰: 보완 중 GitHub가 일시 장애로 답하면(401, 취소된 토큰 등) 캐시한 설치 토큰을 비워 다음 시도는 새 토큰으로 부른다")
	void transientFailureEvictsCachedInstallationToken() {
		Instant expiresAt = clock.instant().plus(Duration.ofHours(1));
		GithubApiStub.stubInstallationTokens(installationId, List.of(expiresAt, expiresAt));
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		GithubApiStub.stubCompareFailure(PushPayloads.FULL_NAME, before, solution, 401);
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution));

		InboxRow failed = onlyInboxRow(delivery);
		assertThat(failed.status()).isEqualTo("FAILED");
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, solution, 1,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, solution, ChangedFile.of(BOJ_FILE, "added"));
		clock.setInstant(Objects.requireNonNull(failed.nextAttemptAt()));

		assertThat(inboxProcessor.process(failed.id())).isEqualTo(InboxOutcome.PROCESSED);

		assertThat(GithubApiStub.tokenRequests(installationId)).hasSize(2);
		assertThat(requestsContaining(GithubApiStub.compareRequests(), before)).last()
			.satisfies(request -> assertThat(request.getHeader("Authorization"))
				.isEqualTo("Bearer " + GithubApiStub.tokenFor(installationId, 2)));
		assertThat(solves()).singleElement().satisfies(solve -> assertThat(solve.commitSha()).isEqualTo(solution));
	}

	@Test
	@DisplayName("S19 리뷰: push 뒤 레포 이름이 바뀌어 옛 이름 주소가 301로 옮겨 가면 옮긴 주소를 따라가 보완한다 (GitHub 문서 'Follow redirects')")
	void renamedRepositoryRedirectIsFollowed() {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		String oldPrefix = GithubApiStub.repoPath(PushPayloads.FULL_NAME);
		String idPrefix = GithubApiStub.repositoryIdPath(repoId);
		String basehead = "/compare/" + before + "..." + solution;
		GithubApiStub.stubMovedPermanently(oldPrefix + basehead, idPrefix + basehead);
		GithubApiStub.stubCompareAt(idPrefix, before, solution, 1, List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		GithubApiStub.stubMovedPermanently(oldPrefix + "/commits/" + solution, idPrefix + "/commits/" + solution);
		GithubApiStub.stubCommitFilesAt(idPrefix, solution, ChangedFile.of(BOJ_FILE, "added"));
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution));

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(solves()).singleElement().satisfies(solve -> {
			assertThat(solve.commitSha()).isEqualTo(solution);
			assertThat(solve.rawPath()).isEqualTo(BOJ_FILE);
		});
		assertThat(requestsContaining(GithubApiStub.repositoryIdRequests(), solution)).hasSize(2)
			.allSatisfy(request -> assertThat(request.getHeader("Authorization"))
				.isEqualTo("Bearer " + GithubApiStub.tokenFor(installationId, 1)));
	}

	// --- S19 리뷰 반영 (PR #103 CodeRabbit 2차) ---

	@Test
	@DisplayName("S19 리뷰 2차: 관리자 재처리가 보완을 준비하는 사이 연결의 기본 브랜치가 바뀌면, 처리는 바뀐 기본 브랜치로 판단한다 (요청에 묶인 EntityManager에 남은 옛 연결을 쓰지 않음)")
	void adminReprocessSeesDefaultBranchChangedWhilePreparing() {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		long inboxId = failedEmptyPush(before, solution);
		GithubApiStub.beforeNextCompareResponse(() -> jdbc
			.sql("update studybot.linked_repositories set default_branch = 'develop' where repo_id = :repoId and status = 'ACTIVE'")
			.param("repoId", repoId)
			.update());

		MvcTestResult result = adminReprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(TestApi.json(result).get("status").asString()).as("main push는 이제 기본 브랜치가 아니다")
			.isEqualTo("IGNORED");
		assertThat(solves()).isEmpty();
	}

	@Test
	@DisplayName("S19 리뷰 2차: 관리자 재처리가 보완을 준비하는 사이 워커가 그 행을 먼저 끝내면(PROCESSED), 재처리는 잠근 뒤 지금 상태를 보고 409(INBOX_NOT_FAILED)로 다시 처리하지 않는다")
	void adminReprocessDoesNotRedoRowFinishedWhilePreparing() {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		long inboxId = failedEmptyPush(before, solution);
		GithubApiStub.beforeNextCompareResponse(() -> jdbc.sql("""
				update studybot.webhook_inbox set status = 'PROCESSED', processed_at = :now, next_attempt_at = null
				where id = :id and status = 'FAILED'
				""").param("id", inboxId).param("now", Timestamp.from(clock.instant())).update());

		MvcTestResult result = adminReprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo("INBOX_NOT_FAILED");
		assertThat(solves()).as("다시 처리하지 않는다").isEmpty();
		assertThat(jdbc.sql("select status from studybot.webhook_inbox where id = :id").param("id", inboxId)
			.query(String.class)
			.single()).isEqualTo("PROCESSED");
	}

	@Test
	@DisplayName("S19 리뷰 2차: 보완 중 커밋 하나의 조회만 거절되면(404) 그 커밋만 빼고 앞뒤 커밋은 반영한다. 경고 로그와 rejected 지표를 남긴다 (사람이 정함 \"Skip only that commit\")")
	void rejectedCommitIsSkippedAndOthersAreRecorded(CapturedOutput output) {
		String before = PushPayloads.newSha();
		String first = PushPayloads.newSha();
		String rejected = PushPayloads.newSha();
		String last = PushPayloads.newSha();
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, last, 3, List.of(new ComparedCommit(first, BOJ_MESSAGE),
				new ComparedCommit(rejected, "README 고침"), new ComparedCommit(last, BOJ_MESSAGE_2)));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, first, ChangedFile.of(BOJ_FILE, "added"));
		GithubApiStub.stubCommitFailure(PushPayloads.FULL_NAME, rejected, 404);
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, last, ChangedFile.of(BOJ_FILE_2, "added"));
		double rejectedBefore = counter(SUPPLEMENTED, "result", "rejected");
		double supplementedBefore = counter(SUPPLEMENTED, "result", "supplemented");
		String delivery = newDeliveryId();

		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, last));

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(solves()).extracting(SolveRow::commitSha).containsExactly(first, last);
		assertThat(output.getOut()).contains("WARN").contains("delivery=" + delivery).contains("status=404")
			.doesNotContain(rejected);
		assertThat(counter(SUPPLEMENTED, "result", "rejected") - rejectedBefore).as("다 보완하지 못한 push").isEqualTo(1.0);
		assertThat(counter(SUPPLEMENTED, "result", "supplemented") - supplementedBefore).isZero();
	}

	// --- S19 리뷰 반영 (PR #103 CodeRabbit 3차) ---

	@Test
	@DisplayName("S19 리뷰 3차: 관리자 재처리가 보완할 커밋을 GitHub에서 받는 동안 DB 연결을 잡지 않는다 (요청에 묶인 EntityManager가 준비 단계의 연결을 요청 끝까지 들고 있지 않음)")
	void adminReprocessDoesNotHoldDbConnectionWhileCallingGithub() throws Exception {
		String before = PushPayloads.newSha();
		String solution = PushPayloads.newSha();
		long inboxId = failedEmptyPush(before, solution);
		HikariPoolMXBean pool = this.dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
		AtomicInteger activeWhileComparing = new AtomicInteger(-1);
		// 풀 전체의 수라 다른 스레드(Spring Session의 만료 세션 정리, 매분 0초)가 잠깐 빌려 가면 1이 될 수 있어, 여러 번 읽어 가장 작은 값을 본다.
		// 요청의 EntityManager가 연결을 쥐고 있으면 가장 작은 값도 1 이상이다.
		GithubApiStub.beforeNextCompareResponse(() -> activeWhileComparing.set(fewestActiveConnections(pool)));

		MvcTestResult result = adminReprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(TestApi.json(result).get("status").asString()).isEqualTo("PROCESSED");
		assertThat(solves()).extracting(SolveRow::commitSha).containsExactly(solution);
		assertThat(activeWhileComparing.get()).as("compare 응답을 기다리는 동안 풀에서 빌려 간 연결 수 (여러 번 읽은 가장 작은 값)")
			.isZero();
	}

	// --- 도우미 ---

	/**
	 * 커밋 목록이 빈 main push가 compare 500으로 처리 실패(FAILED)한 행을 만들고, compare·커밋 조회를 성공으로 바꿔 둔다 (관리자 재처리가 보완할
	 * 수 있게).
	 */
	private long failedEmptyPush(String before, String solution) {
		GithubApiStub.stubCompareFailure(PushPayloads.FULL_NAME, before, solution, 500);
		String delivery = newDeliveryId();
		sendSigned("push", delivery, PushPayloads.withoutCommits(repoId, PushPayloads.MAIN, before, solution));
		InboxRow failed = onlyInboxRow(delivery);
		assertThat(failed.status()).isEqualTo("FAILED");
		GithubApiStub.stubCompare(PushPayloads.FULL_NAME, before, solution, 1,
				List.of(new ComparedCommit(solution, BOJ_MESSAGE)));
		GithubApiStub.stubCommitFiles(PushPayloads.FULL_NAME, solution, ChangedFile.of(BOJ_FILE, "added"));
		return failed.id();
	}

	/** 풀에서 빌려 간 연결 수를 10ms 간격으로 10번 읽어 가장 작은 값을 준다. */
	private static int fewestActiveConnections(HikariPoolMXBean pool) {
		int fewest = Integer.MAX_VALUE;
		for (int i = 0; i < 10; i++) {
			fewest = Math.min(fewest, pool.getActiveConnections());
			try {
				Thread.sleep(10);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		return fewest;
	}

	/** 관리자 도구의 다시 처리 ({@code POST /admin/webhook-inbox/{id}/reprocess}). 실제 요청이라 open-in-view가 켜진 경로다. */
	private MvcTestResult adminReprocess(long inboxId) {
		return new TestApi(mvc, jdbc).postJson(AdminUsers.adminUserId(jdbc), "/admin/webhook-inbox/{id}/reprocess", "{}",
				inboxId);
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

	private byte[] pushWithCommit(String before, Commit commit) {
		tools.jackson.databind.node.ObjectNode root = (tools.jackson.databind.node.ObjectNode) JSON
			.readTree(PushPayloads.push(repoId, PushPayloads.MAIN, List.of(commit)));
		root.put("before", before);
		return JSON.writeValueAsBytes(root);
	}

	private static List<LoggedRequest> requestsContaining(List<LoggedRequest> requests, String part) {
		return requests.stream().filter(request -> request.getUrl().contains(part)).toList();
	}

	/** 풀이가 아닌 파일 {@code count}개 (바뀐 파일이 많은 커밋을 만들 때). */
	private static List<ChangedFile> notes(int count) {
		List<ChangedFile> files = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			files.add(ChangedFile.of("notes/note-" + i + ".md", "added"));
		}
		return files;
	}

	/** 다른 트랜잭션이 잡은 행 잠금을 누가 기다릴 때까지 기다린다. */
	private void awaitLockWait() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (System.nanoTime() < deadline) {
			Long waiting = jdbc.sql("""
					select count(*) from pg_stat_activity
					where datname = current_database() and wait_event_type = 'Lock'
					""").query(Long.class).single();
			if (waiting > 0) {
				return;
			}
			Thread.sleep(20);
		}
		throw new IllegalStateException("30초 안에 잠금을 기다리는 처리가 없었어요");
	}

	private List<SolveRow> solves() {
		return solvesOf(user.id());
	}

	private List<SolveRow> solvesOf(long userId) {
		return jdbc.sql("""
				select source, status, platform, problem_no, commit_sha, raw_path, received_at
				from studybot.solve_records where user_id = :userId order by id
				""")
			.param("userId", userId)
			.query((rs, rowNum) -> new SolveRow(rs.getString("source"), rs.getString("status"), rs.getString("platform"),
					rs.getString("problem_no"), rs.getString("commit_sha"), rs.getString("raw_path"),
					rs.getObject("received_at", OffsetDateTime.class).toInstant()))
			.list();
	}

	private double counter(String name, String... tags) {
		Counter counter = meterRegistry.find(name).tags(tags).counter();
		return counter == null ? 0.0 : counter.count();
	}

	private record SolveRow(String source, String status, String platform, String problemNo, String commitSha,
			String rawPath, Instant receivedAt) {
	}

}
