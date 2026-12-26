package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * 해석할 수 없는 요청이 서버 오류(500)가 되지 않고 예외 로그를 남기지 않는다 (S04 후속, api.md 4.4, security.md 9.7). 로그인하지 않고 닿는
 * 경로에서 찾은 모양을 모았다. 읽지 않는 값이 깨진 둘은 원래 응답이고, 나머지는 4xx다.
 *
 * <p>MockMvc는 요청을 해석하지 않아서 깨진 쿼리나 경계가 없는 multipart를 그대로 받아 준다. 그래서 내장 Tomcat을 띄우고 소켓으로 보낸다.
 */
@IntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class MalformedRequestServerTest {

	private static final String SESSION_COOKIE = "__Host-Http-SESSION";

	@LocalServerPort
	private int port;

	@ParameterizedTest(name = "{0} → {1}")
	@MethodSource("requests")
	@DisplayName("S04 후속: 해석할 수 없는 요청이 서버 오류(500)가 되지 않고 예외 로그를 남기지 않는다")
	void malformedRequestIsNotAServerError(String name, int status, String request, CapturedOutput output)
			throws IOException {
		assertThat(statusOf(request)).isEqualTo(status);
		assertThat(output.getAll()).doesNotContain(" ERROR ").doesNotContain("\tat ");
	}

	@Test
	@DisplayName("S05 후속: 초대 주소에 쓸 수 없는 글자가 있어도 앱 로그에 토큰을 남기지 않는다")
	void unparsableInvitationAddressDoesNotLogToken(CapturedOutput output) throws IOException {
		String token = "S05-fake-invitation-token-must-not-be-logged";

		assertThat(statusOf(get("/api/invitations/" + token + "|", ""))).isEqualTo(400);

		assertThat(output.getAll()).doesNotContain(token);
	}

	static Arguments[] requests() {
		String unknownSession = UUID.randomUUID().toString();
		return new Arguments[] {
				// 세션 쿠키: 우리가 만든 세션 ID가 아니면 세션이 없는 요청이다.
				Arguments.of("모르는 세션 ID", 401, get("/api/me", sessionCookie(unknownSession))),
				Arguments.of("세션 쿠키의 NUL 문자", 401, get("/api/me", sessionCookie("\0"))),
				Arguments.of("세션 ID 뒤의 NUL 문자", 401, get("/api/me", sessionCookie(unknownSession + "\0"))),
				Arguments.of("세션 ID가 아닌 긴 글자", 401, get("/api/me", sessionCookie("a".repeat(4000)))),
				Arguments.of("공개 경로와 NUL 세션 쿠키", 200, get("/actuator/health", sessionCookie("\0"))),
				// 로그인을 시작하는 주소는 하나이고 쿼리를 읽지 않는다.
				Arguments.of("등록하지 않은 로그인 제공자", 404, get("/oauth2/authorization/unknown", "")),
				Arguments.of("로그인을 시작하는 주소의 깨진 쿼리", 302, get("/oauth2/authorization/github?a=%zz", "")),
				Arguments.of("로그인 콜백의 깨진 쿼리", 400, get("/login/oauth2/code/github?code=%zz&state=1", "")),
				// 파일이나 폼을 받는 API가 없으니 이런 본문도 풀지 않는다. PUT·PATCH·DELETE의 403은 CSRF 토큰이 없어서다.
				Arguments.of("경계가 없는 multipart 웹훅", 401, post("/webhooks/github", "multipart/form-data")),
				Arguments.of("경계가 있는 multipart 웹훅", 401, post("/webhooks/github", "multipart/form-data; boundary=b")),
				Arguments.of("PUT의 깨진 폼 본문", 403, form("PUT", "/api/me", "a=%zz")),
				Arguments.of("PATCH의 깨진 폼 본문", 403, form("PATCH", "/api/me", "a=%zz")),
				Arguments.of("DELETE의 깨진 폼 본문", 403, form("DELETE", "/api/me", "a=%zz")),
				// 컨트롤러와 헬스체크가 읽다가 알게 되는 것은 400이다.
				Arguments.of("헬스체크의 깨진 쿼리", 400, get("/actuator/health?a=%zz", "")),
				Arguments.of("헬스체크의 너무 많은 파라미터", 400, get("/actuator/health?" + "a=1&".repeat(1001), "")),
				Arguments.of("헬스체크의 깨진 Accept", 400, get("/actuator/health", "Accept: ,,,\r\n")),
				Arguments.of("GitHub 웹훅 헤더의 제어 문자", 400, webhook("/webhooks/github", "X-Hub-Signature-256")),
				Arguments.of("디스코드 웹훅 헤더의 제어 문자", 400, webhook("/webhooks/discord", "X-Signature-Ed25519")),
				Arguments.of("카카오 웹훅 헤더의 제어 문자", 400, webhook("/webhooks/kakao-share", "Authorization")) };
	}

	private int statusOf(String request) throws IOException {
		try (Socket socket = new Socket("localhost", this.port)) {
			socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
			String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			assertThat(response).startsWith("HTTP/1.1 ");
			return Integer.parseInt(response.substring(9, 12));
		}
	}

	private static String get(String target, String headers) {
		return "GET " + target + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n" + headers + "\r\n";
	}

	private static String post(String target, String contentType) {
		return withBody("POST", target, "Content-Type: " + contentType, "--b\r\nnot a part");
	}

	private static String form(String method, String target, String body) {
		return withBody(method, target, "Content-Type: application/x-www-form-urlencoded", body);
	}

	/** 이 헤더에 제어 문자(U+0085)가 든 웹훅. Tomcat은 받아 주지만 Spring Security의 방화벽은 그 헤더를 읽을 때 거절한다. */
	private static String webhook(String target, String header) {
		return withBody("POST", target, "Content-Type: application/json\r\n" + header + ": a\u0085b", "{}");
	}

	private static String withBody(String method, String target, String headers, String body) {
		return method + " " + target + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n" + headers
				+ "\r\nContent-Length: " + body.length() + "\r\n\r\n" + body;
	}

	/** 세션 쿠키의 값은 세션 ID를 Base64로 적은 것이다 (Spring Session의 DefaultCookieSerializer). */
	private static String sessionCookie(String sessionId) {
		return "Cookie: " + SESSION_COOKIE + "="
				+ Base64.getEncoder().encodeToString(sessionId.getBytes(StandardCharsets.UTF_8)) + "\r\n";
	}

}
