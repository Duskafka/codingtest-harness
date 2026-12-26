package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * 운영 Nginx 설정({@code deploy/web/nginx/default.conf})이 주소마다 한꺼번에 처리하는 요청 수를 제한한다 (S17 후속, 사람이 정함 2026-12-26: 웹훅
 * 5개, 나머지 100개).
 *
 * <p>web 이미지와 같은 Nginx({@code deploy/web/Dockerfile}의 마지막 {@code FROM})에 설정 파일만 넣어 띄운다. app은 없어서, 한도에 걸리지 않고 app으로
 * 넘어간 요청은 502다. 처리 중인 요청은 본문을 보내지 않은 요청으로 만든다 ({@link #startUnfinished}). Nginx는 본문을 다 받은 뒤에 app으로 넘겨서
 * 그동안 처리 중으로 남는다.
 * 사용자의 IP는 운영처럼 {@code CF-Connecting-IP} 헤더로 준다. 테스트마다 다른 주소를 쓴다.
 */
class DeployWebConnectionLimitTest {

	private static final int WEBHOOK_LIMIT = 5;

	private static final int OTHER_LIMIT = 100;

	private static final int CONTINUE = 100;

	private static final int TOO_MANY_REQUESTS = 429;

	private static final int NO_APP = 502;

	/** 방금 끝난 요청이나 기록은 응답보다 조금 늦게 반영될 수 있어 이만큼까지 다시 본다. */
	private static final Duration PATIENCE = Duration.ofSeconds(5);

	private static final Path CONF = Path.of("deploy", "web", "nginx");

	private static final Path COMPOSE = Path.of("deploy", "compose.yaml");

	/** compose.yaml의 web이 쓰는 /tmp 크기와 메모리 상한 (MB). */
	private static final Matcher WEB_MEMORY = find(COMPOSE,
			"(?s)\\n  web:\\n.*?\\n    tmpfs: \\[\"/tmp:size=(\\d+)m\"]\\n.*?\\n    mem_limit: (\\d+)m\\n");

	private static final int MB = 1024 * 1024;

	private static final int KB = 1024;

	private static final GenericContainer<?> NGINX = new GenericContainer<>(DockerImageName.parse(nginxImage()))
		.withCopyFileToContainer(MountableFile.forHostPath(CONF.resolve("default.conf")), "/etc/nginx/conf.d/default.conf")
		.withCopyFileToContainer(MountableFile.forHostPath(CONF.resolve("security-headers.conf")),
				"/etc/nginx/snippets/security-headers.conf")
		.withCopyFileToContainer(MountableFile.forHostPath(CONF.resolve("proxy-to-app.conf")),
				"/etc/nginx/snippets/proxy-to-app.conf")
		.withTmpFs(Map.of("/tmp", "size=" + WEB_MEMORY.group(1) + "m"))
		.withCreateContainerCmdModifier(
				command -> command.getHostConfig().withMemory(Long.parseLong(WEB_MEMORY.group(2)) * MB))
		.withExposedPorts(8080)
		.waitingFor(Wait.forHttp("/").forStatusCode(200));

	private final List<Socket> open = new ArrayList<>();

	@BeforeAll
	static void startNginx() {
		NGINX.start();
	}

	@AfterAll
	static void stopNginx() {
		NGINX.stop();
	}

	@AfterEach
	void closeConnections() throws IOException {
		for (Socket socket : this.open) {
			socket.close();
		}
	}

	@Test
	@DisplayName("S17 후속: 한 주소의 웹훅은 한꺼번에 5개까지다. 넘으면 429고, 같은 주소의 다른 경로와 다른 주소의 웹훅은 그대로 받는다. 처리 중인 것이 끝나면 다시 받는다")
	void webhookRequestsFromOneAddressAreLimited() throws IOException {
		String sender = "192.0.2.10";
		for (int i = 0; i < WEBHOOK_LIMIT - 1; i++) {
			startUnfinished(sender, "/webhooks/github");
		}
		assertThat(get(sender, "/webhooks/github")).as("4개를 처리하는 동안 다섯째").isEqualTo(NO_APP);
		startUnfinished(sender, "/webhooks/github");

		assertThat(get(sender, "/webhooks/github")).as("5개를 처리하는 동안 여섯째").isEqualTo(TOO_MANY_REQUESTS);
		assertThat(get(sender, "/webhooks/kakao")).as("웹훅 경로는 모두 함께 센다").isEqualTo(TOO_MANY_REQUESTS);
		assertThat(get(sender, "/api/me")).as("같은 주소의 웹훅이 아닌 요청").isEqualTo(NO_APP);
		assertThat(get("192.0.2.11", "/webhooks/github")).as("다른 주소의 웹훅").isEqualTo(NO_APP);

		closeConnections();
		await().atMost(PATIENCE).untilAsserted(() -> assertThat(get(sender, "/webhooks/github")).isEqualTo(NO_APP));
	}

	@Test
	@DisplayName("S17 후속: 웹훅이 아닌 요청은 한 주소에서 한꺼번에 100개까지다. 정적 파일도 함께 세고, 웹훅과 다른 주소는 따로 센다")
	void otherRequestsFromOneAddressAreLimited() throws IOException {
		String client = "192.0.2.20";
		for (int i = 0; i < OTHER_LIMIT - 1; i++) {
			startUnfinished(client, "/api/studies");
		}
		assertThat(get(client, "/api/me")).as("99개를 처리하는 동안 100번째").isEqualTo(NO_APP);
		startUnfinished(client, "/api/studies");

		assertThat(get(client, "/api/me")).as("100개를 처리하는 동안 101번째").isEqualTo(TOO_MANY_REQUESTS);
		assertThat(get(client, "/")).as("화면 파일").isEqualTo(TOO_MANY_REQUESTS);
		assertThat(get(client, "/webhooks/github")).as("같은 주소의 웹훅").isEqualTo(NO_APP);
		assertThat(get("192.0.2.21", "/")).as("다른 주소의 화면").isEqualTo(200);
	}

	@Test
	@DisplayName("S17 후속: IPv6는 앞 64비트가 같으면 한 주소로 센다 (한 사람이 그 안의 주소를 마음대로 바꿔 쓸 수 있음)")
	void ipv6AddressesInOneSubnetAreCountedTogether() throws IOException {
		// 앞 64비트 안에 0x0a(줄바꿈) 바이트가 있는 주소를 쓴다. 정규식의 '.'은 보통 줄바꿈과 맞지 않는다
		for (int i = 1; i <= WEBHOOK_LIMIT; i++) {
			startUnfinished("2001:db8:0:a::" + i, "/webhooks/github");
		}

		assertThat(get("2001:db8:0:a:ffff:ffff:ffff:ffff", "/webhooks/github")).as("앞 64비트가 같은 주소")
			.isEqualTo(TOO_MANY_REQUESTS);
		assertThat(get("2001:db8:0:b::1", "/webhooks/github")).as("앞 64비트가 다른 주소").isEqualTo(NO_APP);
	}

	@Test
	@DisplayName("S17 후속: 한도에 걸린 초대 주소의 토큰은 접속·오류 기록에 남지 않는다")
	void rejectedInvitationTokensAreNotLogged() throws IOException {
		String client = "192.0.2.30";
		for (int i = 0; i < OTHER_LIMIT; i++) {
			startUnfinished(client, "/api/studies");
		}

		assertThat(get(client, "/api/invitations/s17-secret-invitation-token")).isEqualTo(TOO_MANY_REQUESTS);
		assertThat(get(client, "/api/last-request")).isEqualTo(TOO_MANY_REQUESTS);

		await().atMost(PATIENCE).until(() -> NGINX.getLogs().contains("/api/last-request"));
		assertThat(NGINX.getLogs()).doesNotContain("s17-secret-invitation-token");
	}

	@Test
	@DisplayName("S17 후속: 한 주소가 한도를 모두 채워도 임시 공간이 남아서, 다른 주소의 가장 큰 웹훅을 받는다")
	void largestWebhookFromAnotherAddressFitsWhileOneAddressIsAtItsLimits() throws IOException {
		Path conf = CONF.resolve("default.conf");
		int webhookBody = Integer.parseInt(find(conf, "(?s)location /webhooks/ \\{.*?client_max_body_size (\\d+)m;").group(1)) * MB;
		int otherBody = Integer.parseInt(find(conf, "(?s)\\nserver \\{.*?client_max_body_size (\\d+)k;").group(1)) * KB;
		int temporarySpace = Integer.parseInt(WEB_MEMORY.group(1)) * MB;
		assertThat((WEBHOOK_LIMIT + 1) * webhookBody + OTHER_LIMIT * otherBody).as("한 주소가 채울 수 있는 크기와 가장 큰 웹훅 하나")
			.isLessThanOrEqualTo(temporarySpace);

		String sender = "192.0.2.40";
		for (int i = 0; i < WEBHOOK_LIMIT; i++) {
			startUnfinished(sender, "/webhooks/github", webhookBody);
		}
		for (int i = 0; i < OTHER_LIMIT; i++) {
			startUnfinished(sender, "/api/studies", otherBody);
		}
		// 다 오지 않은 본문의 끝부분은 아직 파일에 쓰지 않고 메모리 버퍼에 둔다. 버퍼의 크기는 기본값이라 서버에 따라 8KB나 16KB다
		int buffer = 16 * KB;
		long written = (long) WEBHOOK_LIMIT * (webhookBody - buffer) + (long) OTHER_LIMIT * (otherBody - buffer);
		await().atMost(PATIENCE).untilAsserted(() -> assertThat(temporaryFilesSize()).as("임시 공간에 쓴 크기").isGreaterThan(written));

		try (Socket socket = new Socket(NGINX.getHost(), NGINX.getFirstMappedPort())) {
			send(socket, "POST", "192.0.2.41", "/webhooks/github", "Content-Length: " + webhookBody + "\r\n");
			socket.getOutputStream().write(new byte[webhookBody]);
			assertThat(readStatus(socket)).as("다른 주소의 가장 큰 웹훅").isEqualTo(NO_APP);
		}
	}

	/** Nginx는 임시 파일을 만들자마자 이름을 지워서 {@code du}에는 보이지 않는다. 파일 시스템이 쓴 크기를 본다. */
	private static long temporaryFilesSize() throws IOException, InterruptedException {
		String[] columns = NGINX.execInContainer("df", "-kP", "/tmp").getStdout().strip().lines().toList().getLast().split("\\s+");
		return Long.parseLong(columns[2]) * KB;
	}

	/** {@link #startUnfinished(String, String)}과 같지만, 마지막 한 바이트만 빼고 본문을 보낸다. */
	private void startUnfinished(String address, String path, int bodySize) throws IOException {
		startUnfinishedOf(address, path, bodySize);
		this.open.getLast().getOutputStream().write(new byte[bodySize - 1]);
	}

	/**
	 * 본문을 한 바이트도 보내지 않은 POST. Nginx가 본문을 기다리는 동안(기본 60초) 처리 중인 요청 하나로 남는다. {@code Expect: 100-continue}를
	 * 보내면 Nginx는 한도를 본 뒤 본문을 읽기 시작할 때 100으로 답한다. 그 답을 읽고 돌아오니 이 요청은 이미 세어졌다. 바로 앞에 끝난 요청의 자리가
	 * 아직 비지 않아 429가 올 수 있어서, 그때는 다시 연다.
	 */
	private void startUnfinished(String address, String path) {
		startUnfinishedOf(address, path, 10);
	}

	private void startUnfinishedOf(String address, String path, int bodySize) {
		await().atMost(PATIENCE).pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(20)).untilAsserted(() -> {
			Socket socket = new Socket(NGINX.getHost(), NGINX.getFirstMappedPort());
			this.open.add(socket);
			send(socket, "POST", address, path, "Content-Length: " + bodySize + "\r\nExpect: 100-continue\r\n");
			assertThat(readStatus(socket)).as("%s의 처리 중인 %s", address, path).isEqualTo(CONTINUE);
		});
	}

	private static int get(String address, String path) throws IOException {
		try (Socket socket = new Socket(NGINX.getHost(), NGINX.getFirstMappedPort())) {
			send(socket, "GET", address, path, "");
			return readStatus(socket);
		}
	}

	private static int readStatus(Socket socket) throws IOException {
		socket.setSoTimeout(10_000);
		String statusLine = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
			.readLine();
		return Integer.parseInt(statusLine.split(" ")[1]);
	}

	private static void send(Socket socket, String method, String address, String path, String headers) throws IOException {
		socket.getOutputStream()
			.write((method + " " + path + " HTTP/1.1\r\nHost: studybot.example\r\nConnection: close\r\nCF-Connecting-IP: " + address
					+ "\r\n" + headers + "\r\n")
				.getBytes(StandardCharsets.US_ASCII));
	}

	private static Matcher find(Path file, String regex) {
		try {
			Matcher matcher = Pattern.compile(regex).matcher(Files.readString(file));
			assertThat(matcher.find()).as("%s에서 %s", file, regex).isTrue();
			return matcher;
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** web 이미지의 Nginx. 이미지를 올리면 테스트도 같이 올라간다. */
	private static String nginxImage() {
		try {
			return Files.readAllLines(Path.of("deploy", "web", "Dockerfile"))
				.stream()
				.filter(line -> line.startsWith("FROM nginx/"))
				.map(line -> line.substring("FROM ".length()).strip())
				.reduce((first, last) -> last)
				.orElseThrow();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
