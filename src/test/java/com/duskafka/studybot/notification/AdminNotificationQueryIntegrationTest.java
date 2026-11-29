package com.duskafka.studybot.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Instant;
import java.time.LocalDate;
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
 * S15 관리자 도구: 알림 발송 상태 조회 ({@code GET /admin/notifications}, 5.17). 거르기(상태·종류·스터디·사용자)와 상태별 수, 최근 것부터의
 * 목록을 돌려준다. 내용(payload)은 담지 않는다.
 */
@IntegrationTest
class AdminNotificationQueryIntegrationTest {

	private static final Instant AT = Instant.parse("2026-11-20T03:00:00Z");

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	private TestApi api;

	private NotificationRows notifications;

	private StudyDayRows rows;

	private long admin;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		notifications = new NotificationRows(jdbc);
		rows = new StudyDayRows(jdbc);
		admin = AdminUsers.adminUserId(jdbc);
	}

	@Test
	@DisplayName("S15: 스터디로 거르면 그 스터디의 알림을 최근 것부터 보여 주고, 상태별 수를 함께 준다. 내용은 담지 않는다")
	void listsNotificationsOfStudyWithCounts() {
		long user = rows.newUser("admin-notify");
		long studyId = rows.newStudy(StudyDayRows.SEOUL);
		long pending = notifications.insertPending("REMINDER", studyId, user, NOV_20, "{\"title\": \"비밀 아님\"}", AT,
				AT.plusSeconds(3600));
		long failed = notifications.insertPending("RULE_CHANGED", studyId, user, null, "{}", AT, AT.plusSeconds(3600));
		jdbc.sql("update studybot.notifications set status = 'FAILED', attempts = 1, last_error = 'HTTP 410' where id = :id")
			.param("id", failed)
			.update();

		MvcTestResult result = api.getWithParams(admin, "/admin/notifications", "studyId", Long.toString(studyId));

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("totalElements").asLong()).isEqualTo(2);
		assertThat(body.get("counts").get("PENDING").asLong()).isEqualTo(1);
		assertThat(body.get("counts").get("FAILED").asLong()).isEqualTo(1);
		assertThat(body.get("counts").get("SENT").asLong()).isZero();
		JsonNode first = body.get("items").get(0);
		assertThat(first.get("id").asLong()).as("최근 것부터").isEqualTo(failed);
		assertThat(first.get("type").asString()).isEqualTo("RULE_CHANGED");
		assertThat(first.get("channel").asString()).isEqualTo("WEB_PUSH");
		assertThat(first.get("studyId").asLong()).isEqualTo(studyId);
		assertThat(first.get("userId").asLong()).isEqualTo(user);
		assertThat(first.get("status").asString()).isEqualTo("FAILED");
		assertThat(first.get("attempts").asInt()).isEqualTo(1);
		assertThat(first.get("lastError").asString()).isEqualTo("HTTP 410");
		assertThat(first.has("payload")).as("내용은 담지 않는다").isFalse();
		assertThat(body.get("items").get(1).get("id").asLong()).isEqualTo(pending);
		assertThat(body.get("items").get(1).get("studyDay").asString()).isEqualTo("2026-11-20");
		assertThat(body.toString()).doesNotContain("비밀 아님");
	}

	@Test
	@DisplayName("S15: 상태·종류·사용자로 거르고 쪽을 나눈다")
	void filtersAndPages() {
		long user = rows.newUser("admin-notify-filter");
		long other = rows.newUser("admin-notify-other");
		long studyId = rows.newStudy(StudyDayRows.SEOUL);
		for (int i = 0; i < 3; i++) {
			notifications.insertPending("REMINDER", studyId, user, NOV_20, "{}", AT, AT.plusSeconds(3600));
		}
		notifications.insertPending("REMINDER", studyId, other, NOV_20, "{}", AT, AT.plusSeconds(3600));
		long failed = notifications.insertPending("SHARE_PROMPT", studyId, user, NOV_20, "{}", AT, AT.plusSeconds(3600));
		jdbc.sql("update studybot.notifications set status = 'FAILED' where id = :id").param("id", failed).update();

		JsonNode byStatus = TestApi.json(api.getWithParams(admin, "/admin/notifications", "studyId",
				Long.toString(studyId), "status", "FAILED"));
		JsonNode byUserAndType = TestApi.json(api.getWithParams(admin, "/admin/notifications", "studyId",
				Long.toString(studyId), "userId", Long.toString(user), "type", "REMINDER", "page", "1", "size", "2"));

		assertThat(byStatus.get("totalElements").asLong()).isEqualTo(1);
		assertThat(byStatus.get("items").get(0).get("id").asLong()).isEqualTo(failed);
		assertThat(byUserAndType.get("totalElements").asLong()).isEqualTo(3);
		assertThat(byUserAndType.get("page").asInt()).isEqualTo(1);
		assertThat(byUserAndType.get("size").asInt()).isEqualTo(2);
		assertThat(byUserAndType.get("items").size()).isEqualTo(1);
	}

	@Test
	@DisplayName("S15: 모르는 상태·종류나 범위 밖 쪽 크기는 400이다")
	void rejectsInvalidFilters() {
		assertThat(api.getWithParams(admin, "/admin/notifications", "status", "LOST")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(api.getWithParams(admin, "/admin/notifications", "type", "EMAIL")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(api.getWithParams(admin, "/admin/notifications", "size", "101")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(api.getWithParams(admin, "/admin/notifications", "page", "-1")).hasStatus(HttpStatus.BAD_REQUEST);
	}

}
