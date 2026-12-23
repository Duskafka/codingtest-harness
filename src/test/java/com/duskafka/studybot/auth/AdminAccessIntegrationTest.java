package com.duskafka.studybot.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * S15 수용 기준 '일반 사용자가 {@code /admin/**}를 호출하면 403' (결정 제안서 012). 관리자는 테스트 설정의 GitHub ID 허용 목록에 있는
 * 사용자다 ({@link AdminUsers}). 엔드포인트마다 로그인하지 않으면 401, 일반 사용자는 403, 관리자는 그 엔드포인트의 답을 받는다.
 */
@IntegrationTest
class AdminAccessIntegrationTest {

	private static final long MISSING_ID = 999_999_999L;

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	private TestApi api;

	private long admin;

	private long user;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		admin = AdminUsers.adminUserId(jdbc);
		user = new StudyDayRows(jdbc).newUser("admin-access-user");
	}

	@Test
	@DisplayName("T19·S15: 수신함 다시 처리 — 로그인 안 함 401, 일반 사용자 403, 관리자는 처리기까지 감(없는 행 404)")
	void reprocessInbox() {
		String uri = "/admin/webhook-inbox/" + MISSING_ID + "/reprocess";
		assertThat(api.postJsonAnonymous(uri, "{}")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(api.postJson(user, uri, "{}")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(api.postJson(admin, uri, "{}")).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("T19·S15: 다시 판정 — 로그인 안 함 401, 일반 사용자 403, 관리자는 처리기까지 감(없는 스터디 404)")
	void rejudge() {
		String uri = "/admin/studies/" + MISSING_ID + "/days/2026-11-20/rejudge";
		assertThat(api.postJsonAnonymous(uri, "{}")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(api.postJson(user, uri, "{}")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(api.postJson(admin, uri, "{}")).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("T19·S15: 확인 대기 다시 분석 — 로그인 안 함 401, 일반 사용자 403, 관리자 200")
	void reanalyze() {
		String uri = "/admin/solves/reanalysis";
		String body = "{\"parserVersionBelow\": 1}";
		assertThat(api.postJsonAnonymous(uri, body)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(api.postJson(user, uri, body)).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(api.postJson(admin, uri, body)).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("T19·S15: 알림 발송 상태 조회 — 로그인 안 함 401, 일반 사용자 403, 관리자 200")
	void notifications() {
		String uri = "/admin/notifications";
		assertThat(api.getAnonymous(uri)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(api.get(user, uri)).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(api.get(admin, uri)).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("T19·S24: 운영 지표 — 로그인 안 함 401, 일반 사용자 403, 관리자 200")
	void metrics() {
		String uri = "/admin/metrics";
		assertThat(api.getAnonymous(uri)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(api.get(user, uri)).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(api.get(admin, uri)).hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("T19·S24: 실패한 알림 다시 보내기 — 로그인 안 함 401, 일반 사용자 403, 관리자는 처리기까지 감(없는 알림 404)")
	void retryNotification() {
		String uri = "/admin/notifications/" + MISSING_ID + "/retry";
		assertThat(api.postJsonAnonymous(uri, "{}")).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(api.postJson(user, uri, "{}")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(api.postJson(admin, uri, "{}")).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S15: 관리자 경로는 없는 경로라도 일반 사용자에게 403이다 (경로 단위로 막음)")
	void unknownAdminPathIsForbiddenForUsers() {
		assertThat(api.get(user, "/admin/unknown")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(api.getAnonymous("/admin/unknown")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	@DisplayName("S15: 관리자도 CSRF 토큰 없이 상태를 바꾸는 요청을 보내면 403이다")
	void adminStillNeedsCsrf() {
		long githubId = AdminUsers.ADMIN_GITHUB_ID;
		LoginUser principal = new LoginUser(admin, githubId);
		assertThat(mvc.post()
			.uri("/admin/solves/reanalysis")
			.contentType(org.springframework.http.MediaType.APPLICATION_JSON)
			.content("{\"parserVersionBelow\": 1}")
			.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
				.authentication(new org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken(
						principal, principal.getAuthorities(), "github"))))
			.hasStatus(HttpStatus.FORBIDDEN);
	}

}
