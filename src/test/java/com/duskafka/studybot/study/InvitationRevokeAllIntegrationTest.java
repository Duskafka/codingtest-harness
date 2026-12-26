package com.duskafka.studybot.study;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 초대 모두 끄기 {@code DELETE /api/studies/{id}/invitations}와 방장이 바뀔 때의 초대 (S05 후속, 5.1, R14, 사람이 정함 2026-12-26).
 * 권한은 {@code PermissionTableIntegrationTest}가, 위임과 겹친 초대 만들기는 {@code StudyClosingConcurrencyIntegrationTest}가 본다.
 */
class InvitationRevokeAllIntegrationTest extends StudyTestSupport {

	private static final String NOON = "2026-11-20T03:00:00Z";

	@BeforeEach
	void setUp() {
		setClock(NOON);
	}

	@Test
	@DisplayName("T20: 방장이 초대를 모두 끄면 전에 만든 링크는 모두 미리보기와 수락이 거절되고, 그 뒤에 만든 링크는 쓸 수 있다")
	void ownerTurnsOffEveryLink() {
		TestUser owner = newUser("revoke-all-owner");
		TestUser joiner = newUser("revoke-all-joiner");
		long studyId = createStudy(owner, "GROUP");
		String first = token(owner, studyId);
		String second = token(owner, studyId);

		assertThat(delete(owner, "/api/studies/" + studyId + "/invitations")).hasStatus(HttpStatus.NO_CONTENT);

		assertTurnedOff(joiner, first);
		assertTurnedOff(joiner, second);
		assertThat(membershipsOf(studyId, joiner)).isEmpty();
		String later = token(owner, studyId);
		assertThat(accept(joiner, later)).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("T20: 초대를 모두 꺼도 다른 스터디의 링크는 그대로이고, 이미 철회한 초대는 처음 철회한 시각을 지킨다. 끌 것이 없어도 성공이다")
	void onlyThisStudyAndOnlyOnce() {
		TestUser owner = newUser("revoke-scope-owner");
		long studyId = createStudy(owner, "GROUP");
		long otherStudyId = createStudy(owner, "GROUP");
		long revokedEarlier = createInvitation(owner, studyId, null).get("id").asLong();
		String other = token(owner, otherStudyId);
		assertThat(delete(owner, "/api/studies/" + studyId + "/invitations/" + revokedEarlier))
			.hasStatus(HttpStatus.NO_CONTENT);

		setClock("2026-11-20T04:00:00Z");
		assertThat(delete(owner, "/api/studies/" + studyId + "/invitations")).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(delete(owner, "/api/studies/" + studyId + "/invitations")).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(jdbc.sql("select revoked_at from studybot.invitations where id = :id")
			.param("id", revokedEarlier)
			.query((rs, rowNum) -> rs.getTimestamp(1).toInstant())
			.single()).isEqualTo(Instant.parse(NOON));
		assertThat(accept(newUser("revoke-scope-joiner"), other)).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("T20 (R14): 방장을 넘기면 옛 방장이 만든 링크는 모두 꺼지고, 새 방장이 만든 링크는 쓸 수 있다. 다른 스터디의 링크는 그대로다")
	void delegationTurnsOffEveryLink() {
		TestUser owner = newUser("revoke-delegate-owner");
		TestUser member = newUser("revoke-delegate-member");
		TestUser joiner = newUser("revoke-delegate-joiner");
		long studyId = createStudy(owner, "GROUP");
		long otherStudyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		String old = token(owner, studyId);
		String other = token(owner, otherStudyId);

		assertThat(patchJson(owner, "/api/studies/" + studyId, "{\"ownerUserId\": " + member.id() + "}"))
			.hasStatus(HttpStatus.OK);

		assertTurnedOff(joiner, old);
		assertThat(membershipsOf(studyId, joiner)).isEmpty();
		assertThat(accept(joiner, token(member, studyId))).hasStatus(HttpStatus.OK);
		assertThat(accept(joiner, other)).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("T20 (R14): 방장이 바뀌지 않으면(이름만 변경, 나에게 위임, 거절된 위임) 링크는 그대로다")
	void linksStayWhenTheOwnerStays() {
		TestUser owner = newUser("revoke-keep-owner");
		long studyId = createStudy(owner, "GROUP");
		String link = token(owner, studyId);
		String study = "/api/studies/" + studyId;

		assertThat(patchJson(owner, study, "{\"name\": \"새 이름\"}")).hasStatus(HttpStatus.OK);
		assertThat(patchJson(owner, study, "{\"ownerUserId\": " + owner.id() + "}")).hasStatus(HttpStatus.OK);
		assertThat(patchJson(owner, study, "{\"ownerUserId\": " + newUser("revoke-keep-stranger").id() + "}"))
			.hasStatus(HttpStatus.BAD_REQUEST);

		assertThat(accept(newUser("revoke-keep-joiner"), link)).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S05 후속: 닫기를 예약한 스터디에서도 초대를 모두 끌 수 있고, 예약을 취소해도 꺼진 채로 남는다")
	void canTurnOffWhileClosingIsScheduled() {
		TestUser owner = newUser("revoke-closing-owner");
		long studyId = createStudy(owner, "GROUP");
		String link = token(owner, studyId);
		assertThat(postJson(owner, "/api/studies/" + studyId + "/closing", "")).hasStatus(HttpStatus.OK);

		assertThat(delete(owner, "/api/studies/" + studyId + "/invitations")).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(delete(owner, "/api/studies/" + studyId + "/closing")).hasStatus(HttpStatus.OK);

		assertTurnedOff(newUser("revoke-closing-joiner"), link);
	}

	private String token(TestUser owner, long studyId) {
		return createInvitation(owner, studyId, null).get("token").asString();
	}

	private void assertTurnedOff(TestUser joiner, String token) {
		MvcTestResult preview = mvc.get().uri("/api/invitations/{token}", token).exchange();
		assertThat(preview).as("미리보기").hasStatus(HttpStatus.GONE).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(accept(joiner, token)).as("수락").hasStatus(HttpStatus.GONE);
	}

}
