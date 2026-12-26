package com.duskafka.studybot.auth;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.github.GithubApiStub;
import com.duskafka.studybot.github.GithubConnectionRows;
import com.duskafka.studybot.notification.PushReceiver;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * S15 후속: 계정 삭제와 겹친 다른 쓰기 요청 (PR #39 열린 질문 6, 사람이 정함 2026-11-29 "다섯 경로 모두"). 초대 수락, 수동 인증, 푸시 구독
 * 등록, 스터디 만들기는 이 사용자의 개인정보·멤버십을 새로 남기기 전에 사용자 행을 잠가 확인한다
 * ({@code UserDirectory#requireActive}, 개수 한도가 있는 셋은 {@code requireActiveInTurn}). 그래서 삭제가 커밋되기 전에 들어온 요청은 삭제가 끝날 때까지 기다렸다가 401로 끝나고, 아무것도
 * 남기지 않는다.
 *
 * <p>실제 {@code DELETE /api/me}를 부른다. 삭제가 다른 데이터를 다 지운 뒤 커밋하기 전에 멈추도록, 테스트가 그 사용자의 설치 행을 먼저 잠가
 * 둔다 (github 단계가 설치 행을 지울 때 기다림, {@code github.AccountDeletionPushRaceIntegrationTest}와 같은 방식). 그 사이에 쓰기 요청을
 * 보낸다. 요청 쪽의 탈퇴 확인 필터는 커밋된 상태(아직 탈퇴 전)를 보므로 지나가고, 서비스의 사용자 행 확인이 막는다.
 */
@IntegrationTest
class AccountDeletionWriteRaceIntegrationTest {

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private GithubConnectionRows github;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		github = new GithubConnectionRows(jdbc);
		api = new TestApi(mvc, jdbc);
		clock.setInstant(seoul(NOV_20, 10, 0));
		api.getAnonymous("/actuator/health");
	}

	@Test
	@DisplayName("S15 후속: 계정 삭제가 커밋되기 전에 온 초대 수락은 삭제가 끝난 뒤 401이고 멤버십을 남기지 않는다")
	void invitationAcceptDuringDeletion() throws Exception {
		long owner = rows.newUser("race-invite-owner");
		long studyId = TestApi.json(api.postJson(owner, "/api/studies", "{\"name\": \"경합 초대\", \"mode\": \"GROUP\"}"))
			.get("id")
			.asLong();
		String token = TestApi.json(api.postJson(owner, "/api/studies/{id}/invitations", "{}", studyId))
			.get("token")
			.asString();
		long leaver = rows.newUser("race-invite-leaver");

		MvcTestResult accept = whileDeletionPaused(leaver,
				() -> api.postJson(leaver, "/api/invitations/{token}/accept", "{}", token));

		assertThat(accept).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(count("memberships", leaver)).as("탈퇴한 사용자의 멤버십").isZero();
	}

	@Test
	@DisplayName("S05 후속: 계정 삭제가 커밋되기 전에 온 초대 만들기는 삭제가 끝난 뒤 401이고 초대를 남기지 않는다")
	void invitationCreationDuringDeletion() throws Exception {
		long leaver = rows.newUser("race-new-invite-leaver");
		long studyId = groupStudy(leaver);

		MvcTestResult create = whileDeletionPaused(leaver,
				() -> api.postJson(leaver, "/api/studies/{id}/invitations", "{}", studyId));

		assertThat(create).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(count("invitations", "created_by", leaver)).as("탈퇴한 사용자가 만든 초대").isZero();
	}

	@Test
	@DisplayName("S05 후속: 초대 만들기가 스터디 행을 기다리는 동안 계정 삭제가 와도 교착 없이 둘 다 끝난다")
	void deletionWhileInvitationCreationWaits() throws Exception {
		long owner = rows.newUser("race-new-invite-owner");
		long studyId = groupStudy(owner);
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			List<Future<MvcTestResult>> running = new TransactionTemplate(transactionManager).execute(status -> {
				jdbc.sql("select id from studybot.studies where id = :id for no key update")
					.param("id", studyId)
					.query(Long.class)
					.single();
				long waitingBefore = waitingOnLock();
				Future<MvcTestResult> create = executor
					.submit(() -> api.postJson(owner, "/api/studies/{id}/invitations", "{}", studyId));
				await().atMost(Duration.ofSeconds(10)).until(() -> waitingOnLock() == waitingBefore + 1);
				Future<MvcTestResult> deletion = executor.submit(() -> api.delete(owner, "/api/me"));
				await().atMost(Duration.ofSeconds(10)).until(() -> waitingOnLock() == waitingBefore + 2);
				return List.of(create, deletion);
			});

			assertThat(running.get(0).get(20, TimeUnit.SECONDS)).as("초대 만들기").hasStatus(HttpStatus.CREATED);
			assertThat(running.get(1).get(20, TimeUnit.SECONDS)).as("계정 삭제").hasStatus(HttpStatus.OK);
		}
	}

	@Test
	@DisplayName("S15 후속: 계정 삭제가 커밋되기 전에 온 푸시 구독 등록은 삭제가 끝난 뒤 401이고 구독을 남기지 않는다")
	void pushSubscriptionDuringDeletion() throws Exception {
		long leaver = rows.newUser("race-push-leaver");
		PushReceiver receiver = PushReceiver.create();
		ObjectNode body = JSON.createObjectNode();
		body.put("endpoint", "https://fcm.googleapis.com/fcm/send/" + UUID.randomUUID());
		body.putNull("expirationTime");
		body.putObject("keys").put("p256dh", receiver.p256dh()).put("auth", receiver.auth());

		MvcTestResult register = whileDeletionPaused(leaver,
				() -> api.postJson(leaver, "/api/me/push-subscriptions", body.toString()));

		assertThat(register).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(count("push_subscriptions", leaver)).as("탈퇴한 사용자의 푸시 구독").isZero();
	}

	@Test
	@DisplayName("S28: 계정 삭제가 커밋되기 전에 온 알림 설정 저장은 삭제가 끝난 뒤 401이고 설정을 남기지 않는다")
	void notificationSettingsDuringDeletion() throws Exception {
		long leaver = rows.newUser("race-settings-leaver");

		MvcTestResult save = whileDeletionPaused(leaver,
				() -> api.putJson(leaver, "/api/me/notification-settings", "{\"secondReminderMinutes\": 60}"));

		assertThat(save).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(count("notification_settings", leaver)).as("탈퇴한 사용자의 알림 설정").isZero();
	}

	@Test
	@DisplayName("S15 후속: 계정 삭제가 커밋되기 전에 온 스터디 만들기는 삭제가 끝난 뒤 401이고 탈퇴한 사용자가 방장인 스터디를 남기지 않는다")
	void studyCreationDuringDeletion() throws Exception {
		long leaver = rows.newUser("race-study-leaver");

		MvcTestResult create = whileDeletionPaused(leaver,
				() -> api.postJson(leaver, "/api/studies", "{\"name\": \"경합 스터디\", \"mode\": \"GROUP\"}"));

		assertThat(create).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(count("studies", "owner_id", leaver)).as("탈퇴한 사용자가 방장인 스터디").isZero();
		assertThat(count("memberships", leaver)).isZero();
	}

	@Test
	@DisplayName("S15 후속: 계정 삭제가 커밋되기 전에 온 수동 인증은 삭제가 끝난 뒤 401이고 수동 인증·풀이 기록을 남기지 않는다")
	void selfReportDuringDeletion() throws Exception {
		long leaver = rows.newUser("race-report-leaver");
		TestStudy study = rows.standardStudy(leaver);

		MvcTestResult report = whileDeletionPaused(leaver, () -> api.postJson(leaver,
				"/api/studies/{id}/self-reports", "{\"studyDay\": \"2026-11-20\", \"platform\": \"BOJ\", \"problemNo\": \"1000\"}",
				study.studyId()));

		assertThat(report).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(count("self_reports", leaver)).as("탈퇴한 사용자의 수동 인증").isZero();
		assertThat(count("solve_records", leaver)).as("탈퇴한 사용자의 풀이 기록").isZero();
	}

	@Test
	@DisplayName("S15 후속: 탈퇴한 사용자의 남은 인증 주체로는 상태를 바꾸는 요청을 하지 못한다 (요청마다 탈퇴 확인, 401)")
	void deletedPrincipalCannotWrite() {
		long user = rows.newUser("deleted-principal");
		long githubId = jdbc.sql("select github_id from studybot.users where id = :id")
			.param("id", user)
			.query(Long.class)
			.single();
		jdbc.sql("""
				update studybot.users set github_id = null, github_login = '탈퇴한 사용자', avatar_url = null, deleted_at = :now
				where id = :id
				""").param("now", Timestamp.from(clock.instant())).param("id", user).update();
		LoginUser principal = new LoginUser(user, githubId);

		MvcTestResult create = mvc.post()
			.uri("/api/studies")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\": \"남은 주체\", \"mode\": \"GROUP\"}")
			.cookie(new Cookie("XSRF-TOKEN", "t"))
			.header("X-XSRF-TOKEN", "t")
			.with(authentication(new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "github")))
			.exchange();

		assertThat(create).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(count("studies", "owner_id", user)).isZero();
	}

	/**
	 * 이 사용자의 계정 삭제를 커밋 직전에 멈춘 채 쓰기 요청을 보내고, 그 요청이 삭제를 기다리기 시작하면 삭제를 끝낸다.
	 *
	 * @return 쓰기 요청의 응답
	 */
	private MvcTestResult whileDeletionPaused(long userId, Callable<MvcTestResult> write) throws Exception {
		Map<String, Object> user = jdbc.sql("select github_id, github_login from studybot.users where id = :id")
			.param("id", userId)
			.query()
			.singleRow();
		long installationId = github.insertLinkedInstallation(
				new GithubConnectionRows.TestUser(userId, (Long) user.get("github_id"), (String) user.get("github_login")),
				clock.instant());
		GithubApiStub.stubDeleteInstallation(installationId, 202);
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
			Future<MvcTestResult> deletion = executor.submit(() -> api.delete(userId, "/api/me"));
			await().atMost(Duration.ofSeconds(10)).until(() -> waitingOnLock() > waitingBefore);
			Future<MvcTestResult> writeResult = executor.submit(write);
			await().atMost(Duration.ofSeconds(10))
				.alias("쓰기 요청이 삭제 트랜잭션의 사용자 행 잠금에 막힌다")
				.until(() -> waitingOnLock() > waitingBefore + 1);
			release.countDown();
			installationLock.get(20, TimeUnit.SECONDS);
			assertThat(deletion.get(20, TimeUnit.SECONDS)).hasStatus(HttpStatus.OK);
			return writeResult.get(20, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}
	}

	private long groupStudy(long ownerId) {
		return TestApi.json(api.postJson(ownerId, "/api/studies", "{\"name\": \"경합 초대 만들기\", \"mode\": \"GROUP\"}"))
			.get("id")
			.asLong();
	}

	private long count(String table, long userId) {
		return count(table, "user_id", userId);
	}

	private long count(String table, String column, long value) {
		return jdbc.sql("select count(*) from studybot." + table + " where " + column + " = :value")
			.param("value", value)
			.query(Long.class)
			.single();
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
