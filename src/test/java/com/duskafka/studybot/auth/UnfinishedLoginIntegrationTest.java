package com.duskafka.studybot.auth;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 로그인을 마치기 전의 세션 (S04 후속, api.md 4.5, security.md 9.8, infra.md 9.6).
 * 세션은 DB에 있으니, 끝나지 않은 로그인의 세션에는 비밀값을 담지 않고 오래 두지도 않는다.
 */
class UnfinishedLoginIntegrationTest extends LoginTestSupport {

	private static final String LOGIN_ERROR_URL = "/?login_error";

	private static final String CODE = "s04-unfinished-login-code";

	private static final int PRE_LOGIN_SECONDS = (int) Duration.ofMinutes(30).toSeconds();

	@Value("${spring.security.oauth2.client.registration.github.client-secret}")
	private String clientSecret;

	@Autowired
	private SessionRepository<? extends Session> sessionRepository;

	@Test
	@DisplayName("S04 후속: GitHub에서 로그인을 취소하면 로그인 오류 안내로 보내고, 그 세션에는 아무것도 남기지 않는다")
	void cancelledLoginLeavesNothingInItsSession() {
		Started started = start();
		assertThat(attributesOfSession(started.session())).as("시작할 때는 state와 PKCE 값을 기억한다").isEqualTo(1);

		MvcTestResult callback = cancel(started);

		assertThat(callback).hasStatus(HttpStatus.FOUND).hasRedirectedUrl(LOGIN_ERROR_URL);
		assertThat(attributesOfSession(started.session())).isZero();
		assertThat(maxInactiveSecondsOf(started.session())).as("실패해도 세션은 짧게 둔다").isEqualTo(PRE_LOGIN_SECONDS);
	}

	@Test
	@DisplayName("S04 후속: 로그인이 어디에서 실패해도 GitHub App의 client secret과 인가 코드를 세션에 남기지 않는다")
	void failedLoginDoesNotStoreSecretsInSession() {
		cancel(start());
		stubTokenEndpointFailure();
		MvcTestResult tokenFailure = callback(start());
		GithubOAuthStub.stubUserEndpointFailure();
		MvcTestResult userFailure = callback(start());

		assertThat(tokenFailure).hasStatus(HttpStatus.FOUND).hasRedirectedUrl(LOGIN_ERROR_URL);
		assertThat(userFailure).hasStatus(HttpStatus.FOUND).hasRedirectedUrl(LOGIN_ERROR_URL);
		assertThat(sessionAttributesContaining(this.clientSecret)).isZero();
		assertThat(sessionAttributesContaining(CODE)).isZero();
	}

	@Test
	@DisplayName("S04 후속: GitHub이 코드를 받아 주지 않으면(만료됐거나 이미 쓴 코드) 서버 오류가 아니라 로그인 오류 안내로 보낸다")
	void refusedCodeRedirectsToLoginError() {
		Started started = start();
		stubTokenEndpointRefusal();

		MvcTestResult result = callback(started);

		assertThat(result).hasStatus(HttpStatus.FOUND).hasRedirectedUrl(LOGIN_ERROR_URL);
		assertThat(attributesOfSession(started.session())).isZero();
	}

	@Test
	@DisplayName("S04 후속: 로그인을 시작하지 않은 브라우저의 콜백은 세션을 만들지 않는다")
	void callbackWithoutSessionCreatesNoSession() {
		MvcTestResult callback = mvc.get().uri(CALLBACK_PATH + "?code={code}&state={state}", CODE, "unknown").exchange();

		assertThat(callback).hasStatus(HttpStatus.FOUND).hasRedirectedUrl(LOGIN_ERROR_URL);
		assertThat(setCookieHeader(callback, SESSION_COOKIE)).isEmpty();
	}

	@Test
	@DisplayName("S04 후속: state가 다른 콜백은 거절하고, 그 브라우저에서 하고 있던 로그인은 이어서 마칠 수 있다")
	void mismatchedStateIsRejectedAndKeepsTheLoginInProgress() {
		GithubOAuthStub.stubSuccessfulLogin(4901L, "octo-two-tabs", "https://avatars.example.com/u/4901");
		Started started = start();

		MvcTestResult mismatched = callback(new Started(started.session(), started.state() + "x"));

		assertThat(mismatched).hasStatus(HttpStatus.FOUND).hasRedirectedUrl(LOGIN_ERROR_URL);
		assertThat(withSession(mvc.get().uri("/api/me"), started.session())).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(callback(started)).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/");
	}

	@Test
	@DisplayName("S04 후속: 로그인한 사람이 다시 로그인하다 실패해도 로그인은 그대로이고, 세션은 여전히 30일이다")
	void failedReloginKeepsTheLoggedInSession() {
		Login login = login(4902L, "octo-relogin", "https://avatars.example.com/u/4902");

		MvcTestResult callback = cancel(start(login.session()));

		assertThat(callback).hasStatus(HttpStatus.FOUND).hasRedirectedUrl(LOGIN_ERROR_URL);
		assertThat(withSession(mvc.get().uri("/api/me"), login.session())).hasStatus(HttpStatus.OK);
		assertThat(maxInactiveSecondsOf(login.session())).isEqualTo((int) THIRTY_DAYS_SECONDS);
	}

	@Test
	@DisplayName("S04 후속: 로그인을 마치기 전의 세션은 30분만 두고, 로그인하면 30일이 된다")
	void sessionIsShortUntilLoginFinishes() {
		GithubOAuthStub.stubSuccessfulLogin(4903L, "octo-short", "https://avatars.example.com/u/4903");
		Started started = start();
		assertThat(maxInactiveSecondsOf(started.session())).isEqualTo(PRE_LOGIN_SECONDS);

		MvcTestResult callback = callback(started);

		assertThat(maxInactiveSecondsOf(cookieValue(callback, SESSION_COOKIE).orElseThrow()))
			.isEqualTo((int) THIRTY_DAYS_SECONDS);
	}

	/**
	 * 세션이 이미 있는 브라우저(예: 로그인을 취소하고 돌아온 뒤)에서 로그인 버튼을 두 번 누르면, 두 요청이 같은 세션을 읽은 뒤 저마다 인가 요청을 처음
	 * 넣는다. 스레드로 겹치면 결과가 그때그때 달라서, 저장소에서 같은 세션을 두 번 읽고 차례로 저장해 같은 순서를 만든다.
	 */
	@Test
	@DisplayName("S04 후속: 같은 세션의 두 요청이 같은 속성을 함께 처음 넣어도 오류가 나지 않고 나중 값이 남는다")
	void overlappingRequestsCanStoreTheSameAttribute() {
		assertThat(storeTwice(this.sessionRepository)).isEqualTo("second");
	}

	/**
	 * 요청은 저마다 세션을 읽고 끝날 때 저장한다. 로그인하기 전에 읽은 요청이 로그인보다 늦게 저장하는 순서를 만든다.
	 */
	@Test
	@DisplayName("S04 후속: 로그인과 겹친 요청이 나중에 저장돼도 로그인은 그대로이고, 로그인하기 전의 세션 ID로는 들어갈 수 없다")
	void overlappingRequestDoesNotUndoLogin() {
		GithubOAuthStub.stubSuccessfulLogin(4904L, "octo-overlap", "https://avatars.example.com/u/4904");
		Started started = start();
		Runnable overlapping = readNowSaveLater(this.sessionRepository, sessionId(started.session()));
		String loggedIn = cookieValue(callback(started), SESSION_COOKIE).orElseThrow();

		overlapping.run();

		assertThat(me(loggedIn)).hasStatus(HttpStatus.OK);
		assertThat(me(started.session())).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	/**
	 * 브라우저는 마지막에 받은 쿠키를 쓴다. 로그인하기 전에 시작한 요청의 응답이 로그인보다 늦게 와도 새 세션의 쿠키를 덮지 않아야 한다.
	 */
	@Test
	@DisplayName("S04 후속: 로그인을 마치기 전의 세션으로 온 요청에는 세션 쿠키를 다시 내려 주지 않는다")
	void unfinishedSessionCookieIsNotSentAgain() {
		Started started = start();

		assertThat(setCookieHeader(me(started.session()), SESSION_COOKIE)).isEmpty();
		assertThat(setCookieHeader(cancel(started), SESSION_COOKIE)).isEmpty();
	}

	@Test
	@DisplayName("S04 후속: 다시 로그인해도 세션에 두었던 값(GitHub App 설치의 state)은 새 세션으로 옮겨진다")
	void reloginKeepsSessionAttributes() {
		Login login = login(4905L, "octo-installing", "https://avatars.example.com/u/4905");
		assertThat(withSession(mvc.get().uri("/api/github/install-url"), login.session())).hasStatus(HttpStatus.OK);
		List<String> before = attributeNamesOf(login.session());

		String renewed = cookieValue(callback(start(login.session())), SESSION_COOKIE).orElseThrow();

		assertThat(renewed).isNotEqualTo(login.session());
		assertThat(before).hasSize(2);
		assertThat(attributeNamesOf(renewed)).containsExactlyInAnyOrderElementsOf(before);
	}

	private static <S extends Session> Runnable readNowSaveLater(SessionRepository<S> repository, String sessionId) {
		S session = repository.findById(sessionId);
		session.setLastAccessedTime(session.getLastAccessedTime().plusSeconds(1));
		return () -> repository.save(session);
	}

	private static <S extends Session> @Nullable String storeTwice(SessionRepository<S> repository) {
		S created = repository.createSession();
		repository.save(created);
		S first = repository.findById(created.getId());
		S second = repository.findById(created.getId());
		first.setAttribute("request", "first");
		second.setAttribute("request", "second");
		repository.save(first);
		repository.save(second);
		return repository.findById(created.getId()).getAttribute("request");
	}

	private Started start() {
		return started(startAuthorization());
	}

	/** 이미 로그인한 브라우저에서 로그인을 다시 시작한다. 세션은 그대로 쓴다. */
	private Started start(String session) {
		MvcTestResult authorization = withSession(mvc.get().uri(AUTHORIZATION_PATH), session).exchange();
		assertThat(authorization).hasStatus(HttpStatus.FOUND);
		assertThat(cookieValue(authorization, SESSION_COOKIE)).contains(session);
		return started(authorization);
	}

	private static Started started(MvcTestResult authorization) {
		String location = authorization.getResponse().getHeader("Location");
		assertThat(location).isNotNull();
		return new Started(cookieValue(authorization, SESSION_COOKIE).orElseThrow(), queryParams(location).get("state"));
	}

	private MvcTestResult me(String session) {
		return withSession(mvc.get().uri("/api/me"), session).exchange();
	}

	private MvcTestResult callback(Started started) {
		return withSession(mvc.get().uri(CALLBACK_PATH + "?code={code}&state={state}", CODE, started.state()),
				started.session())
			.exchange();
	}

	/** GitHub의 인증 화면에서 취소하면 code 대신 error가 온다 (RFC 6749 4.1.2.1). */
	private MvcTestResult cancel(Started started) {
		return withSession(mvc.get().uri(CALLBACK_PATH + "?error=access_denied&state={state}", started.state()),
				started.session())
			.exchange();
	}

	private static void stubTokenEndpointFailure() {
		GithubOAuthStub.server().resetAll();
		GithubOAuthStub.server()
			.stubFor(post(urlPathEqualTo(GithubOAuthStub.TOKEN_PATH)).willReturn(aResponse().withStatus(500)));
	}

	/**
	 * GitHub 문서의 오류 본문이다 (Troubleshooting OAuth app access token request errors). 문서에 상태 코드는 없어서 200으로 두었다.
	 */
	private static void stubTokenEndpointRefusal() {
		GithubOAuthStub.server().resetAll();
		GithubOAuthStub.server()
			.stubFor(post(urlPathEqualTo(GithubOAuthStub.TOKEN_PATH)).willReturn(okJson("""
					{"error": "bad_verification_code", "error_description": "The code passed is incorrect or expired."}
					""")));
	}

	private long attributesOfSession(String cookie) {
		return jdbc
			.sql("select count(a.attribute_name) from studybot.spring_session s "
					+ "left join studybot.spring_session_attributes a on a.session_primary_id = s.primary_id "
					+ "where s.session_id = :id group by s.primary_id")
			.param("id", sessionId(cookie))
			.query(Long.class)
			.single();
	}

	private List<String> attributeNamesOf(String cookie) {
		return jdbc
			.sql("select a.attribute_name from studybot.spring_session s "
					+ "join studybot.spring_session_attributes a on a.session_primary_id = s.primary_id "
					+ "where s.session_id = :id")
			.param("id", sessionId(cookie))
			.query(String.class)
			.list();
	}

	private int maxInactiveSecondsOf(String cookie) {
		return jdbc.sql("select max_inactive_interval from studybot.spring_session where session_id = :id")
			.param("id", sessionId(cookie))
			.query(Integer.class)
			.single();
	}

	/** 세션 속성(직렬화된 bytea) 안에 이 글자의 바이트가 들어 있는 행 수. */
	private long sessionAttributesContaining(String text) {
		return jdbc
			.sql("select count(*) from studybot.spring_session_attributes "
					+ "where position(convert_to(:text, 'UTF8') in attribute_bytes) > 0")
			.param("text", text)
			.query(Long.class)
			.single();
	}

	/** 세션 쿠키의 값은 세션 ID를 Base64로 적은 것이다 (Spring Session의 DefaultCookieSerializer). */
	private static String sessionId(String cookie) {
		return new String(Base64.getDecoder().decode(cookie), StandardCharsets.UTF_8);
	}

	private record Started(String session, String state) {
	}

}
