package com.duskafka.studybot.study;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 이어가기 응답 API와 그 응답이 다른 멤버십 변경과 겹칠 때 (S27 만들 것 2·3, R13 '이어가기 확인', R14, 사람이 정함 2026-12-23 PR #136, 2026-12-24
 * S27 세션). 그만한 멤버의 판정 경계는 {@code judgment.SeasonStopJudgmentIntegrationTest}가 본다.
 *
 * <p>스터디는 서울 2026-11-20 15:00에 만들고 1기는 11-21부터 28일(~12-18)이다. 질문은 끝나기 7일 전인 12-11의 마감 전 알림 시각(22:00)에
 * 열리고, 12-18이 끝나는 12-19 00:00에 닫힌다.
 */
class SeasonContinuationIntegrationTest extends StudyTestSupport {

	private static final LocalDate DEC_18 = LocalDate.of(2026, 12, 18);

	/** 서울 12-11 21:59:59. */
	private static final String JUST_BEFORE_ASKING = "2026-12-11T12:59:59Z";

	/** 서울 12-11 22:00. */
	private static final String ASKED = "2026-12-11T13:00:00Z";

	/** 서울 12-15 21:00. */
	private static final String DURING_ASKING = "2026-12-15T12:00:00Z";

	/** 서울 12-18 23:59:59. */
	private static final String LAST_SECOND = "2026-12-18T14:59:59Z";

	/** 서울 12-19 00:00. 다음 기수 첫날이 시작하는 순간이다. */
	private static final String NEXT_SEASON_STARTS = "2026-12-18T15:00:00Z";

	@BeforeEach
	void setUp() {
		setClock("2026-11-20T06:00:00Z");
	}

	@Test
	@DisplayName("S27: 질문이 열리기 전의 응답은 409이고, 열린 뒤에는 마지막 날이 끝날 때까지 몇 번이든 바꿀 수 있으며, 끝난 뒤의 응답은 409다")
	void answersFromTheQuestionUntilTheLastDayEnds() {
		Study study = studyWithMember("window");
		setClock(JUST_BEFORE_ASKING);
		assertConflict(answer(study.member(), study.id(), 1, "STOP"), "CONTINUATION_NOT_OPEN");
		setClock(ASKED);

		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);
		assertThat(answerOf(study, 1)).isEqualTo("STOP");
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "CONTINUE")).hasStatus(HttpStatus.OK);
		assertThat(answerOf(study, 1)).isEqualTo("CONTINUE");
		assertNotStopping(study);
		setClock(LAST_SECOND);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);

		assertThat(answerOf(study, 1)).as("마지막 값이 쓰인다").isEqualTo("STOP");
		assertStopping(study);
		setClock(NEXT_SEASON_STARTS);
		TestUser other = newUser("window-other");
		insertActiveMember(study.id(), other);
		assertConflict(answer(other, study.id(), 1, "CONTINUE"), "CONTINUATION_CLOSED");
		assertThat(answer(study.member(), study.id(), 1, "CONTINUE")).as("그만한 멤버는 이미 탈퇴했다")
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(answerOf(study, 1)).isEqualTo("STOP");
	}

	@Test
	@DisplayName("S27: 스터디 상세의 continuation은 질문이 열린 멤버에게만 있고, 답하지 않았으면 answer가 null이며, 답하면 그 값이다")
	void detailTellsTheOpenQuestion() {
		Study study = studyWithMember("detail");
		setClock(JUST_BEFORE_ASKING);
		assertThat(continuation(study.member(), study)).isNull();
		setClock(ASKED);

		JsonNode open = continuation(study.member(), study);

		assertThat(open).isNotNull();
		assertThat(open.get("seasonSeq").asInt()).isEqualTo(1);
		assertThat(open.get("lastDay").asString()).isEqualTo("2026-12-18");
		assertThat(Instant.parse(open.get("closesAt").asString())).isEqualTo(Instant.parse(NEXT_SEASON_STARTS));
		assertThat(open.get("answer").isNull()).isTrue();
		assertThat(continuation(study.owner(), study)).as("방장에게는 묻지 않는다").isNull();

		JsonNode answered = json(answer(study.member(), study.id(), 1, "STOP"));

		assertThat(answered.get("continuation").get("answer").asString()).as("응답은 바뀐 스터디 상세다").isEqualTo("STOP");
		assertThat(continuation(study.member(), study).get("answer").asString()).isEqualTo("STOP");
		setClock(NEXT_SEASON_STARTS);
		assertThat(continuation(study.owner(), study)).isNull();
	}

	@Test
	@DisplayName("S27: 그만하기로 한 멤버는 마지막 날이 끝날 때까지 멤버이고, 다음 기수 첫날이 시작하는 순간 배치가 돌지 않아도 멤버가 아니다")
	void stoppedMemberLeavesWhenTheLastDayEnds() {
		Study study = studyWithMember("boundary");
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);
		setClock(LAST_SECOND);

		assertThat(json(get(study.member(), path(study))).get("memberCount").asInt()).isEqualTo(2);
		assertThat(myStudyIds(study.member())).contains(study.id());
		setClock(NEXT_SEASON_STARTS);

		assertThat(get(study.member(), path(study))).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(myStudyIds(study.member())).doesNotContain(study.id());
		assertThat(json(get(study.owner(), path(study))).get("memberCount").asInt()).isEqualTo(1);
		assertThat(membershipsOf(study.id(), study.member())).as("탈퇴해도 행은 남는다").hasSize(1);
	}

	@Test
	@DisplayName("S27: 답하지 않은 멤버와 이어가기로 답한 멤버는 다음 기수에도 멤버다")
	void silenceMeansContinuing() {
		Study study = studyWithMember("silent");
		TestUser yes = newUser("silent-yes");
		join(study.owner(), study.id(), yes);
		setClock(DURING_ASKING);
		assertThat(answer(yes, study.id(), 1, "CONTINUE")).hasStatus(HttpStatus.OK);
		setClock(NEXT_SEASON_STARTS);

		assertThat(get(study.member(), path(study))).hasStatus(HttpStatus.OK);
		assertThat(get(yes, path(study))).hasStatus(HttpStatus.OK);
		assertThat(answerOf(study, 1)).as("답하지 않으면 행이 없다").isNull();
	}

	@Test
	@DisplayName("S27: 방장의 응답은 409 OWNER_ALWAYS_CONTINUES다. 혼자 쓰기 스터디도 같다")
	void ownersAreNotAsked() {
		Study study = studyWithMember("owner");
		TestUser solo = newUser("solo");
		long soloStudy = createStudy(solo, "SOLO");
		setClock(DURING_ASKING);

		assertConflict(answer(study.owner(), study.id(), 1, "STOP"), "OWNER_ALWAYS_CONTINUES");
		assertConflict(answer(solo, soloStudy, 1, "CONTINUE"), "OWNER_ALWAYS_CONTINUES");

		assertThat(json(get(solo, "/api/studies/" + soloStudy)).get("continuation").isNull()).isTrue();
		assertThat(membershipsOf(study.id(), study.owner()).getFirst().get("left_at")).isNull();
	}

	@Test
	@DisplayName("S27: 7일짜리 기수는 끝나기 7일 전이 기수 전이라 첫날의 알림 시각에 질문이 열린다")
	void shortSeasonsAskOnTheFirstDay() {
		TestUser owner = newUser("short-owner");
		TestUser member = newUser("short-member");
		long studyId = createStudyWithBody(owner,
				"{\"name\": \"짧은 기수\", \"mode\": \"GROUP\", \"rule\": {\"seasonLengthDays\": 7}}");
		join(owner, studyId, member);
		// 1기는 11-21~11-27이다. 서울 11-21 21:59:59
		setClock("2026-11-21T12:59:59Z");
		assertConflict(answer(member, studyId, 1, "STOP"), "CONTINUATION_NOT_OPEN");
		setClock("2026-11-21T13:00:00Z");

		MvcTestResult result = answer(member, studyId, 1, "STOP");

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(json(result).get("continuation").get("lastDay").asString()).isEqualTo("2026-11-27");
		// 서울 11-28 00:00
		setClock("2026-11-27T15:00:00Z");
		assertThat(get(member, "/api/studies/" + studyId)).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S27: 1기가 시작하기 전이나 아직 오지 않은 기수의 응답은 409이고, 잘못된 값은 400이며 아무것도 남지 않는다")
	void refusesAnswersForOtherSeasons() {
		Study study = studyWithMember("other-season");
		assertConflict(answer(study.member(), study.id(), 1, "STOP"), "CONTINUATION_NOT_OPEN");
		setClock(DURING_ASKING);

		assertConflict(answer(study.member(), study.id(), 2, "STOP"), "CONTINUATION_NOT_OPEN");
		assertThat(answer(study.member(), study.id(), 0, "STOP")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(answer(study.member(), study.id(), 1, "MAYBE")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(postJson(study.member(), path(study) + "/seasons/next/confirm", "{\"seasonSeq\": 1}"))
			.hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(postJson(study.member(), path(study) + "/seasons/next/confirm", "{\"answer\": \"STOP\"}"))
			.hasStatus(HttpStatus.BAD_REQUEST);

		assertThat(answerOf(study, 1)).isNull();
		assertNotStopping(study);
	}

	@Test
	@DisplayName("S27: 그만하기로 한 멤버에게는 방장을 넘길 수 없다(409 MEMBER_STOPPING). 이어가기로 바꾸면 넘길 수 있다 (사람이 정함 2026-12-24)")
	void delegationToAStoppingMemberIsRefused() {
		Study study = studyWithMember("delegate");
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);

		assertConflict(delegate(study.owner(), study), "MEMBER_STOPPING");

		assertThat(json(get(study.owner(), path(study))).get("ownerUserId").asLong()).isEqualTo(study.owner().id());
		assertStopping(study);
		assertThat(answer(study.member(), study.id(), 1, "CONTINUE")).hasStatus(HttpStatus.OK);
		assertThat(delegate(study.owner(), study)).hasStatus(HttpStatus.OK);
		assertThat(continuation(study.member(), study)).as("새 방장에게는 묻지 않는다").isNull();
		assertThat(continuation(study.owner(), study)).as("옛 방장은 이제 멤버라 답할 수 있다").isNotNull();
		assertThat(answer(study.owner(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);
		setClock(NEXT_SEASON_STARTS);
		assertThat(get(study.owner(), path(study))).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(get(study.member(), path(study))).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S27: 그만하기로 한 멤버가 그 전에 스스로 나가거나 내보내지면 그 시각에 탈퇴한 것이다")
	void leavingEarlierWins() {
		Study study = studyWithMember("early");
		TestUser removed = newUser("early-removed");
		join(study.owner(), study.id(), removed);
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);
		assertThat(answer(removed, study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);

		assertThat(delete(study.member(), path(study) + "/members/me")).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(delete(study.owner(), path(study) + "/members/" + removed.id())).hasStatus(HttpStatus.NO_CONTENT);

		for (TestUser gone : List.of(study.member(), removed)) {
			Map<String, Object> row = membershipsOf(study.id(), gone).getFirst();
			assertThat(((Timestamp) row.get("left_at")).toInstant()).isEqualTo(Instant.parse(DURING_ASKING));
			assertThat(row.get("last_day")).isNull();
			assertThat(get(gone, path(study))).hasStatus(HttpStatus.NOT_FOUND);
		}
	}

	@Test
	@DisplayName("S27: 그만하기로 한 멤버가 계정을 삭제하면 그 시각에 탈퇴한 것이다. 응답은 사용자를 가리키지 않아 익명으로 남는다 (5.16)")
	void accountDeletionWins() {
		Study study = studyWithMember("deleted");
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);

		assertThat(delete(study.member(), "/api/me")).hasStatus(HttpStatus.OK);

		Map<String, Object> row = membershipsOf(study.id(), study.member()).getFirst();
		assertThat(((Timestamp) row.get("left_at")).toInstant()).isEqualTo(Instant.parse(DURING_ASKING));
		assertThat(row.get("last_day")).isNull();
		assertThat(answerOf(study, 1)).isEqualTo("STOP");
	}

	@Test
	@DisplayName("S27: 그만하기로 한 멤버만 남은 방장은 마지막 날이 끝나야 계정을 삭제할 수 있다. 그 전에는 다른 멤버가 있어 409다")
	void ownerDeletionCountsStoppingMembersUntilTheyLeave() {
		Study study = studyWithMember("owner-deletion");
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);

		assertConflict(delete(study.owner(), "/api/me"), "OWNS_STUDY");
		setClock(NEXT_SEASON_STARTS);

		assertThat(delete(study.owner(), "/api/me")).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S27: 그만하기로 한 뒤 방장이 닫기를 예약하면 다음 기수가 없어져 멤버로 남고, 예약을 취소하면 다시 그만한 것이 된다")
	void closingSuspendsTheStop() {
		Study study = studyWithMember("closing");
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);

		assertThat(postJson(study.owner(), path(study) + "/closing", "{}")).hasStatus(HttpStatus.OK);

		assertNotStopping(study);
		assertThat(continuation(study.member(), study)).as("다음 기수가 없으면 묻지 않는다").isNull();
		assertConflict(answer(study.member(), study.id(), 1, "CONTINUE"), "STUDY_CLOSING");
		assertThat(delete(study.owner(), path(study) + "/closing")).hasStatus(HttpStatus.OK);
		assertStopping(study);
		assertThat(continuation(study.member(), study).get("answer").asString()).isEqualTo("STOP");
	}

	@Test
	@DisplayName("S27: 닫기를 예약해 그대로 닫힌 스터디의 멤버는 그만하기로 했어도 닫힌 뒤 계속 조회하고, 응답은 409 STUDY_CLOSED다")
	void closedStudyKeepsItsMembers() {
		Study study = studyWithMember("closed");
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);
		assertThat(postJson(study.owner(), path(study) + "/closing", "{}")).hasStatus(HttpStatus.OK);
		setClock(NEXT_SEASON_STARTS);

		assertThat(json(get(study.member(), path(study))).get("status").asString()).isEqualTo("CLOSED");
		assertConflict(answer(study.member(), study.id(), 1, "CONTINUE"), "STUDY_CLOSED");
	}

	@Test
	@DisplayName("S27: 닫기를 예약한 동안 나갔거나 방장이 된 멤버는 예약을 취소해도 그만한 것으로 되살아나지 않는다")
	void cancellingRestoresOnlyMembersWhoCanStop() {
		Study study = studyWithMember("closing-changed");
		TestUser left = newUser("closing-changed-left");
		join(study.owner(), study.id(), left);
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);
		assertThat(answer(left, study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);
		assertThat(postJson(study.owner(), path(study) + "/closing", "{}")).hasStatus(HttpStatus.OK);
		assertThat(delete(left, path(study) + "/members/me")).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(delegate(study.owner(), study)).as("예약한 동안에는 그만하는 멤버가 없다").hasStatus(HttpStatus.OK);

		assertThat(delete(study.member(), path(study) + "/closing")).hasStatus(HttpStatus.OK);

		assertNotStopping(study);
		Map<String, Object> row = membershipsOf(study.id(), left).getFirst();
		assertThat(((Timestamp) row.get("left_at")).toInstant()).isEqualTo(Instant.parse(DURING_ASKING));
		assertThat(row.get("last_day")).isNull();
	}

	@Test
	@DisplayName("S27: 그만해 탈퇴한 멤버는 초대로 다시 가입할 수 있고, 새 멤버십은 다음 스터디 일부터 판정한다")
	void stoppedMemberMayJoinAgain() {
		Study study = studyWithMember("again");
		setClock(DURING_ASKING);
		String token = createInvitation(study.owner(), study.id(), 5).get("token").asString();
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);
		assertThat(accept(study.member(), token)).as("마지막 날까지는 아직 멤버라 그대로 성공").hasStatus(HttpStatus.OK);
		assertThat(membershipsOf(study.id(), study.member())).hasSize(1);
		setClock(NEXT_SEASON_STARTS);

		MvcTestResult joined = accept(study.member(), token);

		assertThat(joined).hasStatus(HttpStatus.OK);
		assertThat(json(joined).get("judgedFrom").asString()).isEqualTo("2026-12-20");
		assertThat(membershipsOf(study.id(), study.member())).hasSize(2);
		assertThat(get(study.member(), path(study))).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S27: 응답한 뒤 규칙을 바꿔도(기준 시각·기수 길이는 다음 기수부터, R2) 마지막 날이 끝나는 순간은 그대로다")
	void ruleChangesDoNotMoveTheLastDay() {
		Study study = studyWithMember("rules");
		setClock(DURING_ASKING);
		assertThat(answer(study.member(), study.id(), 1, "STOP")).hasStatus(HttpStatus.OK);
		JsonNode rule = json(get(study.owner(), path(study))).get("rule");

		MvcTestResult changed = putJson(study.owner(), path(study) + "/rules", """
				{"basedOnRuleId": %d, "dailyGoal": %d, "dayBoundary": "05:00", "graceMinutes": 60, "restDays": [],
				 "penaltyType": "%s", "fineAmount": %d, "exemptionsPerSeason": %d, "reminderOffsetMinutes": 300,
				 "selfReportMode": "%s", "seasonLengthDays": 14, "showFineAmount": %s}
				""".formatted(rule.get("id").asLong(), rule.get("dailyGoal").asInt(), rule.get("penaltyType").asString(),
				rule.get("fineAmount").asInt(), rule.get("exemptionsPerSeason").asInt(),
				rule.get("selfReportMode").asString(), rule.get("showFineAmount").asBoolean()));

		assertThat(changed).hasStatus(HttpStatus.OK);
		assertThat(Instant.parse(continuation(study.member(), study).get("closesAt").asString()))
			.isEqualTo(Instant.parse(NEXT_SEASON_STARTS));
		assertStopping(study);
		setClock(LAST_SECOND);
		assertThat(get(study.member(), path(study))).hasStatus(HttpStatus.OK);
		setClock(NEXT_SEASON_STARTS);
		assertThat(get(study.member(), path(study))).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("T19: 다른 스터디의 이어가기 응답은 404이고 아무것도 바뀌지 않는다")
	void t19AnswerForOtherStudyIsNotFound() {
		Study mine = studyWithMember("t19-mine");
		Study theirs = studyWithMember("t19-theirs");
		setClock(DURING_ASKING);

		assertThat(answer(mine.member(), theirs.id(), 1, "STOP")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(answer(mine.owner(), theirs.id(), 1, "STOP")).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(answer(mine.member(), 999_999_999L, 1, "STOP")).hasStatus(HttpStatus.NOT_FOUND);

		assertThat(answerOf(theirs, 1)).isNull();
		assertNotStopping(theirs);
		assertNotStopping(mine);
	}

	private Study studyWithMember(String prefix) {
		TestUser owner = newUser("s27-" + prefix + "-owner");
		TestUser member = newUser("s27-" + prefix + "-member");
		long studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		return new Study(studyId, owner, member);
	}

	private MvcTestResult answer(TestUser user, long studyId, int seasonSeq, String answer) {
		return postJson(user, "/api/studies/" + studyId + "/seasons/next/confirm",
				"{\"seasonSeq\": " + seasonSeq + ", \"answer\": \"" + answer + "\"}");
	}

	private MvcTestResult delegate(TestUser owner, Study study) {
		return patchJson(owner, path(study), "{\"ownerUserId\": " + study.member().id() + "}");
	}

	private static String path(Study study) {
		return "/api/studies/" + study.id();
	}

	private @Nullable JsonNode continuation(TestUser user, Study study) {
		MvcTestResult result = get(user, path(study));
		assertThat(result).as("스터디 상세").hasStatus(HttpStatus.OK);
		JsonNode continuation = json(result).get("continuation");
		assertThat(continuation).as("continuation 속성은 늘 있다").isNotNull();
		return continuation.isNull() ? null : continuation;
	}

	/** 남긴 응답. 답하지 않았으면 {@code null}. */
	private @Nullable String answerOf(Study study, int seasonSeq) {
		return jdbc.sql("""
				select a.answer from studybot.season_answers a
				join studybot.seasons s on s.id = a.season_id
				join studybot.memberships m on m.id = a.membership_id
				where s.study_id = :studyId and s.seq = :seq and m.user_id = :userId
				""")
			.param("studyId", study.id())
			.param("seq", seasonSeq)
			.param("userId", study.member().id())
			.query(String.class)
			.optional()
			.orElse(null);
	}

	private void assertStopping(Study study) {
		Map<String, Object> row = membershipsOf(study.id(), study.member()).getLast();
		assertThat(((Timestamp) row.get("left_at")).toInstant()).isEqualTo(Instant.parse(NEXT_SEASON_STARTS));
		assertThat(((Date) row.get("last_day")).toLocalDate()).isEqualTo(DEC_18);
	}

	private void assertNotStopping(Study study) {
		Map<String, Object> row = membershipsOf(study.id(), study.member()).getLast();
		assertThat(row.get("left_at")).isNull();
		assertThat(row.get("last_day")).isNull();
	}

	private List<Long> myStudyIds(TestUser user) {
		return json(get(user, "/api/studies")).get("content").valueStream().map(item -> item.get("id").asLong()).toList();
	}

	private static void assertConflict(MvcTestResult result, String code) {
		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(json(result).path("code").asString("(없음)")).isEqualTo(code);
	}

	private record Study(long id, TestUser owner, TestUser member) {
	}

}
