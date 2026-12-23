package com.duskafka.studybot.study;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * S24 수용 기준 '초대 미리보기를 열면 그 링크의 횟수만 늘고 사람별 기록은 생기지 않는다' (product 2.5, 사람이 정함 2026-12-17 PR #100,
 * 2026-12-23 "링크·날짜별, 로그인 전만").
 */
class InvitationOpenIntegrationTest extends StudyTestSupport {

	/** 2026-11-20 15:00 KST. */
	private static final String AFTERNOON = "2026-11-20T06:00:00Z";

	private TestUser owner;

	private long studyId;

	@BeforeEach
	void setUp() {
		setClock(AFTERNOON);
		owner = newUser("invite-open-owner");
		studyId = createStudy(owner, "GROUP");
	}

	@Test
	@DisplayName("S24: 로그인하지 않고 미리보기를 열면 그 링크의 그날(서울) 횟수만 늘어난다. 누가 열었는지는 남기지 않는다")
	void countsAnonymousPreviewsPerLinkAndDay() {
		var invitation = createInvitation(owner, studyId, null);
		long other = createInvitation(owner, studyId, null).get("id").asLong();
		String token = invitation.get("token").asString();
		long id = invitation.get("id").asLong();

		preview(token, HttpStatus.OK);
		preview(token, HttpStatus.OK);
		setClock("2026-11-20T15:00:00Z");
		preview(token, HttpStatus.OK);

		assertThat(opens(id)).containsExactly(Map.entry(LocalDate.of(2026, 11, 20), 2L),
				Map.entry(LocalDate.of(2026, 11, 21), 1L));
		assertThat(opens(other)).isEmpty();
		assertThat(jdbc.sql("""
				select column_name from information_schema.columns
				where table_schema = 'studybot' and table_name = 'invitation_opens'
				""").query(String.class).list()).containsExactlyInAnyOrder("invitation_id", "day", "opens");
	}

	@Test
	@DisplayName("S24: 로그인한 사람의 미리보기는 세지 않는다 (로그인 뒤 돌아와 다시 부르는 것과 방장의 확인)")
	void ignoresLoggedInPreviews() {
		var invitation = createInvitation(owner, studyId, null);

		assertThat(get(owner, "/api/invitations/" + invitation.get("token").asString())).hasStatus(HttpStatus.OK);

		assertThat(opens(invitation.get("id").asLong())).isEmpty();
	}

	@Test
	@DisplayName("S24: 없는·만료된·철회한 초대를 연 것은 세지 않는다")
	void ignoresUnusableInvitations() {
		var expired = createInvitation(owner, studyId, null);
		var revoked = createInvitation(owner, studyId, null);
		assertThat(delete(owner, "/api/studies/" + studyId + "/invitations/" + revoked.get("id").asLong()))
			.hasStatus(HttpStatus.NO_CONTENT);

		preview(revoked.get("token").asString(), HttpStatus.GONE);
		preview("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", HttpStatus.NOT_FOUND);
		clock.advance(Duration.ofDays(7));
		preview(expired.get("token").asString(), HttpStatus.GONE);

		assertThat(opens(expired.get("id").asLong())).isEmpty();
		assertThat(opens(revoked.get("id").asLong())).isEmpty();
	}

	@Test
	@DisplayName("S24: 횟수를 남기지 못해도 미리보기는 그대로 보여 준다")
	void previewWorksWhenCountingFails() {
		String token = createInvitation(owner, studyId, null).get("token").asString();
		jdbc.sql("alter table studybot.invitation_opens rename to invitation_opens_away").update();
		try {
			preview(token, HttpStatus.OK);
		}
		finally {
			jdbc.sql("alter table studybot.invitation_opens_away rename to invitation_opens").update();
		}
	}

	private void preview(String token, HttpStatus status) {
		assertThat(mvc.get().uri("/api/invitations/{token}", token).exchange()).hasStatus(status);
	}

	private List<Map.Entry<LocalDate, Long>> opens(long invitationId) {
		return jdbc.sql("select day, opens from studybot.invitation_opens where invitation_id = :id order by day")
			.param("id", invitationId)
			.query((rs, rowNum) -> Map.entry(rs.getObject("day", LocalDate.class), rs.getLong("opens")))
			.list();
	}

}
