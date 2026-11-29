package com.duskafka.studybot.verification;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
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
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * S15 관리자 도구: 확인 대기 풀이 다시 분석 ({@code POST /admin/solves/reanalysis}, 5.4 '만들 것', 5.17). 지정한 파서 버전보다 오래된
 * 확인 대기만 지금 파서로 다시 분석한다. 커밋 메시지·경로는 웹훅 원본에서 읽고, 원본을 지웠으면(R16) 원본 경로만으로 분석한다.
 *
 * <p>지금 파서 버전은 1이라 '더 오래된 버전'을 만들 수 없다. 그래서 선택·갱신은 지금 버전을 3으로 흉내 내 서비스를 바로 부르고
 * ({@link PendingSolveReanalysis#reanalyze(int, int)}), HTTP는 입력 검사와 권한만 본다.
 */
@IntegrationTest
class AdminReanalysisIntegrationTest {

	private static final LocalDate NOV_18 = LocalDate.of(2026, 11, 18);

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final int CURRENT = 3;

	private static final String BOJ_MESSAGE = "[Silver I] Title: 미로 탐색, Time: 76 ms, Memory: 14532 KB -BaekjoonHub";

	private static final String MAZE_FILE = "백준/Silver/2178. 미로 탐색/미로 탐색.java";

	private static final String APLUSB_FILE = "백준/Bronze/1000. A＋B/A＋B.java";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private PendingSolveReanalysis reanalysis;

	private StudyDayRows rows;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		api = new TestApi(mvc, jdbc);
		clock.setInstant(seoul(NOV_20, 12, 0));
	}

	@Test
	@DisplayName("S15: 다시 분석은 지정한 파서 버전보다 오래된 확인 대기만 다룬다. 식별하면 CONFIRMED로 바꾸고 원래 수신 시각으로 배정한다")
	void reanalyzesOnlyPendingOlderThanGivenVersion() {
		long user = rows.newUser("reanalysis");
		TestStudy study = rows.standardStudy(user);
		Instant received = seoul(NOV_20, 10, 0);
		long fromPayload = pending(user, received, 1, "notes/memo.txt",
				commit(BOJ_MESSAGE, "notes/memo.txt", MAZE_FILE));
		long newerVersion = pending(user, received, 2, "notes/memo.txt",
				commit(BOJ_MESSAGE, "notes/memo.txt", MAZE_FILE));
		long pathOnly = pending(user, received, 1, APLUSB_FILE, null);
		long stillUnknown = pending(user, received, 1, "misc/notes.txt", null);
		long twoProblems = pending(user, received, 1, "notes/two.txt", commit("두 문제 풀이", "notes/two.txt",
				"백준/Bronze/1001. A－B/A－B.java", "백준/Bronze/1002. 터렛/터렛.java"));

		Summary summary = reanalyzeAll(2);

		assertThat(record(fromPayload)).containsEntry("status", "CONFIRMED")
			.containsEntry("platform", "BOJ")
			.containsEntry("problem_no", "2178")
			.containsEntry("title", "미로 탐색")
			.containsEntry("raw_path", MAZE_FILE)
			.containsEntry("parser_version", CURRENT);
		assertThat(record(newerVersion)).as("지정한 버전(2)보다 오래되지 않음")
			.containsEntry("status", "PENDING_IDENTIFICATION")
			.containsEntry("parser_version", 2);
		assertThat(record(pathOnly)).as("원본을 지웠으면 원본 경로만으로")
			.containsEntry("status", "CONFIRMED")
			.containsEntry("problem_no", "1000")
			.containsEntry("parser_version", CURRENT);
		assertThat(record(stillUnknown)).as("식별하지 못하면 버전만 올린다")
			.containsEntry("status", "PENDING_IDENTIFICATION")
			.containsEntry("parser_version", CURRENT);
		assertThat(record(twoProblems)).containsEntry("status", "CONFIRMED").containsEntry("problem_no", "1001");
		Map<String, Object> second = jdbc.sql("""
				select status, platform, problem_no, received_at, parser_version from studybot.solve_records
				where user_id = :userId and commit_sha = (select commit_sha from studybot.solve_records where id = :id)
					and id <> :id
				""").param("userId", user).param("id", twoProblems).query().singleRow();
		assertThat(second).as("같은 커밋의 다른 문제는 새 기록")
			.containsEntry("status", "CONFIRMED")
			.containsEntry("problem_no", "1002")
			.containsEntry("parser_version", CURRENT);
		assertThat(((Timestamp) second.get("received_at")).toInstant()).isEqualTo(received);
		assertThat(rows.studyDaySolves(study.studyId(), user)).extracting(StudyDayRows.StudyDaySolveRow::problemNo)
			.containsExactlyInAnyOrder("2178", "1000", "1001", "1002");
		assertThat(rows.solvedCount(study.studyId(), user, NOV_20)).as("원래 수신 시각의 스터디 일에 센다").isEqualTo(4);
		assertThat(summary.identified()).isGreaterThanOrEqualTo(3);
		assertThat(summary.unchanged()).isGreaterThanOrEqualTo(1);
	}

	@Test
	@DisplayName("S15: 배정할 날이 이미 판정됐으면 S10처럼 되돌리고 확인 대기로 남긴다")
	void leavesPendingWhenTheDayIsAlreadyJudged() {
		long user = rows.newUser("reanalysis-judged");
		TestStudy study = rows.standardStudy(user);
		rows.markJudged(study.studyId(), user, NOV_18, "FAIL");
		rows.markJudged(study.studyId(), user, NOV_19, "FAIL");
		long judgedDay = pending(user, seoul(NOV_18, 10, 0), 1, "notes/memo.txt",
				commit(BOJ_MESSAGE, "notes/memo.txt", MAZE_FILE));

		Summary summary = reanalyzeAll(2);

		assertThat(record(judgedDay)).containsEntry("status", "PENDING_IDENTIFICATION")
			.containsEntry("parser_version", 1);
		assertThat(rows.studyDaySolves(study.studyId(), user)).isEmpty();
		assertThat(summary.skipped()).isGreaterThanOrEqualTo(1);
	}

	@Test
	@DisplayName("S15: 지정한 버전이 1보다 작거나 지금 파서 버전보다 크거나 없으면 400이다")
	void rejectsInvalidVersion() {
		long admin = AdminUsers.adminUserId(jdbc);
		assertThat(api.postJson(admin, "/admin/solves/reanalysis",
				"{\"parserVersionBelow\": " + (ProblemParser.VERSION + 1) + "}")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(api.postJson(admin, "/admin/solves/reanalysis", "{\"parserVersionBelow\": 0}"))
			.hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(api.postJson(admin, "/admin/solves/reanalysis", "{}")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	@DisplayName("S15: HTTP 응답은 다룬 수와 남은 수를 담는다 (지금 버전 1보다 오래된 행은 없음)")
	void httpReturnsSummary() {
		long admin = AdminUsers.adminUserId(jdbc);

		MvcTestResult result = api.postJson(admin, "/admin/solves/reanalysis",
				"{\"parserVersionBelow\": " + ProblemParser.VERSION + "}");

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("parserVersion").asInt()).isEqualTo(ProblemParser.VERSION);
		assertThat(body.get("examined").asInt()).isZero();
		assertThat(body.get("identified").asInt()).isZero();
		assertThat(body.get("unchanged").asInt()).isZero();
		assertThat(body.get("skipped").asInt()).isZero();
		assertThat(body.get("remaining").asInt()).isZero();
	}

	/** 남은 것이 없을 때까지 부르고 합친다 (공유 DB에 다른 테스트의 확인 대기가 있을 수 있다). */
	private Summary reanalyzeAll(int below) {
		int identified = 0;
		int unchanged = 0;
		int skipped = 0;
		for (int i = 0; i < 20; i++) {
			ReanalysisSummary summary = reanalysis.reanalyze(below, CURRENT);
			identified += summary.identified();
			unchanged += summary.unchanged();
			skipped += summary.skipped();
			if (summary.remaining() == 0) {
				return new Summary(identified, unchanged, skipped);
			}
		}
		throw new AssertionError("다시 분석이 끝나지 않았다");
	}

	private long pending(long userId, Instant receivedAt, int parserVersion, String rawPath, @Nullable Commit commit) {
		String sha = commit != null ? commit.sha() : UUID.randomUUID().toString().replace("-", "");
		long inboxId = jdbc.sql("""
				insert into studybot.webhook_inbox (source, delivery_id, event_type, payload, received_at, status, processed_at)
				values ('GITHUB', :deliveryId, 'push', cast(:payload as jsonb), :receivedAt, 'PROCESSED', :receivedAt)
				returning id
				""")
			.param("deliveryId", UUID.randomUUID().toString())
			.param("payload", commit != null ? commit.payload() : null)
			.param("receivedAt", Timestamp.from(receivedAt))
			.query(Long.class)
			.single();
		return jdbc.sql("""
				insert into studybot.solve_records (user_id, source, received_at, commit_sha, repo_id, inbox_id, raw_path,
					parser_version, status)
				values (:userId, 'GITHUB', :receivedAt, :sha, 1, :inboxId, :rawPath, :parserVersion, 'PENDING_IDENTIFICATION')
				returning id
				""")
			.param("userId", userId)
			.param("receivedAt", Timestamp.from(receivedAt))
			.param("sha", sha)
			.param("inboxId", inboxId)
			.param("rawPath", rawPath)
			.param("parserVersion", parserVersion)
			.query(Long.class)
			.single();
	}

	private Map<String, Object> record(long id) {
		return jdbc.sql("""
				select status, platform, problem_no, title, raw_path, parser_version from studybot.solve_records where id = :id
				""").param("id", id).query().singleRow();
	}

	/** 커밋 하나를 담은 push 원본. 다른 커밋(앞)도 하나 넣어 SHA로 고르는지 본다. */
	private static Commit commit(String message, String... added) {
		String sha = UUID.randomUUID().toString().replace("-", "") + "abcdefgh";
		ObjectNode payload = JSON.createObjectNode();
		payload.put("ref", "refs/heads/main");
		payload.putObject("repository").put("id", 1);
		ArrayNode commits = payload.putArray("commits");
		ObjectNode other = commits.addObject();
		other.put("id", UUID.randomUUID().toString().replace("-", ""));
		other.put("message", "[Bronze V] Title: 다른 커밋 -BaekjoonHub");
		other.putArray("added").add("백준/Bronze/9999. 다른/다른.java");
		other.putArray("modified");
		ObjectNode target = commits.addObject();
		target.put("id", sha);
		target.put("message", message);
		ArrayNode addedPaths = target.putArray("added");
		List.of(added).forEach(addedPaths::add);
		target.putArray("modified");
		return new Commit(sha, payload.toString());
	}

	private record Commit(String sha, String payload) {
	}

	private record Summary(int identified, int unchanged, int skipped) {
	}

}
