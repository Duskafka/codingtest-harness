package com.duskafka.studybot.notification.kakao;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.github.WebhookTestConfiguration;
import com.duskafka.studybot.github.WebhookTestConfiguration.DatabaseOutage;
import com.duskafka.studybot.github.inbox.InboxOutcome;
import com.duskafka.studybot.github.inbox.InboxProcessor;
import com.duskafka.studybot.progress.StudyDayRows;
import java.io.UnsupportedEncodingException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * S29 수용 기준: 카카오톡 공유 결과 웹훅 {@code POST /webhooks/kakao-share} (5.9 '공유 결과 웹훅', 결정 제안서 022 '웹훅의 응답'). 카카오가 보내는
 * 헤더와 본문을 흉내 낸다. 실제 카카오톡에서 오는지는 사람이 확인한다 (H-16). 받은 뒤의 처리는 KakaoShareInboxIntegrationTest가 본다.
 *
 * <p>수신함 워커의 스케줄은 테스트에서 꺼져 있다. 워커가 할 일은 {@link InboxProcessor}를 직접 불러서 본다.
 */
@IntegrationTest
@Import(WebhookTestConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class KakaoShareWebhookIntegrationTest {

	/** 테스트 설정({@code config/application.yaml})의 가짜 키. */
	private static final String ADMIN_KEY = "test-kakao-primary-admin-key";

	private static final String AUTHORIZATION = "KakaoAK " + ADMIN_KEY;

	private static final String CHAT_HASH = "kakao-chat-hash-of-the-test";

	private static final int MAX_BODY_BYTES = 16 * 1024;

	private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private KakaoShareTokens tokens;

	@Autowired
	private InboxProcessor processor;

	@Autowired
	private DatabaseOutage databaseOutage;

	private StudyDayRows rows;

	private long studyId;

	private String token;

	@BeforeEach
	void setUp() {
		databaseOutage.stop();
		clock.setInstant(seoul(DAY, 21, 0));
		rows = new StudyDayRows(jdbc);
		studyId = rows.newStudy(SEOUL);
		token = Objects.requireNonNull(tokens.issue(studyId, DAY));
	}

	/** 같은 DB의 수신함을 훑는 워커 테스트가 있어서, 받아 두기만 한 행을 남기지 않는다. */
	@AfterEach
	void processAcceptedRows() {
		databaseOutage.stop();
		jdbc.sql("select id from studybot.webhook_inbox where source = 'KAKAO' and status = 'RECEIVED'")
			.query(Long.class)
			.list()
			.forEach(processor::process);
	}

	// --- 받기 ---

	@Test
	@DisplayName("S29: 공유 결과를 처리하기 전에 202로 답하고 스터디와 날짜만 남긴다. 워커가 처리하면 공유한 날이 된다")
	void acceptsBeforeProcessingAndStoresOnlyTheStudyAndTheDay() {
		String delivery = newDeliveryId();

		assertThat(send(delivery, body("MultiChat", token))).hasStatus(202);

		InboxRow row = onlyInboxRow(delivery);
		assertThat(row.eventType()).isEqualTo("kakao-share");
		assertThat(row.status()).isEqualTo("RECEIVED");
		assertThat(JSON.readTree(row.payload()))
			.isEqualTo(JSON.readTree("{\"studyId\":%d,\"studyDay\":\"2026-11-20\"}".formatted(studyId)));
		assertThat(sharedDays(studyId)).isEmpty();

		assertThat(processor.process(row.id())).isEqualTo(InboxOutcome.PROCESSED);
		assertThat(sharedDays(studyId)).containsExactly(DAY);
	}

	@Test
	@DisplayName("S29: 방장이 받은 오늘 카드의 토큰이 돌아오면 그 카드가 보여 준 날로 센다. 웹훅이 다음 날에 와도 같다")
	void ownersCardCountsForTheDayItShows() {
		long owner = rows.newUser("s29-webhook-owner");
		long study = rows.standardStudy(rows.newUser("s29-webhook-member")).studyId();
		rows.joinAsOwner(study, owner, NOV_1);
		String cardToken = TestApi
			.json(new TestApi(mvc, jdbc).getWithParams(owner, "/api/studies/" + study + "/share-card", "type", "today"))
			.path("kakaoCallbackToken")
			.asString();
		clock.setInstant(seoul(DAY.plusDays(1), 1, 30));
		String delivery = newDeliveryId();

		assertThat(send(delivery, body("MultiChat", cardToken))).hasStatus(202);

		processor.process(onlyInboxRow(delivery).id());
		assertThat(sharedDays(study)).containsExactly(DAY);
	}

	@ParameterizedTest
	@ValueSource(strings = { "DirectChat", "MultiChat", "OpenDirectChat", "OpenMultiChat" })
	@DisplayName("S29: 1:1 채팅과 단톡방, 오픈채팅에 보낸 것은 모두 받는다")
	void acceptsEveryKindOfChatWithOtherPeople(String chatType) {
		String delivery = newDeliveryId();

		assertThat(send(delivery, body(chatType, token))).hasStatus(202);

		assertThat(inboxRows(delivery)).hasSize(1);
	}

	// --- 카카오가 보낸 것인지 ---

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", "KakaoAK", "KakaoAK ", "KakaoAK other-key", "KakaoAK " + ADMIN_KEY + "x",
			"Bearer " + ADMIN_KEY, ADMIN_KEY })
	@DisplayName("S29: 확인 헤더가 없거나 키가 다르면 401이고 수신함에 남지 않는다. 운영자가 알 수 있게 로그에 남긴다")
	void rejectsRequestsWithoutTheAdminKey(@Nullable String authorization, CapturedOutput output) {
		String delivery = newDeliveryId();

		MvcTestResult result = send(authorization, delivery, body("MultiChat", token));

		assertThat(result).hasStatus(401);
		assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(inboxRows(delivery)).isEmpty();
		assertThat(output.getAll()).contains("카카오톡 공유 결과 웹훅을 401로 거절했어요");
	}

	@Test
	@DisplayName("S29: 본문보다 키를 먼저 본다. 키가 다르면 본문이 너무 크거나 JSON이 아니어도 401이다")
	void checksTheKeyBeforeTheBody() {
		assertThat(send("KakaoAK other-key", newDeliveryId(), "x".repeat(MAX_BODY_BYTES + 1))).hasStatus(401);
		assertThat(send(null, newDeliveryId(), "JSON이 아님")).hasStatus(401);
	}

	// --- 모양이 틀린 요청 ---

	@ParameterizedTest
	@ValueSource(strings = { "", "JSON이 아님", "{\"token\":", "[]", "\"글자\"", "null" })
	@DisplayName("S29: 본문이 JSON 객체가 아니면 400이고 수신함에 남지 않는다")
	void rejectsBodiesThatAreNotObjects(String body) {
		String delivery = newDeliveryId();

		MvcTestResult result = send(delivery, body);

		assertThat(result).hasStatus(400);
		assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(inboxRows(delivery)).isEmpty();
	}

	@Test
	@DisplayName("S29: 전달 ID가 없거나 200자를 넘으면 400이다. 200자는 받는다")
	void requiresADeliveryId() {
		String longest = (newDeliveryId() + "x".repeat(200)).substring(0, 200);

		assertThat(send(AUTHORIZATION, null, body("MultiChat", token))).hasStatus(400);
		assertThat(send(" ", body("MultiChat", token))).hasStatus(400);
		assertThat(send(longest + "x", body("MultiChat", token))).hasStatus(400);
		assertThat(inboxRows(longest + "x")).isEmpty();

		assertThat(send(longest, body("MultiChat", token))).hasStatus(202);
		assertThat(inboxRows(longest)).hasSize(1);
	}

	@Test
	@DisplayName("S29: 본문이 16KB를 넘으면 413이고 수신함에 남지 않는다. 16KB는 받는다")
	void limitsTheBodySize() {
		String delivery = newDeliveryId();
		String body = body("MultiChat", token);
		String largest = body + " ".repeat(MAX_BODY_BYTES - body.length());

		assertThat(send(delivery, largest + " ")).hasStatus(413);
		assertThat(inboxRows(delivery)).isEmpty();

		assertThat(send(delivery, largest)).hasStatus(202);
		assertThat(inboxRows(delivery)).hasSize(1);
	}

	@Test
	@DisplayName("S29: 키가 맞는데 모양이 틀려 거절하면 까닭을 로그에 남긴다. 카카오의 요청이 문서와 다른지 운영자가 알 수 있다. 본문은 남기지 않는다")
	void malformedRequestsWithTheRightKeyAreLogged(CapturedOutput output) {
		int start = output.getAll().length();
		send(newDeliveryId(), "CHAT_TYPE=MultiChat&token=" + token);
		send(AUTHORIZATION, null, body("MultiChat", token));
		send(newDeliveryId(), body("MultiChat", token) + " ".repeat(MAX_BODY_BYTES));

		assertThat(logsSince(start, output))
			.contains("카카오톡 공유 결과 웹훅을 400으로 거절했어요. 본문이 JSON 객체가 아니에요: contentType=application/json")
			.contains("카카오톡 공유 결과 웹훅을 400으로 거절했어요. X-Kakao-Resource-ID 헤더가 없거나 너무 길어요")
			.contains("카카오톡 공유 결과 웹훅을 413으로 거절했어요")
			.doesNotContain(token, CHAT_HASH);
	}

	@Test
	@DisplayName("S29: GET은 받지 않는다. 채팅방 해시와 토큰이 주소에 붙어 접속 기록에 남기 때문이다 (H-16은 POST로 등록)")
	void getIsNotAllowed() {
		assertThat(mvc.get()
			.uri("/webhooks/kakao-share?token={token}", token)
			.header(HttpHeaders.AUTHORIZATION, AUTHORIZATION)).hasStatus(405);
	}

	// --- 세지 않는 공유 ---

	@Test
	@DisplayName("S29: 콜백 인자가 없거나 모르는 값이면 204로 답하고, 다시 시도할 행을 남기지 않는다. 까닭은 로그에 남긴다")
	void sharesWithoutAKnownTokenAreIgnored(CapturedOutput output) {
		List<String> bodies = List.of("{}", "{\"CHAT_TYPE\":\"MultiChat\",\"HASH_CHAT_ID\":\"" + CHAT_HASH + "\"}",
				"{\"studyId\":" + studyId + ",\"studyDay\":\"2026-11-20\"}", "{\"token\":null}", "{\"token\":7}",
				"{\"token\":{\"studyId\":" + studyId + "}}", "{\"token\":\"\"}", body("MultiChat", "모르는 값"));

		for (String body : bodies) {
			String delivery = newDeliveryId();
			assertThat(send(delivery, body)).as(body).hasStatus(204);
			assertThat(inboxRows(delivery)).as(body).isEmpty();
			assertThat(output.getAll()).as(body)
				.contains("카카오톡 공유 결과를 세지 않아요. 토큰이 없거나 맞지 않아요: delivery=" + delivery);
		}
	}

	@Test
	@DisplayName("T19: 토큰의 스터디 ID, 날짜, 서명을 바꾸면 204이고 어느 스터디의 공유로도 세지 않는다")
	void t19AlteredTokensAreIgnored() {
		long otherStudy = rows.newStudy(SEOUL);
		String signature = token.substring(token.lastIndexOf('.') + 1);
		String signatureOfOtherStudy = Objects.requireNonNull(tokens.issue(otherStudy, DAY.plusDays(1)));
		signatureOfOtherStudy = signatureOfOtherStudy.substring(signatureOfOtherStudy.lastIndexOf('.') + 1);
		List<String> altered = List.of("v1." + otherStudy + "." + DAY + "." + signature,
				"v1." + studyId + "." + DAY.plusDays(1) + "." + signature,
				"v1." + studyId + "." + DAY + "." + signatureOfOtherStudy);

		for (String forged : altered) {
			String delivery = newDeliveryId();
			assertThat(send(delivery, body("MultiChat", forged))).as(forged).hasStatus(204);
			assertThat(inboxRows(delivery)).as(forged).isEmpty();
		}
	}

	@Test
	@DisplayName("S29: '나와의 채팅'에 보낸 것은 단톡방에 알린 것이 아니라서 204로 답하고 세지 않는다 (결정 022 4번)")
	void memoChatIsIgnored(CapturedOutput output) {
		String delivery = newDeliveryId();

		assertThat(send(delivery, body("MemoChat", token))).hasStatus(204);

		assertThat(inboxRows(delivery)).isEmpty();
		assertThat(output.getAll()).contains("카카오톡 공유 결과를 세지 않아요. 나와의 채팅에 보냈어요: delivery=" + delivery);
	}

	// --- 다시 보낸 것 ---

	@Test
	@DisplayName("T2: 같은 전달이 다시 오면 200이고, 수신함에는 처음 것 하나만 있다")
	void t2RedeliveryIsStoredOnce() {
		String delivery = newDeliveryId();

		assertThat(send(delivery, body("MultiChat", token))).hasStatus(202);
		processor.process(onlyInboxRow(delivery).id());
		assertThat(send(delivery, body("MultiChat", token))).hasStatus(200);

		assertThat(onlyInboxRow(delivery).status()).isEqualTo("PROCESSED");
		assertThat(sharedDays(studyId)).containsExactly(DAY);
	}

	@Test
	@DisplayName("T2: 같은 전달이 동시에 와도 하나만 202이고 나머지는 200이다. 수신함에는 한 행이다")
	void t2SimultaneousRedeliveriesAreStoredOnce() throws Exception {
		String delivery = newDeliveryId();
		int requests = 4;
		CyclicBarrier start = new CyclicBarrier(requests);
		List<Integer> statuses = new ArrayList<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(requests)) {
			List<Future<Integer>> running = new ArrayList<>();
			for (int i = 0; i < requests; i++) {
				running.add(executor.submit(() -> {
					start.await(10, TimeUnit.SECONDS);
					return send(delivery, body("MultiChat", token)).getResponse().getStatus();
				}));
			}
			for (Future<Integer> response : running) {
				statuses.add(response.get(30, TimeUnit.SECONDS));
			}
		}

		assertThat(statuses).containsExactlyInAnyOrder(202, 200, 200, 200);
		assertThat(inboxRows(delivery)).hasSize(1);
	}

	// --- 저장하지 못할 때 ---

	@Test
	@DisplayName("S29: DB에 저장할 수 없으면 503이라 카카오가 다시 보낸다. DB가 돌아온 뒤 같은 전달이 오면 받는다")
	void storageFailureIsAnswered503() {
		String delivery = newDeliveryId();
		databaseOutage.start();

		MvcTestResult failed = send(delivery, body("MultiChat", token));

		databaseOutage.stop();
		assertThat(failed).hasStatus(503);
		assertThat(inboxRows(delivery)).isEmpty();
		assertThat(send(delivery, body("MultiChat", token))).hasStatus(202);
	}

	// --- 남기지 않는 것 ---

	@Test
	@DisplayName("S29: 받거나 거절하거나 실패할 때 어드민 키, 받은 헤더 값, 토큰, 채팅방 해시가 로그와 응답에 없다 (9.7, 9.8)")
	void secretsNeverReachLogsOrResponses(CapturedOutput output) throws UnsupportedEncodingException {
		int start = output.getAll().length();
		String wrongKey = "wrong-key-" + UUID.randomUUID();
		String alteredToken = token + "x";
		String accepted = newDeliveryId();
		List<MvcTestResult> results = new ArrayList<>();
		results.add(send(accepted, body("MultiChat", token)));
		processor.process(onlyInboxRow(accepted).id());
		results.add(send(accepted, body("MultiChat", token)));
		results.add(send("KakaoAK " + wrongKey, newDeliveryId(), body("MultiChat", token)));
		results.add(send(newDeliveryId(), body("MultiChat", token) + "}"));
		results.add(send(newDeliveryId(), body("MultiChat", token).replace("}", "")));
		results.add(send(AUTHORIZATION, null, body("MultiChat", token)));
		results.add(send(newDeliveryId(), body("MultiChat", token) + " ".repeat(MAX_BODY_BYTES)));
		results.add(send(newDeliveryId(), body("MemoChat", token)));
		results.add(send(newDeliveryId(), body("MultiChat", alteredToken)));
		databaseOutage.start();
		results.add(send(newDeliveryId(), body("MultiChat", token)));
		databaseOutage.stop();

		assertThat(results).extracting(result -> result.getResponse().getStatus())
			.containsExactly(202, 200, 401, 400, 400, 400, 413, 204, 204, 503);
		assertThat(logsSince(start, output)).contains("카카오톡 공유 결과")
			.doesNotContain(ADMIN_KEY, wrongKey, token, alteredToken, CHAT_HASH);
		for (MvcTestResult result : results) {
			assertThat(result.getResponse().getContentAsString()).doesNotContain(ADMIN_KEY, wrongKey, token, CHAT_HASH);
		}
	}

	// --- 도우미 ---

	/** 카카오처럼 대표 어드민 키를 붙여서 보낸다. */
	private MvcTestResult send(String delivery, String body) {
		return send(AUTHORIZATION, delivery, body);
	}

	/** 값이 {@code null}인 헤더는 붙이지 않는다. */
	private MvcTestResult send(@Nullable String authorization, @Nullable String delivery, String body) {
		MockMvcRequestBuilder request = mvc.post()
			.uri("/webhooks/kakao-share")
			.contentType(MediaType.APPLICATION_JSON)
			.content(body);
		if (authorization != null) {
			request = request.header(HttpHeaders.AUTHORIZATION, authorization);
		}
		if (delivery != null) {
			request = request.header("X-Kakao-Resource-ID", delivery);
		}
		return request.exchange();
	}

	/** 카카오가 보내는 본문: 채팅방 종류와 해시, 그리고 화면이 넣은 콜백 인자. */
	private static String body(String chatType, String token) {
		return "{\"CHAT_TYPE\":\"%s\",\"HASH_CHAT_ID\":\"%s\",\"token\":\"%s\"}".formatted(chatType, CHAT_HASH, token);
	}

	/** 이 테스트가 남긴 로그만 본다. 앞 테스트가 실패하면 스프링이 그 요청을 헤더와 본문까지 찍어서 {@code getAll()}에 섞인다. */
	private static String logsSince(int start, CapturedOutput output) {
		return output.getAll().substring(start);
	}

	private static String newDeliveryId() {
		return "s29-" + UUID.randomUUID();
	}

	private List<InboxRow> inboxRows(String delivery) {
		return jdbc.sql("""
				select id, event_type, payload::text as payload, status from studybot.webhook_inbox
				where source = 'KAKAO' and delivery_id = :delivery
				""").param("delivery", delivery).query(InboxRow.class).list();
	}

	private InboxRow onlyInboxRow(String delivery) {
		List<InboxRow> found = inboxRows(delivery);
		assertThat(found).hasSize(1);
		return found.getFirst();
	}

	private List<LocalDate> sharedDays(long study) {
		return jdbc.sql("select study_day from studybot.kakao_share_days where study_id = :study order by study_day")
			.param("study", study)
			.query(LocalDate.class)
			.list();
	}

	private record InboxRow(long id, String eventType, String payload, String status) {
	}

}
