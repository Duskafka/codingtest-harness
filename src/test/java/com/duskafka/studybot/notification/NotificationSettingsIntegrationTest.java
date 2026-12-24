package com.duskafka.studybot.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.notification.NotificationSettingsRows.SettingsRow;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.LocalTime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 개인 알림 설정 API (S28 만들 것 3): {@code GET}·{@code PUT /api/me/notification-settings}. 두 번째 알림과 방해 금지 시간을 사람마다 한 벌 두고 모든
 * 스터디에 쓴다. 경로에 사용자 ID가 없어 자기 것만 다룬다 (T19).
 */
@IntegrationTest
class NotificationSettingsIntegrationTest {

	private static final String URI = "/api/me/notification-settings";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	private StudyDayRows rows;

	private NotificationSettingsRows settings;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		settings = new NotificationSettingsRows(jdbc);
		api = new TestApi(mvc, jdbc);
	}

	private static void assertOff(JsonNode body) {
		assertThat(body.get("secondReminderMinutes").isNull()).isTrue();
		assertThat(body.get("quietHours").isNull()).isTrue();
	}

	@Test
	@DisplayName("S28: 설정한 적이 없으면 둘 다 꺼짐이다 (기본). 읽는 것만으로 행을 만들지 않는다")
	void offByDefault() {
		long alice = rows.newUser("s28-default");

		MvcTestResult result = api.get(alice, URI);

		assertThat(result).hasStatus(HttpStatus.OK);
		assertOff(TestApi.json(result));
		assertThat(settings.of(alice)).isEmpty();
	}

	@Test
	@DisplayName("S28: 저장하면 저장한 값을 주고 다시 읽어도 같다. 다시 저장하면 전체가 그 값으로 바뀐다")
	void savesBothSettings() {
		long alice = rows.newUser("s28-save");

		MvcTestResult saved = api.putJson(alice, URI, """
				{"secondReminderMinutes": 60, "quietHours": {"start": "23:00", "end": "07:30"}}
				""");

		assertThat(saved).hasStatus(HttpStatus.OK);
		assertThat(settings.of(alice)).contains(new SettingsRow(60, LocalTime.of(23, 0), LocalTime.of(7, 30)));
		for (JsonNode body : new JsonNode[] { TestApi.json(saved), TestApi.json(api.get(alice, URI)) }) {
			assertThat(body.get("secondReminderMinutes").asInt()).isEqualTo(60);
			assertThat(body.get("quietHours").get("start").asString()).isEqualTo("23:00");
			assertThat(body.get("quietHours").get("end").asString()).isEqualTo("07:30");
		}

		assertThat(api.putJson(alice, URI, "{\"secondReminderMinutes\": 30, \"quietHours\": null}"))
			.hasStatus(HttpStatus.OK);
		assertThat(settings.of(alice)).contains(new SettingsRow(30, null, null));
		assertThat(api.putJson(alice, URI, "{\"quietHours\": {\"start\": \"00:00\", \"end\": \"06:00\"}}"))
			.hasStatus(HttpStatus.OK);
		assertThat(settings.of(alice)).as("빠진 항목은 끈 것이다")
			.contains(new SettingsRow(null, LocalTime.MIDNIGHT, LocalTime.of(6, 0)));
	}

	@Test
	@DisplayName("S28: 둘 다 끄면 처음처럼 꺼짐이다")
	void turnsBothOff() {
		long alice = rows.newUser("s28-turn-off");
		settings.secondReminder(alice, 60);
		settings.quietHours(alice, "23:00", "07:00");

		MvcTestResult result = api.putJson(alice, URI, "{\"secondReminderMinutes\": null, \"quietHours\": null}");

		assertThat(result).hasStatus(HttpStatus.OK);
		assertOff(TestApi.json(result));
		assertOff(TestApi.json(api.get(alice, URI)));
	}

	@ParameterizedTest(name = "{0}분 전 → {1}")
	@CsvSource({ "9, 400", "10, 200", "180, 200", "181, 400", "-1, 400" })
	@DisplayName("S28: 두 번째 알림은 마감 10~180분 전이다. 벗어나면 400이고 어느 항목인지 알려 준다")
	void secondReminderRange(int minutes, int status) {
		long alice = rows.newUser("s28-range");

		MvcTestResult result = api.putJson(alice, URI, "{\"secondReminderMinutes\": " + minutes + "}");

		assertThat(result).hasStatus(status);
		if (status == 400) {
			assertThat(TestApi.json(result).get("errors").get(0).get("field").asString())
				.isEqualTo("secondReminderMinutes");
			assertThat(settings.of(alice)).isEmpty();
		}
	}

	@Test
	@DisplayName("S28: 방해 금지의 시작과 끝이 같으면 400이고 까닭을 알려 준다 (하루 종일인지 꺼짐인지 알 수 없음)")
	void sameStartAndEndIsRejected() {
		long alice = rows.newUser("s28-same");
		settings.quietHours(alice, "23:00", "07:00");

		MvcTestResult result = api.putJson(alice, URI, "{\"quietHours\": {\"start\": \"23:00\", \"end\": \"23:00\"}}");

		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(TestApi.json(result).get("detail").asString()).isEqualTo("방해 금지 시간의 시작과 끝은 달라야 해요.");
		assertThat(settings.of(alice)).as("그대로 둔다")
			.contains(new SettingsRow(null, LocalTime.of(23, 0), LocalTime.of(7, 0)));
	}

	@ParameterizedTest
	@ValueSource(strings = { "{\"quietHours\": {\"start\": \"23:00\"}}", "{\"quietHours\": {\"start\": null, \"end\": \"07:00\"}}",
			"{\"quietHours\": {}}", "{\"quietHours\": {\"start\": \"25:00\", \"end\": \"07:00\"}}",
			"{\"quietHours\": {\"start\": \"23:00:30\", \"end\": \"07:00\"}}", "{\"secondReminderMinutes\": \"한 시간\"}",
			"[]", "" })
	@DisplayName("S28: 시작·끝 중 하나만 있거나, 시각이 HH:mm이 아니거나, 분이 숫자가 아니거나, 본문이 없으면 400이다")
	void malformedBodyIsRejected(String body) {
		long alice = rows.newUser("s28-malformed");

		assertThat(api.putJson(alice, URI, body)).hasStatus(HttpStatus.BAD_REQUEST);

		assertThat(settings.of(alice)).isEmpty();
	}

	@Test
	@DisplayName("T19: 다른 사용자의 개인 알림 설정을 읽거나 바꿀 수 없다")
	void t19OnlyMyOwnSettings() {
		long alice = rows.newUser("s28-t19-alice");
		long mallory = rows.newUser("s28-t19-mallory");
		settings.secondReminder(alice, 60);
		settings.quietHours(alice, "23:00", "07:00");
		SettingsRow before = settings.of(alice).orElseThrow();

		assertOff(TestApi.json(api.get(mallory, URI)));
		assertOff(TestApi.json(api.get(mallory, URI + "?userId=" + alice)));
		assertThat(api.putJson(mallory, URI, "{\"userId\": " + alice + ", \"secondReminderMinutes\": 30}"))
			.hasStatus(HttpStatus.OK);
		assertThat(api.get(mallory, URI + "/" + alice)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.putJson(mallory, URI + "/" + alice, "{}")).hasStatus(HttpStatus.NOT_FOUND);

		assertThat(settings.of(alice)).contains(before);
		assertThat(settings.of(mallory)).contains(new SettingsRow(30, null, null));
	}

	@Test
	@DisplayName("S28: 로그인하지 않으면 읽을 수도 바꿀 수도 없다 (401)")
	void requiresLogin() {
		assertThat(api.getAnonymous(URI)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(api.putJsonAnonymous(URI, "{}")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@ParameterizedTest(name = "{0}분, {1}~{2}")
	@CsvSource({ "9,,", "181,,", ", 23:00,", ",, 07:00", ", 23:00, 23:00" })
	@DisplayName("S28: DB도 범위를 벗어난 분, 한쪽만 있는 방해 금지, 시작과 끝이 같은 방해 금지를 막는다")
	void databaseRejectsInvalidValues(@Nullable Integer minutes, @Nullable String start, @Nullable String end) {
		long alice = rows.newUser("s28-check");

		assertThatThrownBy(() -> settings.insertRaw(alice, minutes, start, end))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

}
