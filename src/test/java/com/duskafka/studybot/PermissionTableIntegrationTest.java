package com.duskafka.studybot;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.notification.DiscordStub;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.progress.StudyDayRows;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * T19: 권한 표(api.md 4.4의 '권한' 칸, 4.5)를 엔드포인트마다, 사람마다 본다 (S05 후속).
 *
 * <p>권한 테스트는 엔드포인트를 만든 단계마다 따로 있어서 나간 사람, 내보낸 사람, 방장을 넘긴 사람이 빠진 곳이 있다. 여기서는
 * {@code /api/studies/{id}} 아래의 엔드포인트를 모두 같은 사람들로 본다. 앱에 등록된 매핑과 견주므로, 그 아래에 새로 만든 엔드포인트가 표에 없으면
 * 실패한다. 권한을 정해 표에 넣는다.
 *
 * <p>그 밖의 엔드포인트는 로그인이 필요한지와 관리자만 되는지까지만 본다. 권한 칸이 '본인'이면(예: {@code PATCH /api/me/solves/{id}}) 남의 것으로
 * 요청하는 T19 테스트를 그 엔드포인트의 테스트에 따로 쓴다.
 */
@IntegrationTest
class PermissionTableIntegrationTest {

	/** 스터디 일 11-25의 10시에 요청한다. 2기(11-01~11-28)의 이어가기 질문이 열려 있다 (11-21 22:00부터). */
	private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);

	private static final long MISSING_STUDY = 999_999_999L;

	/** 로그인하지 않아도 되는 엔드포인트. 앞의 둘은 '공개', 웹훅 셋은 '서명'이나 '확인 헤더'다 (api.md 4.4). */
	private static final Set<String> WITHOUT_LOGIN = Set.of("GET /api/invitations/{token}", "GET /api/push/vapid-public-key",
			"POST /webhooks/github", "POST /webhooks/discord", "POST /webhooks/kakao-share");

	private static final String STUDY = "/api/studies/{studyId}";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping mappings;

	private TestApi api;

	private StudyDayRows rows;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		rows = new StudyDayRows(jdbc);
		clock.setInstant(seoul(TODAY, 10, 0));
	}

	/** 스터디 ID가 경로에 있는 엔드포인트. 권한이 있는 사람이 받는 상태까지 적어, 요청이 틀려서 거절된 것을 막혔다고 세지 않는다. */
	static Stream<Endpoint> studyEndpoints() {
		return Stream.of(
				member("GET", "", HttpStatus.OK, null),
				member("GET", "/today", HttpStatus.OK, null),
				member("GET", "/days/{date}", HttpStatus.OK, null),
				member("GET", "/days/{date}/self-reports", HttpStatus.OK, null),
				member("GET", "/share-card", HttpStatus.OK, null).query("type=today"),
				member("GET", "/appeals", HttpStatus.OK, null),
				member("GET", "/appeals/{appealId}", HttpStatus.OK, null),
				member("GET", "/appeals/filing-period", HttpStatus.OK, null).query("studyDay={date}"),
				member("GET", "/ledger", HttpStatus.OK, null),
				member("GET", "/settlements", HttpStatus.OK, null).query("period=SEASON"),
				member("GET", "/seasons/summary", HttpStatus.OK, null),
				member("GET", "/stats", HttpStatus.OK, null),
				member("POST", "/self-reports", HttpStatus.CREATED,
						"{\"studyDay\": \"{date}\", \"platform\": \"BOJ\", \"problemNo\": \"2557\"}"),
				// 권한 칸이 '본인'이지만 지금 멤버여야 하는 것은 같다. 나간 사람은 자기 것으로 요청한다. 남의 것은 SelfReportIntegrationTest가 본다
				member("DELETE", "/self-reports/{reportId}", HttpStatus.NO_CONTENT, null),
				member("POST", "/exemptions", HttpStatus.OK, "{\"studyDay\": \"{date}\"}"),
				member("DELETE", "/exemptions/{studyDay}", HttpStatus.OK, null),
				member("POST", "/appeals", HttpStatus.CREATED,
						"{\"type\": \"SELF_REPORT_OBJECTION\", \"selfReportId\": {otherReportId}, \"reason\": \"증거가 없어요\"}"),
				member("POST", "/seasons/next/confirm", HttpStatus.OK, "{\"seasonSeq\": 2, \"answer\": \"CONTINUE\"}"),
				member("DELETE", "/members/me", HttpStatus.NO_CONTENT, null),
				owner("PATCH", "", HttpStatus.OK, "{\"name\": \"새 이름\"}"),
				owner("PUT", "/rules", HttpStatus.OK, """
						{"basedOnRuleId": {ruleId}, "dailyGoal": 3, "dayBoundary": "00:00", "graceMinutes": 30, "restDays": [],
						 "penaltyType": "FINE", "fineAmount": 1000, "exemptionsPerSeason": 4, "reminderOffsetMinutes": 120,
						 "selfReportMode": "IMMEDIATE", "seasonLengthDays": 28, "showFineAmount": false}
						"""),
				owner("POST", "/invitations", HttpStatus.CREATED, "{}"),
				owner("DELETE", "/invitations", HttpStatus.NO_CONTENT, null),
				owner("DELETE", "/invitations/{invitationId}", HttpStatus.NO_CONTENT, null),
				owner("DELETE", "/members/{userId}", HttpStatus.NO_CONTENT, null),
				owner("POST", "/closing", HttpStatus.OK, null),
				owner("DELETE", "/closing", HttpStatus.OK, null),
				owner("GET", "/channels/discord", HttpStatus.OK, null),
				owner("PUT", "/channels/discord", HttpStatus.OK, "{\"webhookUrl\": null}"),
				owner("POST", "/channels/discord/test", HttpStatus.OK, null),
				owner("POST", "/appeals/{appealId}/decision", HttpStatus.OK, "{\"decision\": \"REJECTED\"}"),
				owner("POST", "/ledger/entries", HttpStatus.CREATED,
						"{\"userId\": {userId}, \"seasonId\": {seasonId}, \"entryType\": \"PAYMENT\", \"amount\": 500}"));
	}

	/**
	 * '나간 사람'은 스스로 나간 사람이다. 이어가기에서 그만한 사람은 유예가 끝날 때까지 전날의 수동 인증을 내고 철회할 수 있어(R14)
	 * {@code SeasonStopGraceIntegrationTest}가 따로 본다.
	 */
	@ParameterizedTest(name = "T19: {0}")
	@MethodSource("studyEndpoints")
	@DisplayName("T19: 스터디 엔드포인트는 멤버가 아니면 404, 방장만 하는 일은 다른 멤버에게 403이고, 거절한 요청은 아무것도 바꾸지 않는다")
	void studyEndpointFollowsThePermissionTable(Endpoint endpoint) {
		Study study = newStudy();
		prepare(endpoint, study);
		Map<String, String> before = snapshot();

		assertThat(send(null, endpoint, study)).as("로그인하지 않음").hasStatus(HttpStatus.UNAUTHORIZED);
		String missing = detail(send(study.strangers().get("스터디가 없는 사람"), endpoint, study.withId(MISSING_STUDY)));
		study.strangers().forEach((who, userId) -> {
			MvcTestResult result = send(userId, endpoint, study);
			assertThat(result).as(who).hasStatus(HttpStatus.NOT_FOUND);
			assertThat(detail(result)).as("%s: 없는 스터디와 같은 말로 답한다", who).isEqualTo(missing);
		});
		study.formerMembers()
			.forEach((who, userId) -> assertThat(send(userId, endpoint, study)).as(who).hasStatus(HttpStatus.NOT_FOUND));
		if (endpoint.ownerOnly()) {
			study.plainMembers()
				.forEach((who, userId) -> assertThat(send(userId, endpoint, study)).as(who).hasStatus(HttpStatus.FORBIDDEN));
		}

		assertThat(snapshot()).as("거절한 요청 뒤의 데이터").isEqualTo(before);
		long allowed = endpoint.ownerOnly() ? study.owner() : study.member();
		assertThat(send(allowed, endpoint, study)).as("권한이 있으면 같은 요청이 된다").hasStatus(endpoint.success());
	}

	@Test
	@DisplayName("T19: 스터디 ID가 경로에 있는 엔드포인트는 모두 이 표에 있다. 새로 만들면 권한을 정해 넣는다")
	void everyStudyEndpointIsInTheTable() {
		Set<String> registered = registered().stream()
			.filter(mapping -> mapping.contains(" /api/studies/{"))
			.collect(Collectors.toSet());

		assertThat(registered).isEqualTo(studyEndpoints().map(Endpoint::toString).collect(Collectors.toSet()));
	}

	@Test
	@DisplayName("T19: 공개·서명 엔드포인트를 뺀 모두가 로그인을 요구한다")
	void everythingElseNeedsLogin() {
		Set<String> registered = registered();
		assertThat(registered).containsAll(WITHOUT_LOGIN);

		for (String mapping : registered) {
			if (!WITHOUT_LOGIN.contains(mapping)) {
				// 설치 뒤 GitHub이 브라우저를 보내는 주소라 오류 대신 홈으로 보낸다 (S07, GithubSetupIntegrationTest)
				HttpStatus denied = mapping.equals("GET /github/setup") ? HttpStatus.FOUND : HttpStatus.UNAUTHORIZED;
				assertThat(sendWithoutValues(null, mapping)).as(mapping).hasStatus(denied);
			}
		}
	}

	@Test
	@DisplayName("T19: 관리자 엔드포인트는 스터디의 방장이라도 관리자가 아니면 모두 403이다")
	void adminEndpointsRefuseOwners() {
		long owner = newStudy().owner();
		List<String> admin = registered().stream().filter(mapping -> mapping.contains(" /admin/")).toList();
		assertThat(admin).isNotEmpty();

		assertThat(admin).allSatisfy(mapping -> assertThat(sendWithoutValues(owner, mapping)).hasStatus(HttpStatus.FORBIDDEN));
	}

	/** 앱에 등록된 엔드포인트. {@code "GET /api/studies/{studyId}"} 모양이다. HTTP 메서드를 적지 않은 매핑은 표와 견줄 수 없어 실패한다. */
	private Set<String> registered() {
		Set<String> registered = new HashSet<>();
		mappings.getHandlerMethods().forEach((mapping, handler) -> {
			if (handler.getBeanType().getPackageName().startsWith("com.duskafka.studybot.")) {
				Set<RequestMethod> methods = mapping.getMethodsCondition().getMethods();
				assertThat(methods).as("%s의 HTTP 메서드", handler).isNotEmpty();
				methods.forEach(method -> mapping.getPatternValues().forEach(pattern -> registered.add(method + " " + pattern)));
			}
		});
		return registered;
	}

	private MvcTestResult send(@Nullable Long userId, Endpoint endpoint, Study study) {
		String uri = STUDY + endpoint.path() + (endpoint.query() == null ? "" : "?" + endpoint.query());
		return api.request(userId, HttpMethod.valueOf(endpoint.method()), study.fill(uri, userId),
				endpoint.body() == null ? null : study.fill(endpoint.body(), userId));
	}

	/** 처리기에 닿기 전에 거절되는 요청이라 경로 변수에는 아무 값이나 넣고 본문은 비운다. */
	private MvcTestResult sendWithoutValues(@Nullable Long userId, String mapping) {
		String[] methodAndPath = mapping.split(" ");
		return api.request(userId, HttpMethod.valueOf(methodAndPath[0]), methodAndPath[1].replaceAll("\\{\\w+}", "1"), null);
	}

	private static String detail(MvcTestResult result) {
		return TestApi.json(result).path("detail").asString("(없음)");
	}

	/** 이 요청이 성공하려면 먼저 있어야 하는 것. */
	private void prepare(Endpoint endpoint, Study study) {
		switch (endpoint.toString()) {
			case "DELETE " + STUDY + "/exemptions/{studyDay}" -> assertThat(api.postJson(study.member(),
					"/api/studies/{id}/exemptions", "{\"studyDay\": \"" + TODAY + "\"}", study.id()))
				.hasStatus(HttpStatus.OK);
			case "DELETE " + STUDY + "/closing" ->
				assertThat(api.postJson(study.owner(), "/api/studies/{id}/closing", "", study.id())).hasStatus(HttpStatus.OK);
			default -> {
			}
		}
	}

	/** 1기(10-04~10-31)가 끝나 정산이 확정됐고 2기(11-01~11-28)가 진행 중인 스터디. 방장을 한 번 넘겼고, 한 명은 나갔고 한 명은 내보냈다. */
	private Study newStudy() {
		LedgerStudy base = new LedgerRows(jdbc).study("t19-first-owner", "FINE", 1000);
		long id = base.studyId();
		long firstOwner = base.ownerId();
		new NotificationRows(jdbc).setOwner(id, firstOwner);
		// 하루 목표를 2문제로 올려, 수동 인증을 하나 낸 날에도 면제권을 쓸 수 있게 한다 (R8)
		jdbc.sql("update studybot.study_rules set daily_goal = 2 where study_id = :id").param("id", id).update();
		jdbc.sql("update studybot.seasons set seq = 2 where id = :id").param("id", base.seasonId()).update();
		jdbc.sql("""
				insert into studybot.seasons (study_id, seq, start_day, end_day, status, settling_started_at, created_at)
				values (:studyId, 1, date '2026-10-04', date '2026-10-31', 'CLOSED', :settledAt, :settledAt)
				""").param("studyId", id).param("settledAt", Timestamp.from(seoul(NOV_1, 1, 0))).update();
		long owner = join(id, "t19-owner");
		long target = join(id, "t19-target");
		long left = join(id, "t19-left");
		long removed = join(id, "t19-removed");
		Map<Long, Long> reports = new HashMap<>();
		List.of(base.memberId(), left, removed).forEach(userId -> reports.put(userId, selfReport(id, userId, "1000")));
		assertThat(api.patchJson(firstOwner, "/api/studies/{id}", "{\"ownerUserId\": " + owner + "}", id))
			.hasStatus(HttpStatus.OK);
		assertThat(api.delete(left, "/api/studies/{id}/members/me", id)).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(api.delete(owner, "/api/studies/{id}/members/{userId}", id, removed)).hasStatus(HttpStatus.NO_CONTENT);

		Map<String, Long> strangers = new LinkedHashMap<>();
		strangers.put("스터디가 없는 사람", rows.newUser("t19-stranger"));
		strangers.put("다른 스터디의 방장", new LedgerRows(jdbc).study("t19-other", "FINE", 1000).ownerId());
		strangers.put("이 스터디의 멤버가 아닌 관리자", AdminUsers.adminUserId(jdbc));
		Map<String, Long> formerMembers = new LinkedHashMap<>();
		formerMembers.put("나간 사람", left);
		formerMembers.put("내보낸 사람", removed);
		Map<String, Long> plainMembers = new LinkedHashMap<>();
		plainMembers.put("멤버", base.memberId());
		plainMembers.put("방장을 넘긴 사람", firstOwner);

		long ownerReport = selfReport(id, owner, "1001");
		DiscordStub.Webhook webhook = DiscordStub.newWebhook();
		DiscordStub.reply(webhook, 204);
		assertThat(api.putJson(owner, "/api/studies/{id}/channels/discord",
				"{\"webhookUrl\": \"" + webhook.officialUrl() + "\"}", id))
			.hasStatus(HttpStatus.OK);
		Map<String, Object> values = Map.of("{date}", TODAY, "{studyDay}", TODAY, "{userId}", target, "{seasonId}",
				base.seasonId(), "{ruleId}", ruleOf(id), "{otherReportId}", selfReport(id, target, "1002"),
				"{appealId}", createdId(base.memberId(), "/api/studies/{id}/appeals",
						"{\"type\": \"SELF_REPORT_OBJECTION\", \"selfReportId\": " + ownerReport + ", \"reason\": \"증거가 없어요\"}", id),
				"{invitationId}", createdId(owner, "/api/studies/{id}/invitations", "{}", id));
		return new Study(id, owner, base.memberId(), strangers, formerMembers, plainMembers, reports, values);
	}

	private long join(long studyId, String login) {
		long userId = rows.newUser(login);
		rows.join(studyId, userId, NOV_1);
		return userId;
	}

	private long ruleOf(long studyId) {
		return jdbc.sql("select id from studybot.study_rules where study_id = :id").param("id", studyId).query(Long.class).single();
	}

	private long selfReport(long studyId, long userId, String problemNo) {
		return createdId(userId, "/api/studies/{id}/self-reports",
				"{\"studyDay\": \"" + TODAY + "\", \"platform\": \"BOJ\", \"problemNo\": \"" + problemNo + "\"}", studyId);
	}

	private long createdId(long userId, String uri, String body, long studyId) {
		MvcTestResult result = api.postJson(userId, uri, body, studyId);
		assertThat(result).as(uri).hasStatus(HttpStatus.CREATED);
		return TestApi.json(result).get("id").asLong();
	}

	/** 테이블마다 모든 행의 지문. 요청마다 바뀔 수 있는 세션과 스케줄 잠금은 뺀다. */
	private Map<String, String> snapshot() {
		String everyTable = jdbc.sql("""
				select string_agg(format('select %L as name, coalesce(md5(string_agg(t::text, '''' order by t::text)), '''') as rows
					from studybot.%I t', table_name, table_name), ' union all ')
				from information_schema.tables
				where table_schema = 'studybot' and table_name not like 'spring_session%' and table_name <> 'shedlock'
				""").query(String.class).single();
		return jdbc.sql(everyTable)
			.query((rs, rowNum) -> Map.entry(rs.getString("name"), rs.getString("rows")))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	private static Endpoint member(String method, String path, HttpStatus success, @Nullable String body) {
		return new Endpoint(method, path, null, body, false, success);
	}

	private static Endpoint owner(String method, String path, HttpStatus success, @Nullable String body) {
		return new Endpoint(method, path, null, body, true, success);
	}

	/**
	 * 권한 표의 한 줄. 경로·쿼리·본문의 {@code {이름}}은 스터디의 값으로 채운다 ({@link Study#fill}).
	 *
	 * @param path {@code /api/studies/{studyId}} 뒤의 경로
	 * @param ownerOnly 참이면 방장만, 거짓이면 지금 멤버인 사람만
	 * @param success 권한이 있는 사람이 받는 상태
	 */
	private record Endpoint(String method, String path, @Nullable String query, @Nullable String body, boolean ownerOnly,
			HttpStatus success) {

		Endpoint query(String query) {
			return new Endpoint(this.method, this.path, query, this.body, this.ownerOnly, this.success);
		}

		@Override
		public String toString() {
			return this.method + " " + STUDY + this.path;
		}

	}

	/**
	 * 요청할 스터디.
	 *
	 * @param strangers 멤버였던 적이 없는 사람들. 이 스터디가 있는지도 몰라야 한다
	 * @param formerMembers 멤버였다가 나간 사람들
	 * @param plainMembers 방장이 아닌 멤버들
	 * @param reports 사용자마다 멤버일 때 낸 수동 인증. {@code {reportId}}에 넣고, 낸 적이 없는 사람은 {@code member}의 것을 넣는다
	 * @param values 경로·쿼리·본문에 넣을 그 밖의 값
	 */
	private record Study(long id, long owner, long member, Map<String, Long> strangers, Map<String, Long> formerMembers,
			Map<String, Long> plainMembers, Map<Long, Long> reports, Map<String, Object> values) {

		Study withId(long otherId) {
			return new Study(otherId, this.owner, this.member, this.strangers, this.formerMembers, this.plainMembers,
					this.reports, this.values);
		}

		String fill(String template, @Nullable Long userId) {
			Long report = this.reports.getOrDefault(userId, this.reports.get(this.member));
			String filled = template.replace("{studyId}", Long.toString(this.id)).replace("{reportId}", report.toString());
			for (Map.Entry<String, Object> value : this.values.entrySet()) {
				filled = filled.replace(value.getKey(), value.getValue().toString());
			}
			return filled;
		}

	}

}
