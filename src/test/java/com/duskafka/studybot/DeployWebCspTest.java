package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;

/**
 * 운영 Nginx가 내는 CSP의 {@code script-src}가 이 사이트와 카카오 SDK 폴더만 연다 (security.md 9.7, 5.9, 사람이 정함 2026-12-27).
 *
 * <p>카카오의 파일 서버({@code t1.kakaocdn.net})에는 SDK 말고도 여러 파일이 있다. 화면이 넣는 것은 SDK 하나뿐이다.
 */
class DeployWebCspTest {

	private static final String SDK_FOLDER = "https://t1.kakaocdn.net/kakao_js_sdk/";

	private static final GenericContainer<?> NGINX = DeployWebNginx.container();

	@BeforeAll
	static void startNginx() {
		NGINX.start();
	}

	@AfterAll
	static void stopNginx() {
		NGINX.stop();
	}

	@Test
	@DisplayName("S16 후속: 스크립트는 이 사이트와 카카오 SDK 폴더의 것만 실행한다. 화면이 넣는 SDK 주소가 그 폴더 안에 있다")
	void scriptsComeOnlyFromThisSiteAndTheKakaoSdkFolder() throws Exception {
		assertThat(directive("script-src")).containsExactly("'self'", SDK_FOLDER);

		// 끝이 /인 주소는 그 아래의 모든 파일과 맞는다. 화면이 SDK의 주소를 바꾸면 여기서 드러난다
		Matcher sdk = Pattern.compile("KAKAO_SDK_SRC = '([^']+)'")
			.matcher(Files.readString(Path.of("frontend", "src", "share", "kakao.ts")));
		assertThat(sdk.find()).as("kakao.ts의 KAKAO_SDK_SRC").isTrue();
		assertThat(sdk.group(1)).startsWith(SDK_FOLDER);
	}

	private static List<String> directive(String name) throws Exception {
		URI home = URI.create("http://" + NGINX.getHost() + ":" + NGINX.getFirstMappedPort() + "/");
		try (HttpClient client = HttpClient.newHttpClient()) {
			HttpResponse<Void> response = client.send(HttpRequest.newBuilder(home).build(),
					HttpResponse.BodyHandlers.discarding());
			String policy = response.headers().firstValue("Content-Security-Policy").orElseThrow();
			String directive = Arrays.stream(policy.split(";"))
				.map(String::strip)
				.filter(value -> value.startsWith(name + " "))
				.findFirst()
				.orElseThrow();
			return List.of(directive.substring(name.length() + 1).split(" "));
		}
	}

}
