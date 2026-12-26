package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.GenericContainer;

/**
 * 운영 Nginx의 기록({@code deploy/web/nginx/default.conf})에는 주소의 {@code ?} 뒤가 남지 않는다 (security.md 9.8, infra.md 9.6, S17 후속). GitHub
 * 로그인의 돌아오는 주소처럼 한 번 쓰는 비밀 값이 그 자리에 온다. app이 없어 모두 502라서, 접속 기록과 오류 기록을 함께 본다.
 */
class DeployWebLogTest {

	private static final int NO_APP = 502;

	private static final String VALUE = "s17-log-value";

	private static final Duration PATIENCE = Duration.ofSeconds(5);

	private static final GenericContainer<?> NGINX = DeployWebNginx.container();

	private final HttpClient client = HttpClient.newHttpClient();

	@BeforeAll
	static void startNginx() {
		NGINX.start();
	}

	@AfterAll
	static void stopNginx() {
		NGINX.stop();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/login/oauth2/code/github", "/github/setup" })
	@DisplayName("9.8·S17 후속: GitHub에서 돌아오는 주소의 값(code, state)은 app이 꺼져 있을 때도 접속·오류 기록에 남지 않는다. 경로와 상태 코드는 남는다")
	void valuesFromGithubAreNotLogged(String path) throws Exception {
		assertThat(get(path + "?code=" + VALUE + "&state=" + VALUE, "https://github.com/")).isEqualTo(NO_APP);

		awaitLog("\"GET " + path + " HTTP/1.1\" 502 ");
		assertThat(NGINX.getLogs()).doesNotContain(VALUE).doesNotContain("code=");
	}

	@Test
	@DisplayName("9.8·S17 후속: 다른 주소와 Referer도 ? 뒤는 접속 기록에 남지 않는다. 화면 파일도 같다")
	void queriesAreLeftOutOfTheAccessLog() throws Exception {
		assertThat(get("/assets/none.js?v=" + VALUE, "https://studybot.example/studies/7?tab=" + VALUE)).isEqualTo(404);
		assertThat(get("/some-screen?x=" + VALUE, "https://studybot.example/plain")).isEqualTo(200);

		awaitLog("\"GET /assets/none.js HTTP/1.1\" 404 ");
		awaitLog("\"GET /some-screen HTTP/1.1\" 200 ");
		assertThat(accessLines()).contains("\"https://studybot.example/studies/7\"")
			.contains("\"https://studybot.example/plain\"")
			.doesNotContain(VALUE);
	}

	@Test
	@DisplayName("S17 후속: Referer가 없는 요청은 이미지 기본 형식처럼 그 자리에 -가 남는다")
	void missingRefererIsLoggedAsADash() throws Exception {
		assertThat(send(request("/no-referer").build())).isEqualTo(200);

		awaitLog("\"GET /no-referer HTTP/1.1\" 200 ");
		assertThat(accessLines().lines().filter(line -> line.contains("/no-referer"))).singleElement()
			.asString()
			.containsPattern("\"GET /no-referer HTTP/1\\.1\" 200 \\d+ \"-\" ");
	}

	@Test
	@DisplayName("S17 후속: app이 꺼진 것은 다른 주소의 오류 기록으로 계속 알 수 있다")
	void otherPathsStillReportThatTheAppIsDown() throws Exception {
		assertThat(get("/api/app-is-down", "https://studybot.example/")).isEqualTo(NO_APP);

		awaitLog("[error]");
		assertThat(NGINX.getLogs().lines().filter(line -> line.contains("[error]"))).anyMatch(line -> line.contains("/api/app-is-down"));
	}

	private int get(String target, String referer) throws IOException, InterruptedException {
		return send(request(target).header("Referer", referer).build());
	}

	private static HttpRequest.Builder request(String target) {
		return HttpRequest.newBuilder(URI.create("http://" + NGINX.getHost() + ":" + NGINX.getFirstMappedPort() + target));
	}

	private int send(HttpRequest request) throws IOException, InterruptedException {
		return this.client.send(request, BodyHandlers.discarding()).statusCode();
	}

	/** 기록은 응답보다 조금 늦게 나올 수 있다. */
	private static void awaitLog(String expected) {
		await().atMost(PATIENCE).untilAsserted(() -> assertThat(NGINX.getLogs()).contains(expected));
	}

	/** 접속 기록의 줄만. 오류 기록은 {@code 2026/12/26 …}처럼 시각으로 시작한다. */
	private static String accessLines() {
		return String.join("\n", NGINX.getLogs().lines().filter(line -> line.contains(" - - [")).toList());
	}

}
