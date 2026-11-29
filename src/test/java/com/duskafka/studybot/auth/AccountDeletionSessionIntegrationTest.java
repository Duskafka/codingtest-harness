package com.duskafka.studybot.auth;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * S15 계정 삭제와 세션 (결정 제안서 002 '탈퇴는 즉시 무효화', 결정 제안서 011). 실제 로그인 흐름으로 만든 DB 세션을 쓴다.
 * 같은 GitHub 계정으로 다시 가입하면 새 사용자로 시작한다 (S15 수용 기준).
 */
class AccountDeletionSessionIntegrationTest extends LoginTestSupport {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Test
	@DisplayName("S15: 계정을 삭제하면 그 사용자의 세션이 모두 지워지고(다른 기기 포함) 세션·CSRF 쿠키도 지운다")
	void deletionInvalidatesEverySession() {
		Login phone = login(5701L, "deletion-sessions", "https://avatars.example.com/u/5701");
		Login laptop = login(5701L, "deletion-sessions", "https://avatars.example.com/u/5701");
		String principalName = String.valueOf(userIdOf(5701L));
		assertThat(withSession(mvc.get().uri("/api/me"), laptop.session())).hasStatus(HttpStatus.OK);
		String csrf = csrfTokenFor(phone);

		MvcTestResult deletion = withSession(mvc.delete().uri("/api/me"), phone.session())
			.cookie(new Cookie(XSRF_COOKIE, csrf))
			.header(XSRF_HEADER, csrf)
			.exchange();

		assertThat(deletion).hasStatus(HttpStatus.OK);
		assertThat(setCookieHeader(deletion, SESSION_COOKIE)).hasValueSatisfying(
				header -> assertThat(attributesOf(header)).contains("Max-Age=0"));
		assertThat(setCookieHeader(deletion, XSRF_COOKIE)).hasValueSatisfying(
				header -> assertThat(attributesOf(header)).contains("Max-Age=0"));
		assertThat(jdbc.sql("select count(*) from studybot.spring_session where principal_name = :name")
			.param("name", principalName)
			.query(Long.class)
			.single()).isZero();
		assertThat(withSession(mvc.get().uri("/api/me"), phone.session())).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(withSession(mvc.get().uri("/api/me"), laptop.session())).as("다른 기기의 세션도 무효")
			.hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	@DisplayName("S15: 같은 GitHub 계정으로 다시 가입하면 새 사용자로 시작한다 (예전 스터디·이름이 이어지지 않음)")
	void signingUpAgainStartsAsNewUser() {
		Login first = login(5702L, "comeback", "https://avatars.example.com/u/5702");
		long oldUserId = userIdOf(5702L);
		String csrf = csrfTokenFor(first);
		long ownerId = jdbc.sql("""
				insert into studybot.users (github_id, github_login, created_at) values (5790, 'comeback-owner', now())
				returning id
				""").query(Long.class).single();
		long studyId = jdbc.sql("""
				insert into studybot.studies (name, mode, owner_id, timezone, status, created_at)
				values ('예전 스터디', 'GROUP', :owner, 'Asia/Seoul', 'ACTIVE', now()) returning id
				""").param("owner", ownerId).query(Long.class).single();
		jdbc.sql("""
				insert into studybot.memberships (study_id, user_id, role, joined_at, judged_from)
				values (:studyId, :userId, 'MEMBER', :joinedAt, date '2026-01-02')
				""")
			.param("studyId", studyId)
			.param("userId", oldUserId)
			.param("joinedAt", java.sql.Timestamp.from(clock.instant().minusSeconds(3600)))
			.update();
		assertThat(withSession(mvc.delete().uri("/api/me"), first.session()).cookie(new Cookie(XSRF_COOKIE, csrf))
			.header(XSRF_HEADER, csrf)).hasStatus(HttpStatus.OK);

		Login again = login(5702L, "comeback", "https://avatars.example.com/u/5702");

		long newUserId = userIdOf(5702L);
		assertThat(newUserId).isNotEqualTo(oldUserId);
		MvcTestResult me = withSession(mvc.get().uri("/api/me"), again.session()).exchange();
		assertThat(me).hasStatus(HttpStatus.OK);
		assertThat(json(me).get("id").asLong()).isEqualTo(newUserId);
		MvcTestResult studies = withSession(mvc.get().uri("/api/studies"), again.session()).exchange();
		assertThat(studies).hasStatus(HttpStatus.OK);
		assertThat(json(studies).toString()).doesNotContain("예전 스터디");
		assertThat(jdbc.sql("select github_login from studybot.users where id = :id")
			.param("id", oldUserId)
			.query(String.class)
			.single()).isEqualTo("탈퇴한 사용자");
	}

	private static JsonNode json(MvcTestResult result) {
		try {
			return JSON.readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
		}
		catch (java.io.UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
