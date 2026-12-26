package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.progress.StudyDayRows;
import jakarta.validation.constraints.Max;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;

/**
 * 다룰 수 없는 큰 값은 서버 오류(500)가 아니라 400과 칸 이름으로 답한다 (security.md 9.7 '입력 검증', S10 후속).
 *
 * <p>쪽 번호는 크기와 곱하면 정수 범위를 넘고, 아주 먼 날짜는 PostgreSQL이 저장하는 범위를 넘는다.
 */
@IntegrationTest
class RequestBoundsIntegrationTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);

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

	private long user;

	private long study;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		rows = new StudyDayRows(jdbc);
		clock.setInstant(StudyDayRows.seoul(TODAY, 10, 0));
		user = rows.newUser("request-bounds");
		study = rows.standardStudy(user).studyId();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "/api/me/solves", "/api/me/push-subscriptions", "/api/studies", "/api/me/grace-studies",
			"/api/studies/{id}/appeals", "/api/studies/{id}/days/2026-11-25/self-reports", "/api/studies/{id}/ledger",
			"/api/studies/{id}/settlements?period=WEEK", "/admin/notifications" })
	@DisplayName("S10 후속: 목록의 쪽 번호는 100,000까지다. 넘으면 400이고 page 칸을 알려 준다")
	void pageHasAnUpperBound(String path) {
		long caller = path.startsWith("/admin/") ? AdminUsers.adminUserId(jdbc) : user;
		String uri = path + (path.contains("?") ? "&" : "?") + "size=50&page=";

		assertThat(api.get(caller, uri.replace("{id}", "" + study) + 100_000)).hasStatus(HttpStatus.OK);
		for (long page : List.of(100_001L, 107_374_183L, (long) Integer.MAX_VALUE)) {
			assertInvalid(api.get(caller, uri.replace("{id}", "" + study) + page), "page");
		}
	}

	@Test
	@DisplayName("S10 후속: page를 받는 엔드포인트는 모두 위쪽 한도가 있다. 새로 만들면 @Max를 붙인다")
	void everyPageParameterHasAnUpperBound() {
		List<String> pages = mappings.getHandlerMethods()
			.entrySet()
			.stream()
			.filter(entry -> pageParameter(entry.getValue()) != null)
			.map(entry -> entry.getKey() + " " + pageParameter(entry.getValue()))
			.toList();

		assertThat(pages).hasSizeGreaterThanOrEqualTo(10).allSatisfy(page -> assertThat(page).endsWith(" bounded"));
	}

	private static @Nullable String pageParameter(HandlerMethod handler) {
		return Arrays.stream(handler.getMethodParameters())
			.filter(parameter -> parameter.hasParameterAnnotation(RequestParam.class))
			.filter(parameter -> parameter.getParameter().getName().equals("page"))
			.map(parameter -> parameter.hasParameterAnnotation(Max.class) ? "bounded" : "unbounded")
			.findFirst()
			.orElse(null);
	}

	@ParameterizedTest
	@ValueSource(strings = { "-999999999-01-01", "-4713-01-01", "0000-12-31", "+10000-01-01", "+999999999-12-31" })
	@DisplayName("S10·S22·S24 후속: 조회에 그대로 쓰는 날짜가 1~9999년 밖이면 400이고 칸 이름을 알려 준다")
	void farDatesAreRejected(String day) {
		assertInvalid(api.getWithParams(user, "/api/me/solves", "from", day + "T00:00:00Z"), "from");
		assertInvalid(api.getWithParams(user, "/api/me/solves", "to", day + "T00:00:00Z"), "to");
		assertInvalid(api.getWithParams(user, "/api/studies/" + study + "/appeals/filing-period", "studyDay", day), "studyDay");
		assertInvalid(api.postJson(user, "/api/studies/{id}/appeals", appeal(day), study), "studyDay");
		assertInvalid(api.getWithParams(AdminUsers.adminUserId(jdbc), "/admin/metrics", "week", day), "week");
	}

	@ParameterizedTest
	@ValueSource(strings = { "0001-01-01", "9999-12-31" })
	@DisplayName("S10·S22·S24 후속: 범위의 양 끝 날짜는 전처럼 다룬다")
	void datesAtTheEdgesAreAccepted(String day) {
		assertThat(api.getWithParams(user, "/api/me/solves", "from", day + "T00:00:00Z")).hasStatus(HttpStatus.OK);
		assertThat(api.getWithParams(user, "/api/me/solves", "to", day + "T23:59:59Z")).hasStatus(HttpStatus.OK);
		assertThat(api.getWithParams(user, "/api/studies/" + study + "/appeals/filing-period", "studyDay", day))
			.hasStatus(HttpStatus.OK);
		assertThat(api.postJson(user, "/api/studies/{id}/appeals", appeal(day), study)).as("판정하지 않은 날")
			.hasStatus(HttpStatus.CONFLICT);
		assertThat(api.getWithParams(AdminUsers.adminUserId(jdbc), "/admin/metrics", "week", day)).as("월요일, 지난 주만")
			.hasStatus(day.equals("0001-01-01") ? HttpStatus.OK : HttpStatus.BAD_REQUEST);
	}

	@ParameterizedTest
	@ValueSource(strings = { "\\u2028", "\\u2029", "\\u0085", "\\u00a0", "\\u1680", "\\u2003", "\\u2007", "\\u202f", "\\u205f",
			"\\u3000", "\\u001c", "\\u001d", "\\u001e", "\\u001f", " ", "\\t", "\\n" })
	@DisplayName("S11·S22 후속: 증거 링크에는 어떤 공백 문자도 넣을 수 없다. 400이고 칸 이름을 알려 준다")
	void evidenceUrlRejectsEveryKindOfSpace(String escapedSpace) {
		String url = "https://example.com/a" + escapedSpace + "b";

		assertInvalid(api.postJson(user, "/api/studies/{id}/self-reports", selfReport(url), study), "evidenceUrl");
		assertInvalid(api.postJson(user, "/api/studies/{id}/appeals", """
				{"type": "JUDGMENT", "studyDay": "2026-11-24", "reason": "정정해 주세요", "evidenceUrl": "%s"}
				""".formatted(url), study), "evidenceUrl");
	}

	@Test
	@DisplayName("S11 후속: 한글과 쿼리가 든 증거 링크는 전처럼 받는다")
	void ordinaryEvidenceUrlIsAccepted() {
		assertThat(api.postJson(user, "/api/studies/{id}/self-reports", selfReport("https://example.com/풀이?a=1&b=%20#끝"), study))
			.hasStatus(HttpStatus.CREATED);
	}

	private static String appeal(String day) {
		return "{\"type\": \"JUDGMENT\", \"studyDay\": \"" + day + "\", \"reason\": \"정정해 주세요\"}";
	}

	private static String selfReport(String evidenceUrl) {
		return "{\"studyDay\": \"" + TODAY + "\", \"platform\": \"BOJ\", \"problemNo\": \"2557\", \"evidenceUrl\": \""
				+ evidenceUrl + "\"}";
	}

	private static void assertInvalid(MvcTestResult result, String field) {
		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
		JsonNode errors = TestApi.json(result).get("errors");
		assertThat(errors).hasSize(1);
		assertThat(errors.get(0).get("field").asString()).isEqualTo(field);
	}

}
