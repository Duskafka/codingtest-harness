package com.duskafka.studybot.study;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 규칙 항목 '공유 카드 벌금 금액 표시' (S21 만들 것 4, R1 기본 끔, R2 다음 스터디 일부터, 5.8 {@code RULE_CHANGED}, T11, T19).
 */
class ShowFineAmountRuleIntegrationTest extends StudyTestSupport {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** 11/20 12:00 KST: 스터디를 만드는 시각. 1기는 11/21부터다. */
	private static final String CREATED_AT = "2026-11-20T03:00:00Z";

	/** 11/25 12:00 KST: 1기 중간. */
	private static final Instant MID_SEASON = Instant.parse("2026-11-25T03:00:00Z");

	private static final LocalDate SEASON_1 = LocalDate.of(2026, 11, 21);

	private static final LocalDate NEXT_DAY = LocalDate.of(2026, 11, 26);

	private TestUser owner;

	private TestUser member;

	private long studyId;

	@BeforeEach
	void setUp() {
		setClock(CREATED_AT);
		owner = newUser("s21-rule-owner");
		member = newUser("s21-rule-member");
		studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		clock.setInstant(MID_SEASON);
	}

	@Test
	@DisplayName("S21: 기본은 끔이고, 만들 때 켤 수 있다 (R1)")
	void offByDefaultAndCanBeOnFromTheStart() {
		assertThat(detail(studyId).path("rule").path("showFineAmount").asBooleanOpt()).contains(false);

		long on = createStudyWithBody(owner, """
				{"name": "S21 켬", "mode": "GROUP", "rule": {"penaltyType": "FINE", "showFineAmount": true}}
				""");

		assertThat(detail(on).path("rule").path("showFineAmount").asBooleanOpt()).contains(true);
	}

	@Test
	@DisplayName("T11: 켜면 다음 스터디 일 버전에만 들어가고 오늘 규칙은 그대로다 (R2)")
	void t11TurningOnAppliesFromTheNextStudyDay() {
		assertThat(putShowFineAmount(owner, true)).hasStatus(HttpStatus.OK);

		assertThat(versions()).containsExactly(new Version(SEASON_1, false), new Version(NEXT_DAY, true));
		JsonNode detail = detail(studyId);
		assertThat(detail.path("rule").path("showFineAmount").asBooleanOpt()).contains(false);
		assertThat(detail.path("upcomingRules").path(0).path("showFineAmount").asBooleanOpt()).contains(true);
	}

	@Test
	@DisplayName("S21: 켠 것은 규칙 변경으로 다른 멤버에게 알린다 (5.8 RULE_CHANGED)")
	void turningOnIsAnnouncedAsRuleChange() {
		assertThat(putShowFineAmount(owner, true)).hasStatus(HttpStatus.OK);

		List<NotificationRow> notices = new NotificationRows(jdbc).ofStudy(studyId, "RULE_CHANGED");
		assertThat(notices).extracting(NotificationRow::userId).containsExactly(member.id());
		assertThat(JSON.readTree(notices.getFirst().payload()).path("body").asString()).contains("11월 26일");
	}

	@Test
	@DisplayName("T19: 방장이 아닌 멤버가 켜면 403, 멤버가 아니면 404이고 규칙은 그대로다")
	void t19OnlyTheOwnerCanChangeIt() {
		TestUser outsider = newUser("s21-rule-outsider");

		assertThat(putShowFineAmount(member, true)).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(putShowFineAmount(outsider, true)).hasStatus(HttpStatus.NOT_FOUND);

		assertThat(versions()).containsExactly(new Version(SEASON_1, false));
	}

	@Test
	@DisplayName("S21: 규칙 전체를 보내야 하므로 이 항목이 빠지면 400이다 (사람이 정함 2026-12-22 \"필수로 두고 둘 다 고침\")")
	void missingItemIsRejected() {
		ObjectNode body = rules(true);
		body.remove("showFineAmount");

		assertThat(putJson(owner, "/api/studies/" + studyId + "/rules", JSON.writeValueAsString(body)))
			.hasStatus(HttpStatus.BAD_REQUEST);

		assertThat(versions()).hasSize(1);
	}

	@Test
	@DisplayName("S21: 초대 미리보기의 규칙 요약에도 보인다 (가입 전에 금액이 카드로 공유되는지 알 수 있게)")
	void invitationPreviewShowsIt() {
		String token = createInvitation(owner, studyId, null).get("token").asString();

		JsonNode rule = json(mvc.get().uri("/api/invitations/{token}", token).exchange()).path("rule");

		assertThat(rule.path("showFineAmount").asBooleanOpt()).contains(false);
	}

	private JsonNode detail(long study) {
		return json(get(owner, "/api/studies/" + study));
	}

	private MvcTestResult putShowFineAmount(TestUser user, boolean value) {
		return putJson(user, "/api/studies/" + studyId + "/rules", JSON.writeValueAsString(rules(value)));
	}

	/** 스터디를 만들 때의 기본 규칙 전체에 이 항목만 바꾼 요청. */
	private ObjectNode rules(boolean showFineAmount) {
		ObjectNode node = JSON.createObjectNode();
		node.put("basedOnRuleId", jdbc
			.sql("select id from studybot.study_rules where study_id = :studyId order by effective_from desc limit 1")
			.param("studyId", studyId)
			.query(Long.class)
			.single());
		node.put("dailyGoal", 1);
		node.put("dayBoundary", "00:00");
		node.put("graceMinutes", 30);
		node.set("restDays", JSON.createArrayNode());
		node.put("penaltyType", "NONE");
		node.put("fineAmount", 1000);
		node.put("exemptionsPerSeason", 4);
		node.put("reminderOffsetMinutes", 120);
		node.put("selfReportMode", "IMMEDIATE");
		node.put("seasonLengthDays", 28);
		node.put("showFineAmount", showFineAmount);
		return node;
	}

	private List<Version> versions() {
		return jdbc.sql("""
				select effective_from, show_fine_amount from studybot.study_rules
				where study_id = :studyId order by effective_from
				""")
			.param("studyId", studyId)
			.query((rs, rowNum) -> new Version(rs.getObject("effective_from", LocalDate.class),
					rs.getBoolean("show_fine_amount")))
			.list();
	}

	record Version(LocalDate effectiveFrom, boolean showFineAmount) {
	}

}
