package com.duskafka.studybot.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * S15 후속: 요청마다 탈퇴 확인 (CodeRabbit PR #39 리뷰 1, 사람이 정함 2026-11-29 "요청마다 탈퇴 확인"). 로그인 저장과 계정 삭제가 거의
 * 동시에 일어나면, 삭제가 세션을 지운 뒤에 로그인 요청이 예전 사용자 ID로 세션을 저장할 수 있다. 그런 세션이 남아도 탈퇴한 사용자로는
 * 아무것도 하지 못하게, 인증된 요청마다 사용자가 탈퇴했는지 본다.
 *
 * <p>늦게 저장된 세션은 실제 로그인으로 세션을 만든 뒤 사용자 행을 SQL로 익명화해 흉내 낸다 (삭제가 세션을 지운 다음 상태).
 */
class DeletedUserSessionIntegrationTest extends LoginTestSupport {

	@Test
	@DisplayName("S15 후속: 탈퇴한 사용자의 세션으로 보호된 API를 부르면 401이고, 그 세션을 지운다")
	void sessionOfDeletedUserIsRejectedAndRemoved() {
		Login login = login(5801L, "late-session", "https://avatars.example.com/u/5801");
		long userId = userIdOf(5801L);
		anonymize(userId);

		var me = withSession(mvc.get().uri("/api/me"), login.session()).exchange();
		assertThat(me).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(setCookieHeader(me, SESSION_COOKIE)).as("세션 쿠키도 지운다")
			.hasValueSatisfying(header -> assertThat(attributesOf(header)).contains("Max-Age=0"));
		assertThat(jdbc.sql("select count(*) from studybot.spring_session where principal_name = :name")
			.param("name", Long.toString(userId))
			.query(Long.class)
			.single()).as("탈퇴한 사용자의 세션 행").isZero();
	}

	@Test
	@DisplayName("S15 후속: 탈퇴한 사용자의 세션이어도 공개 경로는 로그인하지 않은 것처럼 열린다")
	void publicPathsStayOpen() {
		Login login = login(5802L, "late-session-public", "https://avatars.example.com/u/5802");
		anonymize(userIdOf(5802L));

		assertThat(withSession(mvc.get().uri("/actuator/health"), login.session())).hasStatus(HttpStatus.OK);
		assertThat(withSession(mvc.get().uri("/api/push/vapid-public-key"), login.session())).hasStatus(HttpStatus.OK);
		assertThat(withSession(mvc.get().uri("/api/invitations/{token}", "s15-no-such-token"), login.session()))
			.as("초대 미리보기는 공개라 401이 아니라 없는 초대(404)")
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S15 후속: 탈퇴하지 않은 사용자의 세션은 그대로 쓴다")
	void sessionOfActiveUserStillWorks() {
		Login login = login(5803L, "active-session", "https://avatars.example.com/u/5803");

		assertThat(withSession(mvc.get().uri("/api/me"), login.session())).hasStatus(HttpStatus.OK);
		assertThat(withSession(mvc.get().uri("/api/me"), login.session())).hasStatus(HttpStatus.OK);
	}

	/** 계정 삭제가 남기는 사용자 행 모양 (5.16 익명화). */
	private void anonymize(long userId) {
		jdbc.sql("""
				update studybot.users set github_id = null, github_login = '탈퇴한 사용자', avatar_url = null, deleted_at = :now
				where id = :id
				""").param("now", Timestamp.from(clock.instant())).param("id", userId).update();
	}

}
