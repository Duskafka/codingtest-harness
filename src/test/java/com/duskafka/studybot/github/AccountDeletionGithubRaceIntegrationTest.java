package com.duskafka.studybot.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.auth.LoginUser;
import com.duskafka.studybot.github.GithubApiStub.Repo;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.InstallationPayloads.Account;
import com.duskafka.studybot.github.connection.GithubConnectionService;
import com.duskafka.studybot.github.inbox.InboxProcessor;
import com.duskafka.studybot.github.installation.GithubInstallationLinker;
import java.sql.Timestamp;
import java.time.Duration;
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
import org.springframework.web.ErrorResponseException;

/**
 * S15 후속: 계정 삭제와 GitHub 쪽 연결 (CodeRabbit PR #39 리뷰 3, PR #39 열린 질문 6). 설치 연결(created 웹훅, 로그인 뒤 잇기)과 레포
 * 연결은 이 사용자에게 무언가를 잇기 전에 사용자 행을 {@code FOR KEY SHARE}로 확인한다. 탈퇴했으면 잇지 않는다.
 */
@IntegrationTest
class AccountDeletionGithubRaceIntegrationTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private GithubInstallationLinker linker;

	@Autowired
	private InboxProcessor inboxProcessor;

	@Autowired
	private GithubConnectionService connections;

	@Test
	@DisplayName("S15 후속: 계정 삭제가 커밋되기 전에 온 설치 created 웹훅은 삭제가 끝난 뒤에도 탈퇴한 사용자에게 설치를 잇지 않는다")
	void installationCreatedDuringDeletionIsNotLinked() throws Exception {
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		TestUser user = rows.newUser("race-install", clock.instant());
		long existing = rows.insertLinkedInstallation(user, clock.instant());
		GithubApiStub.stubDeleteInstallation(existing, 202);
		long fresh = GithubConnectionRows.newInstallationId();
		byte[] body = InstallationPayloads.installation("created", fresh, Account.user(user.githubId()),
				Account.user(user.githubId()));
		TestApi api = new TestApi(mvc, jdbc);
		api.getAnonymous("/actuator/health");
		TransactionTemplate blocker = new TransactionTemplate(transactionManager);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(3);
		try {
			Future<?> installationLock = executor.submit(() -> blocker.executeWithoutResult(status -> {
				jdbc.sql("select installation_id from studybot.github_installations where installation_id = :id for update")
					.param("id", existing)
					.query(Long.class)
					.single();
				locked.countDown();
				awaitQuietly(release);
			}));
			assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
			long waitingBefore = waitingOnLock();
			Future<MvcTestResult> deletion = executor.submit(() -> api.delete(user.id(), "/api/me"));
			await().atMost(Duration.ofSeconds(10)).until(() -> waitingOnLock() > waitingBefore);
			String deliveryId = UUID.randomUUID().toString();
			Future<MvcTestResult> webhook = executor.submit(() -> {
				MvcTestResult received = mvc.post()
					.uri("/webhooks/github")
					.contentType(MediaType.APPLICATION_JSON)
					.header("X-GitHub-Event", "installation")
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
				.alias("설치 연결이 삭제 트랜잭션의 사용자 행 잠금에 막힌다")
				.until(() -> waitingOnLock() > waitingBefore + 1);
			release.countDown();
			installationLock.get(20, TimeUnit.SECONDS);
			assertThat(deletion.get(20, TimeUnit.SECONDS)).hasStatus(HttpStatus.OK);
			assertThat(webhook.get(20, TimeUnit.SECONDS)).hasStatus(202);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}

		GithubConnectionRows.InstallationRow row = rows.existingInstallation(fresh);
		assertThat(row.userId()).as("탈퇴한 사용자에게 잇지 않는다").isNull();
		// 잇지 않은 설치는 탈퇴 뒤 새로 설치한, 가입하지 않은 사람의 설치처럼 남는다 (9.8 '설치가 있는 동안'). PR #40 판단 기록
		assertThat(row.status()).isEqualTo("ACTIVE");
		assertThat(row.accountId()).as("계정 값은 설치가 있는 동안 남는다").isEqualTo(user.githubId());
	}

	@Test
	@DisplayName("S15 후속: 로그인 뒤 잇기(claim)는 그사이 탈퇴한 사용자에게 설치를 잇지 않는다")
	void loginClaimSkipsDeletedUser() {
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		TestUser user = rows.newUser("claim-deleted", clock.instant());
		long unclaimed = GithubConnectionRows.newInstallationId();
		rows.insertInstallation(unclaimed, null, user.githubId(), "User", user.githubId(), "ACTIVE", clock.instant());
		anonymize(user.id());

		int claimed = linker.claim(user.id(), user.githubId());

		assertThat(claimed).isZero();
		assertThat(rows.existingInstallation(unclaimed).userId()).isNull();
	}

	@Test
	@DisplayName("S15 후속: 탈퇴한 사용자의 레포 연결은 401이고 연결 행을 남기지 않는다")
	void repositoryLinkRejectsDeletedUser() {
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		TestUser user = rows.newUser("link-deleted", clock.instant());
		long installationId = rows.insertLinkedInstallation(user, clock.instant());
		long repoId = GithubConnectionRows.newRepoId();
		GithubApiStub.stubInstallationToken(installationId, clock.instant().plusSeconds(3600));
		GithubApiStub.stubRepositories(GithubApiStub.tokenFor(installationId, 1), Repo.of(repoId, user.login() + "/algo"));
		anonymize(user.id());

		assertThatThrownBy(() -> connections.link(new LoginUser(user.id(), user.githubId()), repoId))
			.isInstanceOfSatisfying(ErrorResponseException.class,
					ex -> assertThat(ex.getStatusCode().value()).isEqualTo(401));
		assertThat(rows.linksOf(user)).isEmpty();
	}

	private void anonymize(long userId) {
		jdbc.sql("""
				update studybot.users set github_id = null, github_login = '탈퇴한 사용자', avatar_url = null, deleted_at = :now
				where id = :id
				""").param("now", Timestamp.from(clock.instant())).param("id", userId).update();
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
