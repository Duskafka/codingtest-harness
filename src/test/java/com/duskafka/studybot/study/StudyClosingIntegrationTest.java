package com.duskafka.studybot.study;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 스터디 닫기 예약과 취소의 API (S23 만들 것 3·4, R14, 사람이 정함 2026-12-17 PR #100, 2026-12-23 S23 세션). 닫히는 날의 판정과 그 뒤는
 * {@code judgment.StudyClosingJudgmentIntegrationTest}가 본다.
 *
 * <p>스터디는 서울 2026-11-20 15:00에 만들고 1기는 다음 날 11-21부터 28일(~12-18)이다.
 */
class StudyClosingIntegrationTest extends StudyTestSupport {

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final LocalDate NOV_25 = LocalDate.of(2026, 11, 25);

	private static final LocalDate DEC_18 = LocalDate.of(2026, 12, 18);

	private static final LocalDate DEC_19 = LocalDate.of(2026, 12, 19);

	private static final LocalDate JAN_15 = LocalDate.of(2027, 1, 15);

	/** 서울 11-25 21:00. */
	private static final String DURING_NOV_25 = "2026-11-25T12:00:00Z";

	/** 서울 11-25 23:59:59. */
	private static final String LAST_SECOND_OF_NOV_25 = "2026-11-25T14:59:59Z";

	/** 서울 11-26 00:00. */
	private static final String NOV_26_STARTS = "2026-11-25T15:00:00Z";

	@BeforeEach
	void setUp() {
		setClock("2026-11-20T06:00:00Z");
	}

	@Test
	@DisplayName("S23: 닫기를 예약하면 오늘이 닫히는 날이고, 이번 기수는 그날 끝나며 다음 기수는 시작하지 않는 상태가 된다. 스터디는 아직 ACTIVE다")
	void ownerSchedulesClosing() {
		Study study = studyWithMember("close");
		setClock(DURING_NOV_25);

		MvcTestResult result = close(study.owner(), study.id());

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = json(result);
		assertThat(body.get("closingDay").asString()).isEqualTo("2026-11-25");
		assertThat(body.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(body.get("season").get("endDay").asString()).isEqualTo("2026-11-25");
		assertThat(seasons(study.id())).extracting(SeasonRow::seq, SeasonRow::startDay, SeasonRow::endDay)
			.containsExactly(tuple(1, NOV_21, NOV_25), tuple(2, DEC_19, JAN_15));
		assertThat(seasons(study.id()).getLast().status()).isEqualTo("CANCELLED");
		assertThat(closingDay(study.id())).isEqualTo(NOV_25);
	}

	@Test
	@DisplayName("S23: 닫기를 예약하지 않은 스터디의 closingDay는 null이다. 예약하면 상세와 내 스터디 목록에서 멤버도 본다")
	void closingDayIsVisibleToMembers() {
		Study study = studyWithMember("visible");
		assertThat(json(get(study.member(), "/api/studies/" + study.id())).get("closingDay").isNull()).isTrue();
		assertThat(myStudy(study.member(), study.id()).get("closingDay").isNull()).isTrue();
		setClock(DURING_NOV_25);

		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);

		assertThat(json(get(study.member(), "/api/studies/" + study.id())).get("closingDay").asString())
			.isEqualTo("2026-11-25");
		assertThat(myStudy(study.member(), study.id()).get("closingDay").asString()).isEqualTo("2026-11-25");
	}

	@Test
	@DisplayName("S23: 다시 눌러도 닫히는 날은 그대로다")
	void schedulingTwiceKeepsTheDay() {
		Study study = studyWithMember("twice");
		setClock(DURING_NOV_25);
		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		List<SeasonRow> first = seasons(study.id());
		setClock(LAST_SECOND_OF_NOV_25);

		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);

		assertThat(closingDay(study.id())).isEqualTo(NOV_25);
		assertThat(seasons(study.id())).isEqualTo(first);
	}

	@Test
	@DisplayName("S23: 닫히는 날이 끝나기 전에 취소하면 기수의 끝 날짜와 다음 기수가 예약 전으로 돌아온다 (사람이 정함 2026-12-23)")
	void cancelRestoresSeasons() {
		Study study = studyWithMember("cancel");
		setClock(DURING_NOV_25);
		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		setClock(LAST_SECOND_OF_NOV_25);

		MvcTestResult result = cancel(study.owner(), study.id());

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(json(result).get("closingDay").isNull()).isTrue();
		assertThat(json(result).get("season").get("endDay").asString()).isEqualTo("2026-12-18");
		assertThat(seasons(study.id())).extracting(SeasonRow::seq, SeasonRow::startDay, SeasonRow::endDay)
			.containsExactly(tuple(1, NOV_21, DEC_18), tuple(2, DEC_19, JAN_15));
		assertThat(seasons(study.id()).getLast().status()).isEqualTo("SCHEDULED");
		assertThat(closingDay(study.id())).isNull();
	}

	@Test
	@DisplayName("S23: 다음 기수부터 기수 길이를 바꾸기로 한 스터디도 예약을 취소하면 두 기수의 끝 날짜가 그대로 돌아온다")
	void cancelRestoresUpcomingSeasonLength() {
		Study study = studyWithMember("cancel-length");
		setClock(DURING_NOV_25);
		// 다음 기수 행을 만들어 두려고 한 번 예약했다 취소한다
		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		assertThat(cancel(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		changeSeasonLength(study, 14);
		List<SeasonRow> before = seasons(study.id());
		assertThat(before.getLast().endDay()).isEqualTo(LocalDate.of(2027, 1, 1));

		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		assertThat(json(get(study.owner(), "/api/studies/" + study.id())).get("upcomingRules")).as("적용되지 않을 변경은 보여 주지 않음")
			.isEmpty();
		assertThat(cancel(study.owner(), study.id())).hasStatus(HttpStatus.OK);

		assertThat(seasons(study.id())).isEqualTo(before);
		assertThat(json(get(study.owner(), "/api/studies/" + study.id())).get("upcomingRules")).hasSize(1);
	}

	@Test
	@DisplayName("S23: 예약하지 않았으면 취소는 아무것도 바꾸지 않고 성공한다")
	void cancelWithoutScheduleIsNoOp() {
		Study study = studyWithMember("cancel-none");
		List<SeasonRow> before = seasons(study.id());

		assertThat(cancel(study.owner(), study.id())).hasStatus(HttpStatus.OK);

		assertThat(seasons(study.id())).isEqualTo(before);
	}

	@Test
	@DisplayName("S23: 닫히는 날이 끝나면(판정 전이어도) 취소·다시 예약·내보내기·초대·규칙 변경은 409 STUDY_CLOSED다")
	void nothingChangesAfterTheClosingDayEnds() {
		Study study = studyWithMember("over");
		setClock(DURING_NOV_25);
		JsonNode rule = json(get(study.owner(), "/api/studies/" + study.id())).get("rule");
		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		setClock(NOV_26_STARTS);

		assertConflict(cancel(study.owner(), study.id()), "STUDY_CLOSED");
		assertConflict(close(study.owner(), study.id()), "STUDY_CLOSED");
		assertConflict(delete(study.owner(), "/api/studies/" + study.id() + "/members/" + study.member().id()),
				"STUDY_CLOSED");
		assertConflict(postJson(study.owner(), "/api/studies/" + study.id() + "/invitations", "{}"), "STUDY_CLOSED");
		assertConflict(putJson(study.owner(), "/api/studies/" + study.id() + "/rules", rules(rule, 28)), "STUDY_CLOSED");
		assertThat(closingDay(study.id())).isEqualTo(NOV_25);
		assertThat(activeMemberCount(study.id())).isEqualTo(2);
	}

	@Test
	@DisplayName("S23: 닫히는 날이 끝나면 판정 전이라 저장된 상태가 ACTIVE여도 상세의 status는 CLOSED다. 닫히는 날에는 ACTIVE다")
	void detailIsClosedOnceTheClosingDayEnds() {
		Study study = studyWithMember("over-detail");
		setClock(DURING_NOV_25);
		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		String path = "/api/studies/" + study.id();
		assertThat(json(get(study.member(), path)).get("status").asString()).isEqualTo("ACTIVE");

		setClock(NOV_26_STARTS);

		assertThat(json(get(study.member(), path)).get("status").asString()).isEqualTo("CLOSED");
		assertThat(json(patchJson(study.owner(), path, "{\"name\":\"새 이름\"}")).get("status").asString()).as("이름 바꾸기 응답")
			.isEqualTo("CLOSED");
		assertThat(jdbc.sql("select status from studybot.studies where id = :id")
			.param("id", study.id())
			.query(String.class)
			.single()).as("저장된 상태는 판정 배치가 바꾼다").isEqualTo("ACTIVE");
	}

	@Test
	@DisplayName("S23: 1기가 시작하기 전에 예약하면 1기도 시작하지 않는 상태가 되고, 취소하면 돌아온다")
	void closingBeforeTheFirstSeason() {
		Study study = studyWithMember("before-first");

		MvcTestResult result = close(study.owner(), study.id());

		assertThat(json(result).get("closingDay").asString()).isEqualTo("2026-11-20");
		assertThat(json(result).get("season").get("status").asString()).isEqualTo("CANCELLED");
		assertThat(seasons(study.id())).extracting(SeasonRow::seq, SeasonRow::endDay, SeasonRow::status)
			.containsExactly(tuple(1, DEC_18, "CANCELLED"));
		assertThat(cancel(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		assertThat(seasons(study.id())).extracting(SeasonRow::seq, SeasonRow::endDay, SeasonRow::status)
			.containsExactly(tuple(1, DEC_18, "SCHEDULED"));
	}

	@Test
	@DisplayName("S23: 기준 시각이 06:00이면 새벽 5시에 누른 닫기는 전날이 닫히는 날이다 (그 시각이 속한 스터디 일)")
	void closingDayFollowsTheDayBoundary() {
		TestUser owner = newUser("boundary-owner");
		long studyId = createStudyWithBody(owner,
				"{\"name\": \"새벽 스터디\", \"mode\": \"SOLO\", \"rule\": {\"dayBoundary\": \"06:00\"}}");
		// 서울 11-26 05:00
		setClock("2026-11-25T20:00:00Z");

		assertThat(close(owner, studyId)).hasStatus(HttpStatus.OK);

		assertThat(closingDay(studyId)).isEqualTo(NOV_25);
	}

	@Test
	@DisplayName("S23: 예약한 스터디는 초대 수락과 새 초대를 409 STUDY_CLOSING으로 거절하고, 이미 멤버면 수락은 성공이다 (사람이 정함 2026-12-23)")
	void closingStudyRefusesNewMembers() {
		Study study = studyWithMember("invite");
		JsonNode invitation = createInvitation(study.owner(), study.id(), 5);
		String token = invitation.get("token").asString();
		TestUser joiner = newUser("invite-joiner");
		setClock(DURING_NOV_25);
		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);

		assertConflict(accept(joiner, token), "STUDY_CLOSING");
		assertConflict(postJson(study.owner(), "/api/studies/" + study.id() + "/invitations", "{}"), "STUDY_CLOSING");
		assertThat(accept(study.member(), token)).hasStatus(HttpStatus.OK);
		assertThat(membershipsOf(study.id(), joiner)).isEmpty();
		assertThat(jdbc.sql("select used_count from studybot.invitations where id = :id")
			.param("id", invitation.get("id").asLong())
			.query(Integer.class)
			.single()).isZero();

		assertThat(cancel(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		assertThat(accept(joiner, token)).as("예약을 취소하면 다시 가입할 수 있다").hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S23: 닫히는 날이 끝난 스터디의 초대 수락은 판정 전이어도 410이다")
	void invitationIsGoneAfterTheClosingDay() {
		Study study = studyWithMember("invite-gone");
		String token = createInvitation(study.owner(), study.id(), 5).get("token").asString();
		setClock(DURING_NOV_25);
		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);
		setClock(NOV_26_STARTS);

		assertThat(accept(newUser("invite-gone-joiner"), token)).hasStatus(HttpStatus.GONE);
	}

	@Test
	@DisplayName("S23: 예약한 스터디의 규칙은 바꿀 수 없다 (409 STUDY_CLOSING)")
	void closingStudyKeepsRules() {
		Study study = studyWithMember("rules");
		setClock(DURING_NOV_25);
		JsonNode rule = json(get(study.owner(), "/api/studies/" + study.id())).get("rule");
		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);

		assertConflict(putJson(study.owner(), "/api/studies/" + study.id() + "/rules", rules(rule, 28)), "STUDY_CLOSING");
	}

	@Test
	@DisplayName("S23: 예약한 스터디에서도 닫히는 날까지는 멤버를 내보내고, 나가고, 방장을 넘길 수 있다")
	void membershipStillChangesUntilTheClosingDayEnds() {
		Study study = studyWithMember("still");
		TestUser other = newUser("still-other");
		TestUser third = newUser("still-third");
		join(study.owner(), study.id(), other);
		join(study.owner(), study.id(), third);
		setClock(DURING_NOV_25);
		assertThat(close(study.owner(), study.id())).hasStatus(HttpStatus.OK);

		assertThat(delete(study.owner(), "/api/studies/" + study.id() + "/members/" + other.id()))
			.hasStatus(HttpStatus.NO_CONTENT);
		assertThat(delete(third, "/api/studies/" + study.id() + "/members/me")).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(patchJson(study.owner(), "/api/studies/" + study.id(),
				"{\"ownerUserId\": " + study.member().id() + "}"))
			.hasStatus(HttpStatus.OK);
		assertThat(cancel(study.member(), study.id())).as("새 방장이 예약을 취소한다").hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S23 (R15): 혼자 쓰기 스터디도 닫을 수 있다")
	void soloStudyCanBeClosed() {
		TestUser owner = newUser("solo-close");
		long studyId = createStudy(owner, "SOLO");
		setClock(DURING_NOV_25);

		assertThat(close(owner, studyId)).hasStatus(HttpStatus.OK);

		assertThat(closingDay(studyId)).isEqualTo(NOV_25);
	}

	@Test
	@DisplayName("S23 (4.5): 방장이 아닌 멤버의 닫기와 취소는 403, 멤버가 아니면 404다")
	void onlyTheOwnerCloses() {
		Study study = studyWithMember("role");
		TestUser stranger = newUser("role-stranger");
		setClock(DURING_NOV_25);

		assertThat(close(study.member(), study.id())).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(cancel(study.member(), study.id())).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(close(stranger, study.id())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(cancel(stranger, study.id())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(close(stranger, 999_999_999L)).hasStatus(HttpStatus.NOT_FOUND);

		assertThat(closingDay(study.id())).isNull();
	}

	@Test
	@DisplayName("T19: 다른 스터디의 방장은 이 스터디를 닫거나 예약을 취소할 수 없다 (404)")
	void t19CannotCloseOtherStudies() {
		Study mine = studyWithMember("t19-close-mine");
		Study theirs = studyWithMember("t19-close-theirs");
		setClock(DURING_NOV_25);

		assertThat(close(mine.owner(), theirs.id())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(closingDay(theirs.id())).isNull();
		assertThat(close(theirs.owner(), theirs.id())).hasStatus(HttpStatus.OK);
		assertThat(cancel(mine.owner(), theirs.id())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(closingDay(theirs.id())).isEqualTo(NOV_25);
	}

	private Study studyWithMember(String prefix) {
		TestUser owner = newUser(prefix + "-owner");
		TestUser member = newUser(prefix + "-member");
		long studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		return new Study(studyId, owner, member);
	}

	private MvcTestResult close(TestUser actor, long studyId) {
		return postJson(actor, "/api/studies/" + studyId + "/closing", "{}");
	}

	private MvcTestResult cancel(TestUser actor, long studyId) {
		return delete(actor, "/api/studies/" + studyId + "/closing");
	}

	private JsonNode myStudy(TestUser user, long studyId) {
		return json(get(user, "/api/studies")).get("content")
			.valueStream()
			.filter(row -> row.get("id").asLong() == studyId)
			.findFirst()
			.orElseThrow();
	}

	private void changeSeasonLength(Study study, int days) {
		JsonNode rule = json(get(study.owner(), "/api/studies/" + study.id())).get("rule");
		assertThat(putJson(study.owner(), "/api/studies/" + study.id() + "/rules", rules(rule, days)))
			.hasStatus(HttpStatus.OK);
	}

	/** 지금 규칙에서 기수 길이만 정한 규칙 변경 본문. */
	private static String rules(JsonNode rule, int seasonLength) {
		return """
				{"basedOnRuleId": %d, "dailyGoal": %d, "dayBoundary": "%s", "graceMinutes": %d, "restDays": [],
				 "penaltyType": "%s", "fineAmount": %d, "exemptionsPerSeason": %d, "reminderOffsetMinutes": %d,
				 "selfReportMode": "%s", "seasonLengthDays": %d, "showFineAmount": %s}
				""".formatted(rule.get("id").asLong(), rule.get("dailyGoal").asInt(), rule.get("dayBoundary").asString(),
				rule.get("graceMinutes").asInt(), rule.get("penaltyType").asString(), rule.get("fineAmount").asInt(),
				rule.get("exemptionsPerSeason").asInt(), rule.get("reminderOffsetMinutes").asInt(),
				rule.get("selfReportMode").asString(), seasonLength, rule.get("showFineAmount").asBoolean());
	}

	private @Nullable LocalDate closingDay(long studyId) {
		return jdbc.sql("select closing_day from studybot.studies where id = :id")
			.param("id", studyId)
			.query((rs, rowNum) -> rs.getObject("closing_day", LocalDate.class))
			.list()
			.getFirst();
	}

	private List<SeasonRow> seasons(long studyId) {
		return jdbc.sql("select seq, start_day, end_day, status from studybot.seasons where study_id = :id order by seq")
			.param("id", studyId)
			.query((rs, rowNum) -> new SeasonRow(rs.getInt("seq"), rs.getObject("start_day", LocalDate.class),
					rs.getObject("end_day", LocalDate.class), rs.getString("status")))
			.list();
	}

	private static void assertConflict(MvcTestResult result, String code) {
		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(json(result).path("code").asString("(없음)")).isEqualTo(code);
	}

	private record Study(long id, TestUser owner, TestUser member) {
	}

	private record SeasonRow(int seq, LocalDate startDay, LocalDate endDay, String status) {
	}

}
