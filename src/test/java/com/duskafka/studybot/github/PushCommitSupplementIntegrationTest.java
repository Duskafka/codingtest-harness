package com.duskafka.studybot.github;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.github.GithubApiStub.ChangedFile;
import com.duskafka.studybot.github.GithubApiStub.ComparedCommit;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import com.duskafka.studybot.github.inbox.InboxOutcome;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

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

	private static final String SUPPLEMENTED = "studybot.webhook.push.commits_supplemented";

	@Autowired
	private MeterRegistry meterRegistry;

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

	// --- 도우미 ---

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

	private List<SolveRow> solves() {
		return jdbc.sql("""
				select source, status, platform, problem_no, commit_sha, raw_path, received_at
				from studybot.solve_records where user_id = :userId order by id
				""")
			.param("userId", user.id())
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
