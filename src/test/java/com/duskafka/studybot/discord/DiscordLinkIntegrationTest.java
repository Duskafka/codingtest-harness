package com.duskafka.studybot.discord;

import static com.duskafka.studybot.discord.DiscordInteractions.commandBody;
import static com.duskafka.studybot.discord.DiscordInteractions.newDiscordUserId;
import static com.duskafka.studybot.discord.DiscordInteractions.newInteractionId;
import static com.duskafka.studybot.discord.DiscordInteractions.textOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.RateLimitedRequests;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * S30 수용 기준: 1회용 코드로 디스코드 계정 잇기 (만들 것 3). 웹에서 코드를 받고({@code POST /api/me/discord-link/code}) 디스코드에서
 * {@code /연결}로 넣는다. 계정 삭제 때 지우는 것은 DiscordAccountDeletionIntegrationTest가 본다.
 */
@IntegrationTest
class DiscordLinkIntegrationTest {

	private static final Instant NOW = Instant.parse("2026-11-20T12:00:00Z");

	private static final String INVALID_CODE = "코드가 맞지 않거나 만료됐어요";

	private static final String ALREADY_LINKED = "이미 연결";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private DiscordInteractions discord;

	private DiscordRows links;

	private TestApi api;

	private StudyDayRows rows;

	private long user;

	@BeforeEach
	void setUp() {
		clock.setInstant(NOW);
		discord = new DiscordInteractions(mvc, clock);
		links = new DiscordRows(jdbc);
		api = new TestApi(mvc, jdbc);
		rows = new StudyDayRows(jdbc);
		user = rows.newUser("s30-link");
	}

	// --- 코드 발급 ---

	@Test
	@DisplayName("S30: 코드를 받으면 201과 10분 뒤의 만료 시각을 준다. DB에는 해시만 남는다")
	void codeIsIssuedOnceAndStoredAsHash() throws Exception {
		MvcTestResult result = api.postJson(user, "/api/me/discord-link/code", "");

		assertThat(result).hasStatus(201);
		JsonNode body = TestApi.json(result);
		String code = body.path("code").asString();
		assertThat(code).matches("[2-9A-Z]{4}-[2-9A-Z]{4}");
		assertThat(Instant.parse(body.path("expiresAt").asString())).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
		assertThat(links.codeHashOf(user)).hasValue(MessageDigest.getInstance("SHA-256")
			.digest(code.replace("-", "").getBytes(StandardCharsets.US_ASCII)));
	}

	@Test
	@DisplayName("S30: 연결 상태는 연결하기 전에는 linkedAt이 비어 있고, 연결하면 그 시각이다. 디스코드 사용자 ID는 주지 않는다")
	void statusShowsWhenItWasLinked() {
		JsonNode before = TestApi.json(api.get(user, "/api/me/discord-link"));
		assertThat(before.path("available").asBoolean()).isTrue();
		assertThat(before.path("linkedAt").isNull()).isTrue();

		long discordUser = newDiscordUserId();
		String code = newCode(user);
		clock.advance(Duration.ofMinutes(3));
		discord.command(discordUser, "연결", "코드", code);

		JsonNode after = TestApi.json(api.get(user, "/api/me/discord-link"));
		assertThat(Instant.parse(after.path("linkedAt").asString())).isEqualTo(NOW.plus(Duration.ofMinutes(3)));
		assertThat(after.toString()).doesNotContain(Long.toString(discordUser));
	}

	@Test
	@DisplayName("S30: 코드를 새로 받으면 앞에 받은 코드는 쓸 수 없다")
	void newCodeReplacesTheOldOne() {
		String old = newCode(user);
		String latest = newCode(user);
		long discordUser = newDiscordUserId();

		assertThat(link(discordUser, old)).contains(INVALID_CODE);
		assertThat(links.discordUserOf(user)).isEmpty();

		link(discordUser, latest);
		assertThat(links.discordUserOf(user)).contains(discordUser);
	}

	@Test
	@DisplayName("S30: 이미 연결한 사용자는 코드를 받을 수 없다 (409). 먼저 해제해야 한다")
	void linkedUserCannotIssueCodes() {
		links.link(user);

		MvcTestResult result = api.postJson(user, "/api/me/discord-link/code", "");

		assertThat(result).hasStatus(409);
		assertThat(TestApi.json(result).path("code").asString()).isEqualTo("DISCORD_ALREADY_LINKED");
		assertThat(links.codeHashOf(user)).isEmpty();
	}

	@Test
	@DisplayName("S30: 로그인하지 않으면 연결 상태를 보거나 코드를 받을 수 없다 (401)")
	void loginIsRequired() {
		assertThat(api.getAnonymous("/api/me/discord-link")).hasStatus(401);
		assertThat(api.postJsonAnonymous("/api/me/discord-link/code", "")).hasStatus(401);
	}

	// --- /연결 ---

	@Test
	@DisplayName("S30: /연결에 코드를 넣으면 그 코드를 받은 사용자에게 이어지고, 어느 계정인지 알려 준다. 코드는 지운다")
	void codeLinksTheDiscordAccount() {
		long discordUser = newDiscordUserId();

		String reply = link(discordUser, newCode(user));

		assertThat(reply).contains("연결했어요", loginOf(user), "/현황", "/면제");
		assertThat(links.discordUserOf(user)).contains(discordUser);
		assertThat(links.codeHashOf(user)).isEmpty();
	}

	@Test
	@DisplayName("S30: 소문자로 치거나 줄표를 빼도 이어진다")
	void typedCodeIsForgiving() {
		long discordUser = newDiscordUserId();

		link(discordUser, " " + newCode(user).replace("-", "").toLowerCase(java.util.Locale.ROOT) + " ");

		assertThat(links.discordUserOf(user)).contains(discordUser);
	}

	@Test
	@DisplayName("S30: 코드는 한 번만 쓸 수 있다. 다른 디스코드 계정이 같은 코드를 또 넣으면 거절한다")
	void codeWorksOnlyOnce() {
		String code = newCode(user);
		long first = newDiscordUserId();
		long second = newDiscordUserId();

		link(first, code);

		assertThat(link(second, code)).contains(INVALID_CODE);
		assertThat(links.discordUserOf(user)).contains(first);
		assertThat(links.usersOf(second)).isEmpty();
	}

	@Test
	@DisplayName("S30: 코드는 10분이 지나면 거절한다. 10분 전까지는 받는다")
	void codeExpires() {
		String expired = newCode(user);
		clock.advance(Duration.ofMinutes(10));
		assertThat(link(newDiscordUserId(), expired)).contains(INVALID_CODE);
		assertThat(links.discordUserOf(user)).isEmpty();

		String fresh = newCode(user);
		clock.advance(Duration.ofMinutes(10).minusSeconds(1));
		long discordUser = newDiscordUserId();
		link(discordUser, fresh);
		assertThat(links.discordUserOf(user)).contains(discordUser);
	}

	@Test
	@DisplayName("S30: 틀린 코드, 모양이 다른 코드, 빈 코드는 모두 같은 말로 거절하고 새 코드를 받을 곳을 알려 준다")
	void wrongCodesAreRejectedAlike() {
		newCode(user);

		for (String wrong : List.of("ABCD-2345", "코드", "", "ABCD-23456789")) {
			assertThat(link(newDiscordUserId(), wrong)).as(wrong)
				.contains(INVALID_CODE, "https://studybot.example.invalid/notifications");
		}
		assertThat(textOf(discord.command(newDiscordUserId(), "연결"))).contains(INVALID_CODE);
		assertThat(links.discordUserOf(user)).isEmpty();
	}

	@Test
	@DisplayName("S30: 한 디스코드 계정은 한 사용자에게만 이어진다. 이미 이어진 계정은 다른 코드로 옮길 수 없고, 그 코드는 그대로 쓸 수 있다")
	void oneDiscordAccountBelongsToOneUser() {
		long discordUser = links.link(user);
		long other = rows.newUser("s30-link-other");
		String code = newCode(other);

		String reply = link(discordUser, code);

		assertThat(reply).contains(ALREADY_LINKED).doesNotContain(loginOf(user), loginOf(other));
		assertThat(links.usersOf(discordUser)).containsExactly(user);
		assertThat(links.discordUserOf(other)).isEmpty();

		long another = newDiscordUserId();
		link(another, code);
		assertThat(links.discordUserOf(other)).contains(another);
	}

	@Test
	@DisplayName("S30: 한 사용자는 디스코드 계정 하나에만 이어진다. 코드를 받은 뒤 다른 길로 이어졌으면 그 코드는 거절한다")
	void oneUserHasOneDiscordAccount() {
		String code = newCode(user);
		long first = links.link(user);
		long second = newDiscordUserId();

		assertThat(link(second, code)).contains(ALREADY_LINKED);

		assertThat(links.discordUserOf(user)).contains(first);
		assertThat(links.usersOf(second)).isEmpty();
	}

	@Test
	@DisplayName("T19: 코드는 받은 사용자에게만 이어진다. 다른 사람이 해제해도 내 연결은 그대로다")
	void t19CodeBelongsToItsIssuer() {
		long other = rows.newUser("s30-link-other");
		String mine = newCode(user);
		String theirs = newCode(other);
		long discordUser = newDiscordUserId();

		link(discordUser, mine);
		assertThat(links.usersOf(discordUser)).containsExactly(user);
		assertThat(links.codeHashOf(other)).isPresent();

		assertThat(api.delete(other, "/api/me/discord-link")).hasStatus(204);
		assertThat(links.usersOf(discordUser)).containsExactly(user);
		assertThat(link(newDiscordUserId(), theirs)).contains(INVALID_CODE);
	}

	// --- 해제 ---

	@Test
	@DisplayName("S30: 해제하면 연결 행이 없고 명령은 다시 연결하라고 안내한다 (9.8). 두 번 해제해도 204다")
	void unlinkRemovesTheRow() {
		long discordUser = links.link(user);

		assertThat(api.delete(user, "/api/me/discord-link")).hasStatus(204);

		assertThat(links.discordUserOf(user)).isEmpty();
		assertThat(textOf(discord.command(discordUser, "현황"))).contains("/연결");
		assertThat(TestApi.json(api.get(user, "/api/me/discord-link")).path("linkedAt").isNull()).isTrue();
		assertThat(api.delete(user, "/api/me/discord-link")).hasStatus(204);
	}

	@Test
	@DisplayName("S30: 연결하기 전에 해제하면 받아 둔 코드도 쓸 수 없다")
	void unlinkAlsoRemovesTheUnusedCode() {
		String code = newCode(user);

		api.delete(user, "/api/me/discord-link");

		assertThat(links.codeHashOf(user)).isEmpty();
		assertThat(link(newDiscordUserId(), code)).contains(INVALID_CODE);
	}

	@Test
	@DisplayName("S30: 해제한 디스코드 계정은 다른 사용자에게 다시 이을 수 있다")
	void discordAccountCanBeLinkedAgainAfterUnlinking() {
		long discordUser = links.link(user);
		api.delete(user, "/api/me/discord-link");
		long other = rows.newUser("s30-link-other");

		link(discordUser, newCode(other));

		assertThat(links.usersOf(discordUser)).containsExactly(other);
	}

	// --- 다시 온 요청과 겹친 요청 ---

	@Test
	@DisplayName("S30: 같은 /연결 상호작용이 두 번 와도 한 번만 처리하고, 수신함에는 명령 이름만 남는다")
	void sameInteractionLinksOnce() {
		long discordUser = newDiscordUserId();
		String interactionId = newInteractionId();
		String code = newCode(user);
		String body = commandBody(interactionId, discordUser, "연결", Map.of("코드", code));

		assertThat(textOf(discord.send(body))).contains("연결했어요");
		assertThat(textOf(discord.send(body))).contains("이미 처리한 명령");

		assertThat(links.usersOf(discordUser)).containsExactly(user);
		assertThat(links.inbox(interactionId)).singleElement().satisfies(row -> {
			assertThat(row.status()).isEqualTo("PROCESSED");
			assertThat(row.payload()).contains("연결")
				.doesNotContain(code, code.replace("-", ""), Long.toString(discordUser), DiscordInteractions.TOKEN_PREFIX,
						DiscordInteractions.USERNAME);
		});
	}

	@Test
	@DisplayName("S30: 두 디스코드 계정이 같은 코드를 동시에 넣어도 한 계정만 이어진다")
	void simultaneousUseOfOneCodeLinksOnce() throws Exception {
		String code = newCode(user);
		long first = newDiscordUserId();
		long second = newDiscordUserId();

		List<String> replies = together(() -> link(first, code), () -> link(second, code));

		assertThat(replies).filteredOn(reply -> reply.contains("연결했어요")).hasSize(1);
		assertThat(replies).filteredOn(reply -> reply.contains(INVALID_CODE) || reply.contains(ALREADY_LINKED)).hasSize(1);
		assertThat(links.discordUserOf(user)).isPresent();
		assertThat(links.usersOf(first).size() + links.usersOf(second).size()).isEqualTo(1);
	}

	@Test
	@DisplayName("S30: 한 디스코드 계정이 두 사람의 코드를 동시에 넣어도 한 사람에게만 이어지고, 남은 코드는 그대로다")
	void simultaneousLinksOfOneDiscordAccountLinkOnce() throws Exception {
		long other = rows.newUser("s30-link-other");
		String mine = newCode(user);
		String theirs = newCode(other);
		long discordUser = newDiscordUserId();

		List<String> replies = together(() -> link(discordUser, mine), () -> link(discordUser, theirs));

		assertThat(replies).filteredOn(reply -> reply.contains("연결했어요")).hasSize(1);
		assertThat(replies).filteredOn(reply -> reply.contains(ALREADY_LINKED)).hasSize(1);
		assertThat(links.usersOf(discordUser)).hasSize(1);
		assertThat(List.of(links.codeHashOf(user).isPresent(), links.codeHashOf(other).isPresent()))
			.containsExactlyInAnyOrder(true, false);
	}

	@Test
	@DisplayName("S30: 연결하는 중에 웹에서 해제하면 막 이어진 연결까지 지운다. 해제했다고 답하고 연결을 남기지 않는다")
	void unlinkingWhileLinkingRemovesTheNewLink() throws Exception {
		String code = newCode(user);
		long discordUser = newDiscordUserId();
		long other = rows.newUser("s30-link-other");
		CountDownLatch inserted = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		try (ExecutorService executor = Executors.newFixedThreadPool(3)) {
			// 같은 디스코드 계정을 잇다가 마는 트랜잭션. /연결이 코드를 지운 뒤 연결을 넣으려다 이것을 기다린다
			Future<?> blocker = executor
				.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
					links.link(other, discordUser);
					inserted.countDown();
					awaitRelease(release);
					status.setRollbackOnly();
				}));
			assertThat(inserted.await(10, TimeUnit.SECONDS)).isTrue();
			Future<String> linking = executor.submit(() -> link(discordUser, code));
			awaitLockWait("insert into studybot.discord_links ");
			Future<MvcTestResult> unlinking = executor.submit(() -> api.delete(user, "/api/me/discord-link"));
			awaitLockWait("delete from studybot.discord_link_codes where user_id = $1");
			release.countDown();

			blocker.get(10, TimeUnit.SECONDS);
			assertThat(linking.get(10, TimeUnit.SECONDS)).contains("연결했어요");
			assertThat(unlinking.get(10, TimeUnit.SECONDS)).hasStatus(204);
		}
		finally {
			release.countDown();
		}
		assertThat(links.discordUserOf(user)).isEmpty();
	}

	private void awaitLockWait(String sqlPart) {
		await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20)).until(() -> links.someoneWaits(sqlPart));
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

	// --- 요청 수 제한 (9.7) ---

	@Test
	@DisplayName("S30: 코드 발급은 한 사람이 1분에 20번까지다. 넘으면 429이고 다른 사람은 받을 수 있다")
	void codeIssuingIsRateLimited() {
		for (int i = 1; i <= 20; i++) {
			assertThat(api.postJson(user, "/api/me/discord-link/code", "")).as("%d번째", i).hasStatus(201);
		}

		RateLimitedRequests.assertRejected(api.postJson(user, "/api/me/discord-link/code", ""));

		assertThat(api.postJson(rows.newUser("s30-link-other"), "/api/me/discord-link/code", "")).hasStatus(201);
	}

	@Test
	@DisplayName("S30: /연결은 한 디스코드 계정이 1분에 20번까지다. 넘으면 맞는 코드도 받지 않아서 코드를 맞혀 볼 수 없다")
	void linkAttemptsAreRateLimited() {
		String code = newCode(user);
		long discordUser = newDiscordUserId();
		for (int i = 1; i <= 20; i++) {
			assertThat(link(discordUser, "ABCD-2345")).as("%d번째", i).contains(INVALID_CODE);
		}

		assertThat(link(discordUser, code)).contains("요청이 너무 많아요");
		assertThat(links.discordUserOf(user)).isEmpty();

		clock.advance(Duration.ofSeconds(RateLimitedRequests.SECONDS_PER_REQUEST));
		assertThat(link(discordUser, code)).contains("연결했어요");
	}

	// --- 도우미 ---

	private String newCode(long userId) {
		MvcTestResult result = api.postJson(userId, "/api/me/discord-link/code", "");
		assertThat(result).hasStatus(201);
		return TestApi.json(result).path("code").asString();
	}

	private String link(long discordUserId, String code) {
		return textOf(discord.command(discordUserId, "연결", "코드", code));
	}

	private String loginOf(long userId) {
		return jdbc.sql("select github_login from studybot.users where id = :id")
			.param("id", userId)
			.query(String.class)
			.single();
	}

	/** 두 요청을 동시에 보낸다. */
	@SafeVarargs
	private static List<String> together(Callable<String>... requests) throws Exception {
		CyclicBarrier start = new CyclicBarrier(requests.length);
		try (ExecutorService executor = Executors.newFixedThreadPool(requests.length)) {
			List<Future<String>> running = new ArrayList<>();
			for (Callable<String> request : requests) {
				running.add(executor.submit(() -> {
					start.await(10, TimeUnit.SECONDS);
					return request.call();
				}));
			}
			List<String> replies = new ArrayList<>();
			for (Future<String> reply : running) {
				replies.add(reply.get(30, TimeUnit.SECONDS));
			}
			return replies;
		}
	}

}
