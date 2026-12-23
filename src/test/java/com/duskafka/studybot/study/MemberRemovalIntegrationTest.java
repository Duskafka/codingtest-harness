package com.duskafka.studybot.study;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 멤버 내보내기의 권한·재가입 (S23 만들 것 1·2, R14, api.md 4.5, T19). 판정·배정은 {@code judgment.MemberRemovalJudgmentIntegrationTest},
 * 알림은 {@code notification.StudyClosingNotificationIntegrationTest}가 본다.
 */
class MemberRemovalIntegrationTest extends StudyTestSupport {

	private static final Instant REMOVED_AT = Instant.parse("2026-11-22T12:00:00Z");

	@BeforeEach
	void setUp() {
		setClock("2026-11-20T06:00:00Z");
	}

	@Test
	@DisplayName("S23: 방장이 멤버를 내보내면 left_at과 내보냈다는 표시가 남고, 그 사람은 스터디를 볼 수 없다")
	void ownerRemovesMember() {
		Study study = studyWithMember("remove");
		clock.setInstant(REMOVED_AT);

		assertThat(remove(study.owner(), study.id(), study.member())).hasStatus(HttpStatus.NO_CONTENT);

		Map<String, Object> row = membershipsOf(study.id(), study.member()).getFirst();
		assertThat(((java.sql.Timestamp) row.get("left_at")).toInstant()).isEqualTo(REMOVED_AT);
		assertThat(row.get("removed")).isEqualTo(true);
		assertThat(activeMemberCount(study.id())).isEqualTo(1);
		assertThat(get(study.member(), "/api/studies/" + study.id())).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S23: 스스로 탈퇴한 멤버십에는 내보냈다는 표시가 없다")
	void leavingIsNotRemoval() {
		Study study = studyWithMember("leave");

		assertThat(delete(study.member(), "/api/studies/" + study.id() + "/members/me")).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(membershipsOf(study.id(), study.member()).getFirst().get("removed")).isEqualTo(false);
	}

	@Test
	@DisplayName("S23: 내보낸 멤버는 오늘 현황 members[]에서 active가 거짓이다")
	void removedMemberIsInactiveInToday() {
		Study study = studyWithMember("inactive");
		assertThat(remove(study.owner(), study.id(), study.member())).hasStatus(HttpStatus.NO_CONTENT);

		JsonNode members = json(get(study.owner(), "/api/studies/" + study.id() + "/today")).get("members");

		assertThat(members.valueStream()
			.filter(row -> row.get("userId").asLong() == study.member().id())
			.map(row -> row.get("active").asBoolean())).containsExactly(false);
		assertThat(members.valueStream()
			.filter(row -> row.get("userId").asLong() == study.owner().id())
			.map(row -> row.get("active").asBoolean())).containsExactly(true);
	}

	@Test
	@DisplayName("S23: 내보낸 멤버가 같은 스터디의 초대를 수락하면 409이고 초대의 사용 횟수를 쓰지 않는다")
	void removedMemberCannotRejoin() {
		Study study = studyWithMember("rejoin");
		assertThat(remove(study.owner(), study.id(), study.member())).hasStatus(HttpStatus.NO_CONTENT);
		JsonNode invitation = createInvitation(study.owner(), study.id(), 5);

		MvcTestResult result = accept(study.member(), invitation.get("token").asString());

		assertConflict(result, "REMOVED_FROM_STUDY");
		assertThat(membershipsOf(study.id(), study.member())).hasSize(1);
		assertThat(jdbc.sql("select used_count from studybot.invitations where id = :id")
			.param("id", invitation.get("id").asLong())
			.query(Integer.class)
			.single()).isZero();
	}

	@Test
	@DisplayName("S23: 스스로 탈퇴한 멤버는 다시 가입할 수 있고, 다시 가입한 뒤 내보내면 그때부터 가입할 수 없다")
	void memberWhoLeftCanRejoinUntilRemoved() {
		Study study = studyWithMember("left-then-removed");
		assertThat(delete(study.member(), "/api/studies/" + study.id() + "/members/me")).hasStatus(HttpStatus.NO_CONTENT);
		String token = createInvitation(study.owner(), study.id(), 5).get("token").asString();

		assertThat(accept(study.member(), token)).hasStatus(HttpStatus.OK);
		assertThat(remove(study.owner(), study.id(), study.member())).hasStatus(HttpStatus.NO_CONTENT);

		assertConflict(accept(study.member(), token), "REMOVED_FROM_STUDY");
	}

	@Test
	@DisplayName("S23: 한 스터디에서 내보내도 다른 스터디에는 가입할 수 있다")
	void removalIsPerStudy() {
		Study study = studyWithMember("per-study");
		Study other = studyWithMember("per-study-other");
		assertThat(remove(study.owner(), study.id(), study.member())).hasStatus(HttpStatus.NO_CONTENT);

		join(other.owner(), other.id(), study.member());

		assertThat(get(study.member(), "/api/studies/" + other.id())).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S23 (R14): 방장 자신은 내보낼 수 없다 (409). 혼자 쓰기 스터디도 같다")
	void ownerCannotRemoveSelf() {
		Study study = studyWithMember("self");
		TestUser soloOwner = newUser("solo-self");
		long solo = createStudy(soloOwner, "SOLO");

		assertConflict(remove(study.owner(), study.id(), study.owner()), "OWNER_CANNOT_BE_REMOVED");
		assertConflict(remove(soloOwner, solo, soloOwner), "OWNER_CANNOT_BE_REMOVED");

		assertThat(membershipsOf(study.id(), study.owner()).getFirst().get("left_at")).isNull();
	}

	@Test
	@DisplayName("S23 (4.5): 방장이 아닌 멤버의 내보내기는 403이다. 방장도, 자신도, 다른 멤버도 내보낼 수 없다")
	void memberCannotRemove() {
		Study study = studyWithMember("forbidden");
		TestUser other = newUser("forbidden-other");
		join(study.owner(), study.id(), other);

		assertThat(remove(study.member(), study.id(), study.owner())).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(remove(study.member(), study.id(), study.member())).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(remove(study.member(), study.id(), other)).hasStatus(HttpStatus.FORBIDDEN);

		assertThat(activeMemberCount(study.id())).isEqualTo(3);
	}

	@Test
	@DisplayName("S23: 멤버가 아닌 사람, 이미 나간 사람, 없는 사용자를 내보내면 404다")
	void targetMustBeActiveMember() {
		Study study = studyWithMember("target");
		assertThat(remove(study.owner(), study.id(), study.member())).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(remove(study.owner(), study.id(), study.member())).as("이미 내보냄").hasStatus(HttpStatus.NOT_FOUND);
		assertThat(remove(study.owner(), study.id(), newUser("target-stranger"))).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(delete(study.owner(), "/api/studies/" + study.id() + "/members/999999999"))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("T19: 다른 스터디의 방장은 이 스터디의 멤버를 내보낼 수 없고(404), 자기 스터디 경로로 다른 스터디의 멤버를 내보낼 수도 없다(404)")
	void t19CannotRemoveAcrossStudies() {
		Study mine = studyWithMember("t19-mine");
		Study theirs = studyWithMember("t19-theirs");

		assertThat(remove(mine.owner(), theirs.id(), theirs.member())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(remove(mine.owner(), mine.id(), theirs.member())).hasStatus(HttpStatus.NOT_FOUND);

		assertThat(activeMemberCount(theirs.id())).isEqualTo(2);
		assertThat(activeMemberCount(mine.id())).isEqualTo(2);
	}

	private Study studyWithMember(String prefix) {
		TestUser owner = newUser(prefix + "-owner");
		TestUser member = newUser(prefix + "-member");
		long studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		return new Study(studyId, owner, member);
	}

	private MvcTestResult remove(TestUser actor, long studyId, TestUser target) {
		return delete(actor, "/api/studies/" + studyId + "/members/" + target.id());
	}

	private static void assertConflict(MvcTestResult result, String code) {
		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(json(result).path("code").asString("(없음)")).isEqualTo(code);
	}

	private record Study(long id, TestUser owner, TestUser member) {
	}

}
