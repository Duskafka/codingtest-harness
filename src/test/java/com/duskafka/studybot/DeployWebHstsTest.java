package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

/**
 * HSTS는 Cloudflare만 붙인다 (infra.md 9.5, S17 후속). Spring Security는 기본으로 12개월과 {@code includeSubDomains}를 보내는데, 정한 값(1개월, 하위
 * 도메인 끔)과 달라서 운영 Nginx({@code deploy/web/nginx/proxy-to-app.conf})가 숨긴다.
 *
 * <p>app 자리에는 app과 같은 헤더를 보내는 Nginx를 둔다.
 */
class DeployWebHstsTest {

	private static final String HSTS = "Strict-Transport-Security";

	/** app이 보낸 답이라는 표시. */
	private static final String FROM_APP = "X-From-App";

	private static final String APP_CONF = """
			server {
			    listen 8080;
			    location / {
			        add_header Strict-Transport-Security "max-age=31536000 ; includeSubDomains" always;
			        add_header X-Content-Type-Options "nosniff" always;
			        add_header X-From-App "yes" always;
			        return 200 "ok";
			    }
			}
			""";

	private static final Network NETWORK = Network.newNetwork();

	private static final GenericContainer<?> APP = new GenericContainer<>(DockerImageName.parse(DeployWebNginx.image()))
		.withCopyToContainer(Transferable.of(APP_CONF), "/etc/nginx/conf.d/default.conf")
		.withNetwork(NETWORK)
		.withNetworkAliases("app")
		.withExposedPorts(8080)
		.waitingFor(Wait.forHttp("/").forStatusCode(200));

	private static final GenericContainer<?> NGINX = DeployWebNginx.container().withNetwork(NETWORK).dependsOn(APP);

	private final HttpClient client = HttpClient.newHttpClient();

	@BeforeAll
	static void startNginx() {
		NGINX.start();
	}

	@AfterAll
	static void stopNginx() {
		NGINX.stop();
		APP.stop();
		NETWORK.close();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/me", "/api/invitations/token", "/admin/notifications", "/oauth2/authorization/github",
			"/login/oauth2/code/github", "/logout", "/webhooks/github", "/github/setup", "/actuator/health" })
	@DisplayName("9.5·S17 후속: app이 보낸 HSTS는 브라우저로 나가지 않는다. app의 다른 헤더는 그대로 나간다")
	void hstsFromTheAppIsHidden(String path) throws Exception {
		HttpResponse<String> response = get(path);

		assertThat(response.headers().allValues(FROM_APP)).as("app의 답").containsExactly("yes");
		assertThat(response.headers().allValues(HSTS)).isEmpty();
		assertThat(response.headers().allValues("X-Content-Type-Options")).as("보안 헤더는 한 번만").containsExactly("nosniff");
	}

	@Test
	@DisplayName("9.5·S17 후속: 화면에도 Nginx가 HSTS를 붙이지 않는다 (Cloudflare가 붙인다)")
	void nginxDoesNotAddHsts() throws Exception {
		HttpResponse<String> response = get("/");

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().allValues(FROM_APP)).isEmpty();
		assertThat(response.headers().allValues(HSTS)).isEmpty();
	}

	private HttpResponse<String> get(String path) throws Exception {
		URI uri = URI.create("http://" + NGINX.getHost() + ":" + NGINX.getFirstMappedPort() + path);
		return this.client.send(HttpRequest.newBuilder(uri).build(), BodyHandlers.ofString());
	}

}
