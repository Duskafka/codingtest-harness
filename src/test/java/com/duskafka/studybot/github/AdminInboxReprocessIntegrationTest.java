package com.duskafka.studybot.github;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.StudyDaySolveRow;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * S15 관리자 도구: 수신함 행 다시 처리 ({@code POST /admin/webhook-inbox/{id}/reprocess}, 5.17). 실패({@code FAILED})한 행만 같은
 * 처리기로 다시 처리한다. 인정 시각은 처음 받은 시각 그대로다 (D5).
 *
 * <p>S18부터 더 시도하지 않는 행({@code DEAD})도 같은 요청 안에서 다시 처리한다 (사람이 정함, 2026-12-18 S18 세션 "같은 요청에서 처리").
 * 받은 시각보다 늦게 처리하니 그 사이 판정된 날은 자동 정정한다 (R4 '늦게 처리된 풀이').
 */
@IntegrationTest
class AdminInboxReprocessIntegrationTest {

	private static final String BOJ_MESSAGE = "[Bronze V] Title: A+B, Time: 0 ms, Memory: 14164 KB -BaekjoonHub";

	private static final String BOJ_FILE = "백준/Bronze/1000. A＋B/A＋B.java";

	private static final Instant RECEIVED_AT = Instant.parse("2026-11-20T01:00:00Z");

	private static final Instant NOW = Instant.parse("2026-11-20T05:00:00Z");

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch judgmentBatch;

	private TestApi api;

	private long admin;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		admin = AdminUsers.adminUserId(jdbc);
		clock.setInstant(NOW);
	}

	@Test
	@DisplayName("S15: 실패한 push 행을 다시 처리하면 풀이 기록이 처음 받은 시각으로 생기고 PROCESSED가 된다")
	void reprocessesFailedPushWithOriginalReceivedAt() {
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		TestUser user = rows.newUser("reprocess-pusher", RECEIVED_AT);
		long installationId = rows.insertLinkedInstallation(user, RECEIVED_AT);
		long repoId = GithubConnectionRows.newRepoId();
		rows.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE", RECEIVED_AT);
		String payload = new String(PushPayloads.push(repoId, PushPayloads.MAIN, List.of(Commit.adding(BOJ_MESSAGE, BOJ_FILE))),
				StandardCharsets.UTF_8);
		long inboxId = insertInbox("push", payload, "FAILED", 1, "WebhookHandlingException");

		MvcTestResult result = reprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("inboxId").asLong()).isEqualTo(inboxId);
		assertThat(body.get("status").asString()).isEqualTo("PROCESSED");
		assertThat(body.get("attempts").asInt()).isEqualTo(2);
		assertThat(body.get("lastError").isNull()).isTrue();
		Map<String, Object> inbox = inbox(inboxId);
		assertThat(inbox.get("status")).isEqualTo("PROCESSED");
		assertThat(inbox.get("attempts")).isEqualTo(2);
		assertThat(inbox.get("last_error")).isNull();
		assertThat(inbox.get("processed_at")).isEqualTo(NOW);
		assertThat(jdbc.sql("""
				select received_at from studybot.solve_records
				where user_id = :userId and platform = 'BOJ' and problem_no = '1000' and inbox_id = :inboxId
				""")
			.param("userId", user.id())
			.param("inboxId", inboxId)
			.query(OffsetDateTime.class)
			.single()
			.toInstant()).as("인정 시각은 처음 받은 시각 (D5)").isEqualTo(RECEIVED_AT);
	}

	@Test
	@DisplayName("S15: 다시 처리해도 또 실패하면 FAILED로 남고 시도 횟수와 오류를 갱신한다")
	void failingAgainStaysFailed() {
		long inboxId = insertInbox("push", "{\"ref\": \"refs/heads/main\", \"commits\": []}", "FAILED", 1, "old error");

		MvcTestResult result = reprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("status").asString()).isEqualTo("FAILED");
		assertThat(body.get("attempts").asInt()).isEqualTo(2);
		assertThat(body.get("lastError").asString()).isNotEqualTo("old error").contains("repository");
		Map<String, Object> inbox = inbox(inboxId);
		assertThat(inbox.get("status")).isEqualTo("FAILED");
		assertThat(inbox.get("attempts")).isEqualTo(2);
		assertThat((String) inbox.get("last_error")).isEqualTo(body.get("lastError").asString());
	}

	@Test
	@DisplayName("S15: 실패한 ping 행도 다시 처리한다")
	void reprocessesFailedPing() {
		long inboxId = insertInbox("ping", "{\"zen\": \"Keep it simple.\", \"hook_id\": 1}", "FAILED", 3, "boom");

		MvcTestResult result = reprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(TestApi.json(result).get("status").asString()).isEqualTo("PROCESSED");
		assertThat(inbox(inboxId).get("attempts")).isEqualTo(4);
	}

	@Test
	@DisplayName("S15: FAILED가 아닌 행은 409(INBOX_NOT_FAILED)이고 바꾸지 않는다")
	void rejectsRowsThatDidNotFail() {
		long inboxId = insertInbox("ping", "{\"zen\": \"done\"}", "PROCESSED", 1, null);

		MvcTestResult result = reprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo("INBOX_NOT_FAILED");
		assertThat(inbox(inboxId).get("attempts")).isEqualTo(1);
	}

	@Test
	@DisplayName("S15: 원본(payload)을 이미 지운 행은 409(INBOX_PAYLOAD_PURGED)다 (R16)")
	void rejectsPurgedRows() {
		long inboxId = insertInbox("push", null, "FAILED", 1, "boom");

		MvcTestResult result = reprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo("INBOX_PAYLOAD_PURGED");
		assertThat(inbox(inboxId).get("status")).isEqualTo("FAILED");
	}

	@Test
	@DisplayName("S15: 없는 행은 404다")
	void missingRowIsNotFound() {
		assertThat(reprocess(999_999_998L)).hasStatus(HttpStatus.NOT_FOUND);
	}

	// --- S18: DEAD 행과 재실패 ---

	@Test
	@DisplayName("S18: 더 시도하지 않는(DEAD) push 행도 다시 처리해 PROCESSED가 되고, 풀이는 한 번만 남는다")
	void reprocessesDeadPushOnce() {
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		TestUser user = rows.newUser("reprocess-dead", RECEIVED_AT);
		long installationId = rows.insertLinkedInstallation(user, RECEIVED_AT);
		long repoId = GithubConnectionRows.newRepoId();
		rows.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE", RECEIVED_AT);
		String payload = new String(PushPayloads.push(repoId, PushPayloads.MAIN, List.of(Commit.adding(BOJ_MESSAGE, BOJ_FILE))),
				StandardCharsets.UTF_8);
		long inboxId = insertInbox("push", payload, "DEAD", 6, "java.lang.IllegalStateException");

		MvcTestResult result = reprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("status").asString()).isEqualTo("PROCESSED");
		assertThat(body.get("attempts").asInt()).isEqualTo(7);
		assertThat(body.get("lastError").isNull()).isTrue();
		assertThat(inbox(inboxId).get("processed_at")).isEqualTo(NOW);
		assertThat(nextAttemptAt(inboxId)).isNull();

		MvcTestResult again = reprocess(inboxId);

		assertThat(again).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(again).get("code").asString()).isEqualTo("INBOX_NOT_FAILED");
		assertThat(jdbc.sql("select count(*) from studybot.solve_records where user_id = :userId")
			.param("userId", user.id())
			.query(Long.class)
			.single()).isEqualTo(1L);
	}

	@Test
	@DisplayName("S18: DEAD 행을 다시 처리해도 또 실패하면 DEAD로 남고 시도 횟수와 오류만 갱신한다 (자동 재시도 없음)")
	void deadRowFailingAgainStaysDead() {
		long inboxId = insertInbox("push", "{\"ref\": \"refs/heads/main\", \"commits\": []}", "DEAD", 6, "old error");

		MvcTestResult result = reprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("status").asString()).isEqualTo("DEAD");
		assertThat(body.get("attempts").asInt()).isEqualTo(7);
		assertThat(body.get("lastError").asString()).isNotEqualTo("old error").contains("repository");
		assertThat(inbox(inboxId).get("status")).isEqualTo("DEAD");
		assertThat(nextAttemptAt(inboxId)).isNull();
	}

	@Test
	@DisplayName("S18: FAILED 행을 다시 처리해도 또 실패하면 FAILED로 남고 워커와 같은 백오프로 다음 시도 시각을 정한다")
	void failedRowFailingAgainSchedulesRetry() {
		long inboxId = insertInbox("push", "{\"ref\": \"refs/heads/main\", \"commits\": []}", "FAILED", 1, "old error");

		MvcTestResult result = reprocess(inboxId);

		assertThat(TestApi.json(result).get("status").asString()).isEqualTo("FAILED");
		assertThat(inbox(inboxId).get("attempts")).isEqualTo(2);
		assertThat(nextAttemptAt(inboxId)).as("두 번째 실패 뒤 1분").isEqualTo(NOW.plus(Duration.ofMinutes(1)));
	}

	@Test
	@DisplayName("S18: 원본을 지운 DEAD 행도 409(INBOX_PAYLOAD_PURGED)다")
	void rejectsPurgedDeadRows() {
		long inboxId = insertInbox("push", null, "DEAD", 6, "boom");

		MvcTestResult result = reprocess(inboxId);

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo("INBOX_PAYLOAD_PURGED");
		assertThat(inbox(inboxId).get("status")).isEqualTo("DEAD");
	}

	@Test
	@DisplayName("S18: 그날 본 구간에 받은 push를 그날 판정 뒤 다시 처리하면 그날로 가고 그날을 다시 판정한다 (R4 '늦게 처리된 풀이')")
	void lateReprocessCorrectsTheJudgedDay() {
		LocalDate nov20 = LocalDate.of(2026, 11, 20);
		LocalDate nov21 = LocalDate.of(2026, 11, 21);
		Instant receivedAt = StudyDayRows.seoul(nov20, 23, 50);
		Instant judgeAt = StudyDayRows.seoul(nov21, 0, 40);
		GithubConnectionRows rows = new GithubConnectionRows(jdbc);
		StudyDayRows studyDays = new StudyDayRows(jdbc);
		TestUser user = rows.newUser("reprocess-late", RECEIVED_AT);
		long installationId = rows.insertLinkedInstallation(user, RECEIVED_AT);
		long repoId = GithubConnectionRows.newRepoId();
		rows.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE", RECEIVED_AT);
		TestStudy study = studyDays.standardStudy(user.id());
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", LocalDate.of(2026, 11, 19))
			.param("id", study.studyId())
			.update();
		String payload = new String(PushPayloads.push(repoId, PushPayloads.MAIN, List.of(Commit.adding(BOJ_MESSAGE, BOJ_FILE))),
				StandardCharsets.UTF_8);
		long inboxId = insertInbox("push", payload, "FAILED", 1, "java.lang.IllegalStateException", receivedAt);
		clock.setInstant(judgeAt);
		judgmentBatch.judgeStudy(study.studyId());
		assertThat(memberDayResult(study, user, nov20)).containsExactly("FAIL", "BATCH");

		clock.setInstant(StudyDayRows.seoul(nov21, 0, 50));
		assertThat(TestApi.json(reprocess(inboxId)).get("status").asString()).isEqualTo("PROCESSED");

		assertThat(memberDayResult(study, user, nov20)).containsExactly("SUCCESS", "LATE_SOLVE");
		assertThat(studyDays.studyDaySolves(study.studyId(), user.id())).extracting(StudyDaySolveRow::studyDay)
			.containsExactly(nov20);
	}

	private MvcTestResult reprocess(long inboxId) {
		return api.postJson(admin, "/admin/webhook-inbox/{id}/reprocess", "{}", inboxId);
	}

	private long insertInbox(String event, @Nullable String payload, String status, int attempts,
			@Nullable String lastError) {
		return insertInbox(event, payload, status, attempts, lastError, RECEIVED_AT);
	}

	private long insertInbox(String event, @Nullable String payload, String status, int attempts,
			@Nullable String lastError, Instant receivedAt) {
		return jdbc.sql("""
				insert into studybot.webhook_inbox
					(source, delivery_id, event_type, payload, received_at, status, attempts, last_error, processed_at)
				values ('GITHUB', :deliveryId, :event, cast(:payload as jsonb), :receivedAt, :status, :attempts, :lastError,
					case when :status in ('PROCESSED', 'IGNORED') then cast(:receivedAt as timestamptz) end)
				returning id
				""")
			.param("deliveryId", UUID.randomUUID().toString())
			.param("event", event)
			.param("payload", payload)
			.param("receivedAt", Timestamp.from(receivedAt))
			.param("status", status)
			.param("attempts", attempts)
			.param("lastError", lastError)
			.query(Long.class)
			.single();
	}

	private @Nullable Instant nextAttemptAt(long id) {
		return jdbc.sql("select next_attempt_at from studybot.webhook_inbox where id = :id")
			.param("id", id)
			.query((rs, rowNum) -> rs.getObject("next_attempt_at", OffsetDateTime.class))
			.optional()
			.map(OffsetDateTime::toInstant)
			.orElse(null);
	}

	private List<String> memberDayResult(TestStudy study, TestUser user, LocalDate day) {
		return jdbc.sql("""
				select result, result_source from studybot.member_days
				where study_id = :studyId and user_id = :userId and study_day = :day
				""")
			.param("studyId", study.studyId())
			.param("userId", user.id())
			.param("day", day)
			.query((rs, rowNum) -> List.of(rs.getString("result"), rs.getString("result_source")))
			.single();
	}

	private Map<String, Object> inbox(long id) {
		Map<String, Object> row = jdbc.sql("""
				select status, attempts, last_error, processed_at from studybot.webhook_inbox where id = :id
				""").param("id", id).query().singleRow();
		row.replaceAll((key, value) -> value instanceof OffsetDateTime time ? time.toInstant()
				: value instanceof Timestamp time ? time.toInstant() : value);
		return row;
	}

}
