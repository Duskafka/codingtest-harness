package com.duskafka.studybot.discord;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.notification.DiscordStub;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 명령 등록 스크립트({@code deploy/scripts/register-discord-commands.sh})를 그대로 돌려 본다 (S30 만들 것 5, 결정 제안서 023 3번). 실제 디스코드에는
 * 접속하지 않는다. 스크립트가 부르는 주소를 {@link DiscordStub}으로 바꾼다. 비밀은 이 테스트에서 만든 가짜 값이다.
 */
class RegisterDiscordCommandsScriptTest {

	private static final Path SCRIPT = Path.of("deploy/scripts/register-discord-commands.sh");

	private static final Path DEFINITIONS = Path.of("deploy/discord/commands.json");

	private static final String TOKEN_PATH = "/api/oauth2/token";

	/** 테스트마다 다른 애플리케이션. 서버 하나를 여러 테스트가 같이 써서, 이 ID로 온 요청만 본다. */
	private final String applicationId = randomId();

	private final String clientSecret = "test-client-secret-" + randomId();

	private final String accessToken = "test-access-token." + randomId();

	@TempDir
	private Path tempDir;

	@Test
	@DisplayName("S30: 애플리케이션 ID만 주면 client credentials 토큰을 받아 명령 정의를 그대로 전역으로 등록한다 (봇 토큰이 없음)")
	void registersGloballyWithoutABotToken() throws Exception {
		giveToken();
		acceptCommands(globalPath());

		Result result = register(applicationId);

		assertThat(result.exitCode()).as(result.output()).isZero();
		LoggedRequest token = onlyRequest(tokenRequests());
		assertThat(token.header("Content-Type").firstValue()).startsWith("application/x-www-form-urlencoded");
		assertThat(URLDecoder.decode(token.getBodyAsString(), StandardCharsets.UTF_8).split("&"))
			.containsExactlyInAnyOrder("grant_type=client_credentials", "scope=applications.commands.update");
		LoggedRequest commands = onlyRequest(commandRequests(globalPath()));
		assertThat(commands.header("Authorization").firstValue()).isEqualTo("Bearer " + accessToken);
		assertThat(commands.header("Content-Type").firstValue()).startsWith("application/json");
		assertThat(commands.getBodyAsString()).isEqualTo(Files.readString(DEFINITIONS));
	}

	@Test
	@DisplayName("S30: 서버 ID를 함께 주면 그 서버에만 등록한다 (개발 중에는 서버 단위로, 5.15)")
	void registersToOneServer() throws Exception {
		String serverId = randomId();
		giveToken();
		acceptCommands(serverPath(serverId));

		Result result = register(applicationId, serverId);

		assertThat(result.exitCode()).as(result.output()).isZero();
		assertThat(onlyRequest(commandRequests(serverPath(serverId))).getBodyAsString())
			.isEqualTo(Files.readString(DEFINITIONS));
		assertThat(commandRequests(globalPath())).isEmpty();
	}

	@Test
	@DisplayName("S30: --clear를 주면 등록해 둔 명령을 지운다 (확인하려고 한 서버에 올린 것이 전역 명령과 겹쳐 보이지 않게)")
	void clearsRegisteredCommands() throws Exception {
		String serverId = randomId();
		giveToken();
		acceptCommands(serverPath(serverId));

		Result result = register("--clear", applicationId, serverId);

		assertThat(result.exitCode()).as(result.output()).isZero();
		assertThat(onlyRequest(commandRequests(serverPath(serverId))).getBodyAsString()).isEqualTo("[]");
	}

	@Test
	@DisplayName("S30: client secret과 받은 토큰을 화면에도 명령 인자에도 남기지 않는다 (9.6, 명령 인자는 다른 사용자가 ps로 봄)")
	void neverShowsSecrets() throws Exception {
		giveToken();
		acceptCommands(globalPath());
		Path arguments = recordCurlArguments();

		Result result = register(applicationId);

		assertThat(result.exitCode()).as(result.output()).isZero();
		assertThat(result.output()).doesNotContain(clientSecret, accessToken);
		assertThat(Files.readString(arguments)).contains(applicationId).doesNotContain(clientSecret, accessToken);
	}

	@Test
	@DisplayName("S30: client secret이 틀리면 등록하지 않고 까닭을 보여 주며 실패로 끝난다")
	void stopsWhenTheSecretIsWrong() throws Exception {
		DiscordStub.server()
			.stubFor(post(urlPathEqualTo(TOKEN_PATH)).withHeader("Authorization", equalTo(basicAuthorization()))
				.willReturn(json(401, "{\"error\":\"invalid_client\"}")));

		Result result = register(applicationId);

		assertThat(result.exitCode()).isEqualTo(1);
		assertThat(result.output()).contains("401", "invalid_client").doesNotContain(clientSecret);
		assertThat(commandRequests(globalPath())).isEmpty();
	}

	@Test
	@DisplayName("S30: 디스코드가 명령을 거절하면 까닭을 보여 주고 실패로 끝난다")
	void reportsWhyDiscordRefused() throws Exception {
		giveToken();
		DiscordStub.server()
			.stubFor(put(urlPathEqualTo(globalPath()))
				.willReturn(json(400, "{\"message\":\"Invalid Form Body\",\"code\":50035}")));

		Result result = register(applicationId);

		assertThat(result.exitCode()).isEqualTo(1);
		assertThat(result.output()).contains("400", "Invalid Form Body").doesNotContain(clientSecret, accessToken);
	}

	@Test
	@DisplayName("S30: 디스코드에 닿지 못하면 실패로 끝난다")
	void failsWhenDiscordIsUnreachable() throws Exception {
		Result result = run(Map.of("DISCORD_CLIENT_SECRET", clientSecret, "STUDYBOT_DISCORD_API_BASE_URL",
				"http://127.0.0.1:1/api"), applicationId);

		assertThat(result.exitCode()).isEqualTo(1);
		assertThat(result.output()).doesNotContain(clientSecret);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "studybot", "123 456 789", "--clear", "--clear 123 456 789", "--remove 123", "12/../34" })
	@DisplayName("S30: ID가 숫자가 아니거나 빠졌거나 많으면 쓰는 법을 보여 주고 아무 요청도 보내지 않는다")
	void showsUsageForWrongArguments(String arguments) throws Exception {
		Path called = recordCurlArguments();

		Result result = register(arguments.isEmpty() ? new String[0] : arguments.split(" "));

		assertThat(result.exitCode()).isEqualTo(2);
		assertThat(result.output()).contains("쓰는 법");
		assertThat(called).doesNotExist();
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "secret\"\nurl = \"https://example.invalid" })
	@DisplayName("S30: client secret이 비었거나 모양이 다르면 아무 요청도 보내지 않는다 (curl 설정에 다른 줄을 끼워 넣지 못함)")
	void refusesMalformedSecrets(String secret) throws Exception {
		Path called = recordCurlArguments();

		Result result = run(Map.of("DISCORD_CLIENT_SECRET", secret, "STUDYBOT_DISCORD_API_BASE_URL",
				DiscordStub.apiBaseUrl()), applicationId);

		assertThat(result.exitCode()).isEqualTo(1);
		assertThat(result.output()).contains("client secret");
		assertThat(called).doesNotExist();
	}

	private Result register(String... arguments) throws Exception {
		return run(Map.of("DISCORD_CLIENT_SECRET", clientSecret, "STUDYBOT_DISCORD_API_BASE_URL",
				DiscordStub.apiBaseUrl()), arguments);
	}

	/**
	 * 다른 디렉터리에서 돌려, 정의 파일을 스크립트의 자리에서 찾는지도 본다. 표준 입력은 비어 있다. 출력은 파일로 받는다. 여기서 끝까지 읽으며 기다리면 스크립트가
	 * 멈췄을 때 시간 제한이 듣지 않는다.
	 */
	private Result run(Map<String, String> environment, String... arguments) throws Exception {
		List<String> command = new ArrayList<>(List.of("bash", SCRIPT.toAbsolutePath().toString()));
		command.addAll(Arrays.asList(arguments));
		Path outputFile = tempDir.resolve("output.txt");
		ProcessBuilder builder = new ProcessBuilder(command).directory(tempDir.toFile())
			.redirectErrorStream(true)
			.redirectOutput(outputFile.toFile());
		builder.environment().putAll(environment);
		builder.environment().put("no_proxy", "*");
		builder.environment().put("PATH", tempDir + ":" + builder.environment().get("PATH"));
		Process process = builder.start();
		process.getOutputStream().close();
		boolean finished = process.waitFor(30, TimeUnit.SECONDS);
		if (!finished) {
			// 멈춘 스크립트와 스크립트가 부른 curl을 남기지 않는다. 스크립트부터 꺼야 그사이 다음 명령을 부르지 않는다
			List<ProcessHandle> children = process.descendants().toList();
			process.destroyForcibly();
			children.forEach(ProcessHandle::destroyForcibly);
		}
		String output = Files.readString(outputFile);
		assertThat(finished).as("30초 안에 끝남. 그때까지의 출력: %s", output).isTrue();
		return new Result(process.exitValue(), output);
	}

	/** 스크립트가 부르는 curl 앞에 인자를 적는 껍데기를 둔다. 적은 파일을 돌려준다. 한 번도 부르지 않으면 파일이 없다. */
	private Path recordCurlArguments() throws IOException {
		Path arguments = tempDir.resolve("curl-arguments.txt");
		Path wrapper = tempDir.resolve("curl");
		Files.writeString(wrapper, """
				#!/usr/bin/env bash
				printf '%%s\\n' "$@" >> '%s'
				PATH=${PATH#*:} exec curl "$@"
				""".formatted(arguments));
		assertThat(wrapper.toFile().setExecutable(true)).isTrue();
		return arguments;
	}

	private void giveToken() {
		DiscordStub.server()
			.stubFor(post(urlPathEqualTo(TOKEN_PATH)).withHeader("Authorization", equalTo(basicAuthorization()))
				.willReturn(json(200, "{\"access_token\": \"" + accessToken
						+ "\", \"token_type\": \"Bearer\", \"expires_in\": 604800, \"scope\": \"applications.commands.update\"}")));
	}

	private static void acceptCommands(String path) {
		DiscordStub.server().stubFor(put(urlPathEqualTo(path)).willReturn(json(200, "[]")));
	}

	private static ResponseDefinitionBuilder json(int status, String body) {
		return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body);
	}

	private List<LoggedRequest> tokenRequests() {
		return DiscordStub.server()
			.findAll(postRequestedFor(urlPathEqualTo(TOKEN_PATH)).withHeader("Authorization",
					equalTo(basicAuthorization())));
	}

	private static List<LoggedRequest> commandRequests(String path) {
		return DiscordStub.server().findAll(putRequestedFor(urlPathEqualTo(path)));
	}

	private static LoggedRequest onlyRequest(List<LoggedRequest> requests) {
		assertThat(requests).hasSize(1);
		return requests.getFirst();
	}

	private String basicAuthorization() {
		return "Basic " + Base64.getEncoder()
			.encodeToString((applicationId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
	}

	private String globalPath() {
		return "/api/v10/applications/" + applicationId + "/commands";
	}

	private String serverPath(String serverId) {
		return "/api/v10/applications/" + applicationId + "/guilds/" + serverId + "/commands";
	}

	private static String randomId() {
		return Long.toString(ThreadLocalRandom.current().nextLong(100_000_000_000_000_000L, 1_000_000_000_000_000_000L));
	}

	/** 스크립트를 돌린 결과. 표준 출력과 표준 오류를 함께 담는다. */
	private record Result(int exitCode, String output) {
	}

}
