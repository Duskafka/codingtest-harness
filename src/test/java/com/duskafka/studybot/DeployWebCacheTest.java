package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.Transferable;

/**
 * 운영 Nginx 설정({@code deploy/web/nginx/default.conf})이 이름에 해시가 붙은 파일({@code /assets/})을 오래 캐시하게 하되, 파일을 주지 못한
 * 응답은 캐시하지 않게 한다 (S17 후속).
 *
 * <p>web 이미지와 같은 Nginx에 설정 파일만 넣어 띄운다 ({@link DeployWebNginx}).
 */
class DeployWebCacheTest {

	private static final String ASSET = "/assets/index-abc12345.js";

	private static final String LONG_CACHE = "public, max-age=31536000, immutable";

	private static final String NO_CACHE = "no-store";

	/** 한 주소가 한꺼번에 처리받는 요청 수 (default.conf의 limit_conn). */
	private static final int LIMIT = 100;

	private static final GenericContainer<?> NGINX = DeployWebNginx.container()
		.withCopyToContainer(Transferable.of("export {};"), "/usr/share/nginx/html" + ASSET);

	@BeforeAll
	static void startNginx() {
		NGINX.start();
	}

	@AfterAll
	static void stopNginx() {
		NGINX.stop();
	}

	@Test
	@DisplayName("S17 후속: 이름에 해시가 붙은 파일은 1년 캐시한다. 바뀌지 않았다는 답(304)도 같다")
	void hashedFilesAreCachedForAYear() throws IOException {
		Response file = get("192.0.2.10", ASSET, "");
		assertThat(file.status()).isEqualTo(200);
		assertThat(file.values("Cache-Control")).containsExactly(LONG_CACHE);

		Response notModified = get("192.0.2.10", ASSET, "If-None-Match: " + file.values("ETag").getFirst() + "\r\n");
		assertThat(notModified.status()).isEqualTo(304);
		assertThat(notModified.values("Cache-Control")).containsExactly(LONG_CACHE);
	}

	@Test
	@DisplayName("S17 후속: 파일의 일부만 달라는 요청에도 파일 전체를 준다. 파일에 없는 범위를 달라고 해도 오류(416)를 내지 않는다")
	void rangeRequestsGetTheWholeFile() throws IOException {
		for (String range : List.of("bytes=0-3", "bytes=99999999-")) {
			Response file = get("192.0.2.40", ASSET, "Range: " + range + "\r\n");

			assertThat(file.status()).as(range).isEqualTo(200);
			assertThat(file.values("Cache-Control")).as(range).containsExactly(LONG_CACHE);
		}
	}

	@Test
	@DisplayName("S17 후속: 없는 파일의 404는 캐시하지 않는다 (배포하거나 되돌려 그 파일이 생기면 바로 받는다)")
	void missingFilesAreNotCached() throws IOException {
		Response missing = get("192.0.2.20", "/assets/index-missing1.js", "");

		assertThat(missing.status()).isEqualTo(404);
		assertThat(missing.values("Cache-Control")).containsExactly(NO_CACHE);
		assertThat(missing.values("X-Content-Type-Options")).as("보안 헤더").containsExactly("nosniff");
	}

	@Test
	@DisplayName("S17 후속: 한 주소의 요청이 너무 많아 거절한 429는 캐시하지 않는다 (있는 파일이라 다음에는 받는다)")
	void rejectedRequestsAreNotCached() throws IOException {
		String client = "192.0.2.30";
		List<Socket> unfinished = new ArrayList<>();
		try {
			for (int i = 0; i < LIMIT; i++) {
				Socket socket = connect();
				unfinished.add(socket);
				// 본문을 보내지 않아 처리 중으로 남는 요청이다. 100으로 답이 오면 이미 세어졌다 (DeployWebConnectionLimitTest)
				send(socket, "POST", client, "/api/studies", "Content-Length: 10\r\nExpect: 100-continue\r\n");
				assertThat(read(socket).status()).isEqualTo(100);
			}

			Response rejected = get(client, ASSET, "");

			assertThat(rejected.status()).isEqualTo(429);
			assertThat(rejected.values("Cache-Control")).containsExactly(NO_CACHE);
		}
		finally {
			for (Socket socket : unfinished) {
				socket.close();
			}
		}
	}

	private static Response get(String address, String path, String headers) throws IOException {
		try (Socket socket = connect()) {
			send(socket, "GET", address, path, headers);
			return read(socket);
		}
	}

	private static Socket connect() throws IOException {
		Socket socket = new Socket(NGINX.getHost(), NGINX.getFirstMappedPort());
		socket.setSoTimeout(10_000);
		return socket;
	}

	private static void send(Socket socket, String method, String address, String path, String headers) throws IOException {
		socket.getOutputStream()
			.write((method + " " + path + " HTTP/1.1\r\nHost: studybot.example\r\nConnection: close\r\nCF-Connecting-IP: " + address
					+ "\r\n" + headers + "\r\n")
				.getBytes(StandardCharsets.US_ASCII));
	}

	private static Response read(Socket socket) throws IOException {
		BufferedReader reader = new BufferedReader(
				new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
		int status = Integer.parseInt(reader.readLine().split(" ")[1]);
		List<String> headers = new ArrayList<>();
		for (String line = reader.readLine(); line != null && !line.isEmpty(); line = reader.readLine()) {
			headers.add(line);
		}
		return new Response(status, headers);
	}

	private record Response(int status, List<String> headers) {

		List<String> values(String name) {
			String prefix = name.toLowerCase() + ": ";
			return this.headers.stream()
				.filter(header -> header.toLowerCase().startsWith(prefix))
				.map(header -> header.substring(prefix.length()))
				.toList();
		}

	}

}
