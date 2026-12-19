package com.duskafka.studybot.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import com.duskafka.studybot.github.inbox.InboxProcessor;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S15 계정 삭제와 push 처리의 경합 (결정 제안서 011 '잠금'). 계정 삭제는 사용자 행을 {@code FOR UPDATE}로 잠그고, push 처리는 풀이를
 * 기록하기 전에 같은 행을 {@code FOR KEY SHARE}로 확인한다. 그래서 삭제와 겹친 push는 삭제가 끝난 뒤 무시되고, 삭제한 사용자의 풀이 기록이
 * 남지 않는다.
 *
 * <p>실제 {@code DELETE /api/me}를 부른다. 삭제가 풀이 기록을 지운 뒤 커밋하기 전에 멈추도록, 테스트가 그 사용자의 설치 행을 먼저 잠가 둔다
 * (github 단계가 설치 행을 지울 때 기다림). 그 사이에 push를 보낸다. push는 실제 웹훅 경로로 보낸다.
 */
@IntegrationTest
class AccountDeletionPushRaceIntegrationTest {

	private static final String BOJ_MESSAGE = "[Bronze V] Title: A+B, Time: 0 ms, Memory: 14164 KB -BaekjoonHub";

	private static final String BOJ_FILE = "백준/Bronze/1000. A＋B/A＋B.java";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private InboxProcessor inboxProcessor;

	@Test
	@DisplayName("S15: 계정 삭제가 커밋되기 전에 온 push는 삭제가 끝날 때까지 기다렸다가 무시되고 풀이 기록을 남기지 않는다")
	void pushDuringDeletionLeavesNoSolveRecord() throws Exception {
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		TestUser user = rows.newUser("race-pusher", clock.instant());
		long installationId = rows.insertLinkedInstallation(user, clock.instant());
		long repoId = GithubConnectionRows.newRepoId();
		rows.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE", clock.instant());
		GithubApiStub.stubDeleteInstallation(installationId, 202);
		TestApi api = new TestApi(mvc, jdbc);
		api.getAnonymous("/actuator/health");
		String deliveryId = UUID.randomUUID().toString();
		byte[] body = PushPayloads.push(repoId, PushPayloads.MAIN, List.of(Commit.adding(BOJ_MESSAGE, BOJ_FILE)));
		TransactionTemplate blocker = new TransactionTemplate(transactionManager);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(3);
		try {
			Future<?> installationLock = executor.submit(() -> blocker.executeWithoutResult(status -> {
				jdbc.sql("select installation_id from studybot.github_installations where installation_id = :id for update")
					.param("id", installationId)
					.query(Long.class)
					.single();
				locked.countDown();
				awaitQuietly(release);
			}));
			assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
			long waitingBefore = waitingOnLock();
			Future<MvcTestResult> deletion = executor.submit(() -> api.delete(user.id(), "/api/me"));
			await().atMost(Duration.ofSeconds(10)).until(() -> waitingOnLock() > waitingBefore);
			Future<MvcTestResult> push = executor.submit(() -> {
				MvcTestResult received = mvc.post()
					.uri("/webhooks/github")
					.contentType(MediaType.APPLICATION_JSON)
					.header("X-GitHub-Event", "push")
					.header("X-GitHub-Delivery", deliveryId)
					.header("X-Hub-Signature-256", WebhookSigner.sign(body))
					.content(body)
					.exchange();
				// S18부터 수신은 저장만 하고 워커가 처리한다. 워커 스케줄은 테스트에서 꺼져 있어 워커처럼 그 행을 처리한다
				// (사람이 정함, 2026-12-18 S18 세션 "레이스 테스트 2개는 본문에 워커 처리 호출을 더함").
				processInbox(deliveryId);
				return received;
			});
			await().atMost(Duration.ofSeconds(10))
				.alias("push가 삭제 트랜잭션의 사용자 행 잠금에 막힌다")
				.until(() -> waitingOnLock() > waitingBefore + 1);
			release.countDown();
			installationLock.get(20, TimeUnit.SECONDS);
			assertThat(deletion.get(20, TimeUnit.SECONDS)).hasStatus(HttpStatus.OK);
			assertThat(push.get(20, TimeUnit.SECONDS)).hasStatus(202);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}

		assertThat(jdbc.sql("select count(*) from studybot.solve_records where user_id = :id")
			.param("id", user.id())
			.query(Long.class)
			.single()).as("삭제한 사용자의 풀이 기록").isZero();
		assertThat(jdbc.sql("select status from studybot.webhook_inbox where delivery_id = :delivery")
			.param("delivery", deliveryId)
			.query(String.class)
			.single()).isEqualTo("IGNORED");
	}

	/** 그 전달의 수신함 행을 워커와 같은 처리로 한 번 처리한다 (S18). */
	private void processInbox(String deliveryId) {
		long inboxId = jdbc.sql("select id from studybot.webhook_inbox where delivery_id = :delivery")
			.param("delivery", deliveryId)
			.query(Long.class)
			.single();
		inboxProcessor.process(inboxId);
	}

	/** 행 잠금을 기다리는 연결 수. */
	private long waitingOnLock() {
		return jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and wait_event_type = 'Lock'
				""").query(Long.class).single();
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("잠금을 풀라는 신호가 오지 않았다");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}
