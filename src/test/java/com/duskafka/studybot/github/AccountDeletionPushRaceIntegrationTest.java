package com.duskafka.studybot.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import java.sql.Timestamp;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S15 계정 삭제와 push 처리의 경합 (결정 제안서 011 '잠금'). 삭제 트랜잭션은 사용자 행을 {@code FOR UPDATE}로 잠그고, push 처리는 풀이를
 * 기록하기 전에 같은 행을 {@code FOR KEY SHARE}로 확인한다. 그래서 삭제와 겹친 push는 삭제가 끝난 뒤 무시되고, 삭제한 사용자의 풀이 기록이
 * 남지 않는다.
 *
 * <p>삭제 트랜잭션은 테스트가 직접 연다 (계정 삭제가 잡는 잠금과 같은 문장). push는 실제 웹훅 경로로 보낸다.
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

	@Test
	@DisplayName("S15: 삭제 트랜잭션이 사용자 행을 잠근 동안 온 push는 삭제가 끝난 뒤 무시되고 풀이 기록을 남기지 않는다")
	void pushDuringDeletionLeavesNoSolveRecord() throws Exception {
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		TestUser user = rows.newUser("race-pusher", clock.instant());
		long installationId = rows.insertLinkedInstallation(user, clock.instant());
		long repoId = GithubConnectionRows.newRepoId();
		rows.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE", clock.instant());
		String deliveryId = UUID.randomUUID().toString();
		byte[] body = PushPayloads.push(repoId, PushPayloads.MAIN, List.of(Commit.adding(BOJ_MESSAGE, BOJ_FILE)));
		TransactionTemplate deletionTransaction = new TransactionTemplate(transactionManager);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<?> deletion = executor.submit(() -> deletionTransaction.executeWithoutResult(status -> {
				jdbc.sql("select id from studybot.users where id = :id and deleted_at is null for update")
					.param("id", user.id())
					.query(Long.class)
					.single();
				jdbc.sql("delete from studybot.linked_repositories where user_id = :id").param("id", user.id()).update();
				jdbc.sql("""
						update studybot.users set github_id = null, github_login = '탈퇴한 사용자', avatar_url = null,
							deleted_at = :now
						where id = :id
						""").param("now", Timestamp.from(clock.instant())).param("id", user.id()).update();
				locked.countDown();
				try {
					assertThat(release.await(20, TimeUnit.SECONDS)).isTrue();
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException(ex);
				}
			}));
			assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
			Future<MvcTestResult> push = executor.submit(() -> mvc.post()
				.uri("/webhooks/github")
				.contentType(MediaType.APPLICATION_JSON)
				.header("X-GitHub-Event", "push")
				.header("X-GitHub-Delivery", deliveryId)
				.header("X-Hub-Signature-256", WebhookSigner.sign(body))
				.content(body)
				.exchange());
			await().atMost(Duration.ofSeconds(10)).until(() -> waitingOnLock() > 0);
			release.countDown();
			deletion.get(20, TimeUnit.SECONDS);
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

	/** 행 잠금을 기다리는 연결 수. push 처리가 삭제 트랜잭션의 잠금에 막혔는지 본다. */
	private long waitingOnLock() {
		return jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and wait_event_type = 'Lock'
				""").query(Long.class).single();
	}

}
