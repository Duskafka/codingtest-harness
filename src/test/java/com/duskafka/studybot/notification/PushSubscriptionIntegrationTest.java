package com.duskafka.studybot.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.RateLimitedRequests;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.notification.NotificationRows.SubscriptionRow;
import com.duskafka.studybot.progress.StudyDayRows;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 푸시 구독 API (S13 만들 것 5, api.md 4.4, T28, T19). {@code GET /api/push/vapid-public-key}(공개),
 * {@code POST /api/me/push-subscriptions}(로그인), {@code DELETE /api/me/push-subscriptions/{id}}(본인).
 */
@IntegrationTest
class PushSubscriptionIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	private StudyDayRows rows;

	private NotificationRows notifications;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		notifications = new NotificationRows(jdbc);
		api = new TestApi(mvc, jdbc);
	}

	private static String fcmEndpoint() {
		return "https://fcm.googleapis.com/fcm/send/" + UUID.randomUUID();
	}

	/** 브라우저 {@code PushSubscription.toJSON()} 모양. */
	private static String subscription(String endpoint, PushReceiver receiver) {
		ObjectNode node = JSON.createObjectNode();
		node.put("endpoint", endpoint);
		node.putNull("expirationTime");
		ObjectNode keys = node.putObject("keys");
		keys.put("p256dh", receiver.p256dh());
		keys.put("auth", receiver.auth());
		return JSON.writeValueAsString(node);
	}

	private MvcTestResult register(long userId, String endpoint, PushReceiver receiver) {
		return api.postJson(userId, "/api/me/push-subscriptions", subscription(endpoint, receiver));
	}

	@Test
	@DisplayName("VAPID 공개키는 로그인 없이 읽는다. 브라우저 applicationServerKey 형식(압축하지 않은 점의 base64url)이다")
	void vapidPublicKeyIsPublic() {
		MvcTestResult result = api.getAnonymous("/api/push/vapid-public-key");

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(TestApi.json(result).path("publicKey").asString())
			.isEqualTo(WebPushTestKeys.vapidPublicKeyBase64Url());
	}

	@Test
	@DisplayName("구독을 등록하면 201과 구독 ID를 주고 브라우저가 준 키를 그대로 저장한다")
	void registersSubscription() {
		long alice = rows.newUser("s13-sub");
		String endpoint = fcmEndpoint();
		PushReceiver receiver = PushReceiver.create();

		MvcTestResult result = register(alice, endpoint, receiver);

		assertThat(result).hasStatus(HttpStatus.CREATED);
		JsonNode body = TestApi.json(result);
		List<SubscriptionRow> saved = notifications.subscriptionsByEndpoint(endpoint);
		assertThat(saved).singleElement().satisfies(row -> {
			assertThat(row.id()).isEqualTo(body.path("id").asLong());
			assertThat(row.userId()).isEqualTo(alice);
			assertThat(row.p256dh()).isEqualTo(receiver.p256dh());
			assertThat(row.auth()).isEqualTo(receiver.auth());
		});
		assertThat(body.path("createdAt").isMissingNode()).isFalse();
	}

	@Test
	@DisplayName("같은 endpoint를 다시 등록하면 새 행을 만들지 않고 키와 사용자를 지금 값으로 바꾼다 (기기 하나에 구독 하나)")
	void reRegisteringSameEndpointUpdatesInPlace() {
		long alice = rows.newUser("s13-sub-again");
		long bob = rows.newUser("s13-sub-other");
		String endpoint = fcmEndpoint();
		long first = TestApi.json(register(alice, endpoint, PushReceiver.create())).path("id").asLong();
		PushReceiver renewed = PushReceiver.create();

		MvcTestResult result = register(bob, endpoint, renewed);

		assertThat(result).hasStatus(HttpStatus.CREATED);
		assertThat(TestApi.json(result).path("id").asLong()).isEqualTo(first);
		assertThat(notifications.subscriptionsByEndpoint(endpoint)).singleElement().satisfies(row -> {
			assertThat(row.userId()).isEqualTo(bob);
			assertThat(row.p256dh()).isEqualTo(renewed.p256dh());
			assertThat(row.auth()).isEqualTo(renewed.auth());
		});
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://updates.push.services.mozilla.com/wpush/v2/gAAAAABexample",
			"https://web.push.apple.com/QGuQyavXutnMH8example", "https://wns2-par02p.notify.windows.com/w/?token=BQYAAABexample" })
	@DisplayName("T28: 알려진 푸시 서비스(Mozilla, Apple, Windows)의 주소는 받는다")
	void t28KnownPushServicesAreAccepted(String endpoint) {
		long alice = rows.newUser("s13-known");

		assertThat(register(alice, endpoint + UUID.randomUUID(), PushReceiver.create())).hasStatus(HttpStatus.CREATED);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "https://evil.example.com/push/1", "http://fcm.googleapis.com/fcm/send/abc",
			"https://169.254.169.254/latest/meta-data", "https://user@fcm.googleapis.com/fcm/send/abc",
			"https://fcm.googleapis.com.evil.example/fcm/send/abc", "https://evilnotify.windows.com/w/abc",
			"https://fcm.googleapis.com:8443/fcm/send/abc", "https://localhost/push/abc", "ftp://fcm.googleapis.com/abc",
			"not a url" })
	@DisplayName("T28: 알려진 푸시 서비스가 아닌 구독 주소는 400으로 거절하고 저장하지 않는다 (SSRF 방지, 9.7)")
	void t28UnknownPushServicesAreRejected(String endpoint) {
		long alice = rows.newUser("s13-unknown");

		assertThat(register(alice, endpoint, PushReceiver.create())).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(notifications.subscriptionsByEndpoint(endpoint)).isEmpty();
	}

	@Test
	@DisplayName("키 형식이 틀리면 400이다: p256dh는 압축하지 않은 P-256 점(65바이트), auth는 16바이트")
	void malformedKeysAreRejected() {
		long alice = rows.newUser("s13-bad-keys");
		PushReceiver receiver = PushReceiver.create();
		ObjectNode shortKey = (ObjectNode) JSON.readTree(subscription(fcmEndpoint(), receiver));
		((ObjectNode) shortKey.get("keys")).put("p256dh", WebPushTestKeys.base64Url(new byte[64]));
		ObjectNode shortAuth = (ObjectNode) JSON.readTree(subscription(fcmEndpoint(), receiver));
		((ObjectNode) shortAuth.get("keys")).put("auth", WebPushTestKeys.base64Url(new byte[8]));
		ObjectNode noKeys = (ObjectNode) JSON.readTree(subscription(fcmEndpoint(), receiver));
		noKeys.remove("keys");
		byte[] notOnCurve = new byte[65];
		notOnCurve[0] = 4;
		ObjectNode badPoint = (ObjectNode) JSON.readTree(subscription(fcmEndpoint(), receiver));
		((ObjectNode) badPoint.get("keys")).put("p256dh", WebPushTestKeys.base64Url(notOnCurve));

		for (ObjectNode body : List.of(shortKey, shortAuth, noKeys, badPoint)) {
			assertThat(api.postJson(alice, "/api/me/push-subscriptions", JSON.writeValueAsString(body)))
				.hasStatus(HttpStatus.BAD_REQUEST);
		}
	}

	@Test
	@DisplayName("로그인하지 않으면 등록할 수 없다 (401)")
	void anonymousCannotRegister() {
		String endpoint = fcmEndpoint();

		assertThat(api.postJsonAnonymous("/api/me/push-subscriptions", subscription(endpoint, PushReceiver.create())))
			.hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(notifications.subscriptionsByEndpoint(endpoint)).isEmpty();
	}

	@Test
	@DisplayName("내 구독 목록은 내 기기만 ID 순서로 페이지에 담아 준다. 구독 주소와 키는 내보내지 않는다 (사람이 정함 2026-11-28 'S13에서 목록 API로')")
	void listsOwnSubscriptionsWithoutSecrets() {
		long alice = rows.newUser("s13-list");
		long first = TestApi.json(register(alice, fcmEndpoint(), PushReceiver.create())).path("id").asLong();
		long second = TestApi.json(register(alice, fcmEndpoint(), PushReceiver.create())).path("id").asLong();

		MvcTestResult result = api.get(alice, "/api/me/push-subscriptions");

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		JsonNode content = body.path("content");
		assertThat(content).hasSize(2);
		assertThat(content.get(0).path("id").asLong()).isEqualTo(first);
		assertThat(content.get(1).path("id").asLong()).isEqualTo(second);
		assertThat(content.get(0).has("createdAt")).isTrue();
		assertThat(content.get(0).has("lastSuccessAt")).isTrue();
		assertThat(content.get(0).has("userAgent")).isTrue();
		assertThat(content.get(0).has("endpoint")).isFalse();
		assertThat(content.get(0).has("p256dh")).isFalse();
		assertThat(content.get(0).has("auth")).isFalse();
		assertThat(body.path("page").path("totalElements").asLong()).isEqualTo(2);
	}

	@Test
	@DisplayName("T19: 내 구독 목록에 남의 구독은 나오지 않는다")
	void t19OthersSubscriptionsAreNotListed() {
		long alice = rows.newUser("s13-list-alice");
		long bob = rows.newUser("s13-list-bob");
		register(alice, fcmEndpoint(), PushReceiver.create());
		long bobs = TestApi.json(register(bob, fcmEndpoint(), PushReceiver.create())).path("id").asLong();

		JsonNode content = TestApi.json(api.get(bob, "/api/me/push-subscriptions")).path("content");

		assertThat(content).hasSize(1);
		assertThat(content.get(0).path("id").asLong()).isEqualTo(bobs);
	}

	@Test
	@DisplayName("내 구독 목록: 로그인하지 않으면 401, 한 페이지는 50개까지(51이면 400)")
	void listRequiresLoginAndBoundsPageSize() {
		long alice = rows.newUser("s13-list-bounds");

		assertThat(api.getAnonymous("/api/me/push-subscriptions")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(api.getWithParams(alice, "/api/me/push-subscriptions", "size", "51"))
			.hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(api.getWithParams(alice, "/api/me/push-subscriptions", "size", "50")).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("내 구독을 해제하면 204이고 행이 지워진다")
	void deletesOwnSubscription() {
		long alice = rows.newUser("s13-unsub");
		String endpoint = fcmEndpoint();
		long id = TestApi.json(register(alice, endpoint, PushReceiver.create())).path("id").asLong();

		assertThat(api.delete(alice, "/api/me/push-subscriptions/{id}", id)).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(notifications.subscription(id)).isEmpty();
	}

	@Test
	@DisplayName("T19: 남의 구독은 지울 수 없다 (404, 구독은 그대로). 없는 구독도 404다")
	void t19CannotDeleteOthersSubscription() {
		long alice = rows.newUser("s13-owner-sub");
		long mallory = rows.newUser("s13-mallory");
		long id = TestApi.json(register(alice, fcmEndpoint(), PushReceiver.create())).path("id").asLong();

		assertThat(api.delete(mallory, "/api/me/push-subscriptions/{id}", id)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(notifications.subscription(id)).isPresent();
		assertThat(api.delete(mallory, "/api/me/push-subscriptions/{id}", Long.MAX_VALUE))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S25 후속: 알림을 받는 기기는 한 사람당 20개까지다 (409 PUSH_SUBSCRIPTION_LIMIT_REACHED). 이미 등록한 기기는 다시 등록할 수 있고, 하나를 해제하면 새 기기를 등록할 수 있다")
	void registersUpToTwentyDevices() {
		long alice = rows.newUser("s25-devices");
		String first = fcmEndpoint();
		long firstId = notifications.insertSubscription(alice, first, PushReceiver.create());
		for (int i = 2; i <= 19; i++) {
			notifications.insertSubscription(alice, fcmEndpoint(), PushReceiver.create());
		}
		assertThat(register(alice, fcmEndpoint(), PushReceiver.create())).as("20번째").hasStatus(HttpStatus.CREATED);

		String extra = fcmEndpoint();
		MvcTestResult rejected = register(alice, extra, PushReceiver.create());

		assertThat(rejected).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(rejected).path("code").asString("(없음)")).isEqualTo("PUSH_SUBSCRIPTION_LIMIT_REACHED");
		assertThat(notifications.subscriptionsByEndpoint(extra)).isEmpty();
		assertThat(register(alice, first, PushReceiver.create())).as("이미 등록한 기기").hasStatus(HttpStatus.CREATED);
		assertThat(api.delete(alice, "/api/me/push-subscriptions/{id}", firstId)).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(register(alice, extra, PushReceiver.create())).as("하나를 해제한 뒤").hasStatus(HttpStatus.CREATED);
	}

	@Test
	@DisplayName("S25 후속: 기기가 20개인 사람은 다른 계정이 쓰던 기기도 가져올 수 없다. 이미 20개를 넘은 사람도 등록한 기기는 다시 등록할 수 있다")
	void deviceLimitAppliesWhenTakingOverAnotherAccountsDevice() {
		long alice = rows.newUser("s25-devices-full");
		long bob = rows.newUser("s25-devices-other");
		String own = fcmEndpoint();
		notifications.insertSubscription(alice, own, PushReceiver.create());
		for (int i = 2; i <= 21; i++) {
			notifications.insertSubscription(alice, fcmEndpoint(), PushReceiver.create());
		}
		String shared = fcmEndpoint();
		notifications.insertSubscription(bob, shared, PushReceiver.create());

		assertThat(register(alice, shared, PushReceiver.create())).hasStatus(HttpStatus.CONFLICT);
		assertThat(notifications.subscriptionsByEndpoint(shared)).singleElement()
			.extracting(SubscriptionRow::userId)
			.isEqualTo(bob);
		assertThat(register(alice, own, PushReceiver.create())).hasStatus(HttpStatus.CREATED);
	}

	@RepeatedTest(5)
	@DisplayName("S25 후속: 기기가 19개일 때 동시에 등록해도 20개를 넘지 않는다")
	void concurrentRegistrationsDoNotExceedTheLimit() throws Exception {
		long alice = rows.newUser("s25-devices-race");
		for (int i = 1; i <= 19; i++) {
			notifications.insertSubscription(alice, fcmEndpoint(), PushReceiver.create());
		}
		CountDownLatch go = new CountDownLatch(1);
		List<Integer> statuses = new ArrayList<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
			List<Future<MvcTestResult>> results = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				TestApi own = new TestApi(mvc, jdbc);
				results.add(executor.submit(() -> {
					go.await();
					return own.postJson(alice, "/api/me/push-subscriptions", subscription(fcmEndpoint(), PushReceiver.create()));
				}));
			}
			go.countDown();
			for (Future<MvcTestResult> result : results) {
				statuses.add(result.get(30, TimeUnit.SECONDS).getResponse().getStatus());
			}
		}

		assertThat(statuses).containsExactlyInAnyOrder(201, 409, 409, 409);
	}

	@Test
	@DisplayName("S25 후속: 기기 등록은 1분에 20번까지다. 넘으면 429와 Retry-After이고 저장하지 않는다")
	void registrationIsRateLimited() {
		long alice = rows.newUser("s25-devices-rate");
		RateLimitedRequests.useUp(HttpStatus.BAD_REQUEST,
				() -> register(alice, "https://push.example.com/x", PushReceiver.create()));
		String endpoint = fcmEndpoint();

		RateLimitedRequests.assertRejected(register(alice, endpoint, PushReceiver.create()));
		assertThat(notifications.subscriptionsByEndpoint(endpoint)).isEmpty();
	}

}
