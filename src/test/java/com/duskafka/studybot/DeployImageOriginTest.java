package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * 서버는 이 레포의 master CI가 서명한 이미지만 배포한다 (S17 만들 것 4·5, infra.md 9.2, 사람이 정함 2026-12-27 "여덟가지를 추천대로 해").
 *
 * <p>배포 스크립트({@code deploy/scripts/deploy.sh})를 리눅스 컨테이너에서 그대로 돌린다. {@code docker}와 {@code curl}(운영 채널)은 흉내 낸
 * 것이다. 서명을 확인하는 cosign의 결과도 흉내 내서, 여기서는 스크립트가 그 결과를 지키는지 본다. 진짜 cosign으로 본 것은 PR의 실행 기록에 있다.
 */
class DeployImageOriginTest {

	private static final Path DEPLOY_SCRIPT = Path.of("deploy", "scripts", "deploy.sh");

	private static final Path WORKFLOW = Path.of(".github", "workflows", "ci.yml");

	private static final int EXECUTABLE = 0755;

	private static final String APP = "ghcr.io/duskafka/studybot@sha256:" + "a".repeat(64);

	private static final String WEB = "ghcr.io/duskafka/studybot-web@sha256:" + "b".repeat(64);

	/** 부른 명령을 /run/calls에 한 줄씩 적는다. cosign의 종료 코드는 /run/verify-exit에서 읽는다. */
	private static final String FAKE_DOCKER = """
			#!/bin/bash
			echo "$*" >> /run/calls
			case "$*" in
			  "image inspect"*RepoDigests*studybot-web:prod) cat /run/web ;;
			  "image inspect"*RepoDigests*studybot:prod) echo "%s" ;;
			  "image inspect"*image.revision*) echo 0123456789abcdef ;;
			  "run "*cosign*) exit "$(cat /run/verify-exit)" ;;
			  *"/actuator/health") echo '{"status":"UP"}' ;;
			esac
			""".formatted(APP);

	private static final GenericContainer<?> SERVER = new GenericContainer<>(DockerImageName.parse("postgres:17"))
		.withCreateContainerCmdModifier(command -> command.withEntrypoint("sleep", "infinity"))
		.withCopyFileToContainer(MountableFile.forHostPath(DEPLOY_SCRIPT.getParent(), EXECUTABLE), "/deploy/scripts")
		.withCopyToContainer(Transferable.of(FAKE_DOCKER, EXECUTABLE), "/fake/docker")
		.withCopyToContainer(Transferable.of("#!/bin/bash\necho \"$*\" >> /run/alerts\ncat > /dev/null\n", EXECUTABLE),
				"/fake/curl");

	@BeforeAll
	static void startServer() {
		SERVER.start();
	}

	@AfterAll
	static void stopServer() {
		SERVER.stop();
	}

	@BeforeEach
	void emptyServer() throws Exception {
		sh("rm -rf /state /run/calls /run/alerts; touch /run/calls /run/alerts; echo " + WEB + " > /run/web");
	}

	@Test
	@DisplayName("S17 후속: CI의 서명을 확인하지 못한 이미지는 배포하지 않고, 운영 채널에 한 번만 알린다. 다음 번에 다시 확인한다")
	void doesNotDeployImagesWithoutTheSignatureOfCi() throws Exception {
		cosignExitsWith(1);

		deploy();
		deploy();

		assertThat(calls()).noneMatch(call -> call.startsWith("compose"));
		assertThat(calls()).filteredOn(call -> call.contains(" verify ")).hasSize(2);
		assertThat(sh("ls /state").getStdout()).doesNotContain("images.env");
		assertThat(lines("/run/alerts")).singleElement().asString().contains("서명을 확인하지 못해 배포하지 않았어요");
	}

	@Test
	@DisplayName("S17 후속: 확인하지 못한 이미지가 다른 것으로 바뀌면 다시 알린다")
	void tellsAgainWhenAnotherImageCannotBeVerified() throws Exception {
		cosignExitsWith(1);
		deploy();
		sh("sed -i 's/sha256:b/sha256:c/' /run/web");

		deploy();

		assertThat(lines("/run/alerts")).hasSize(2);
	}

	@Test
	@DisplayName("S17 후속: 서명을 확인하면 배포한다. 두 이미지를 다이제스트로, 이 레포의 master CI가 서명했는지 묻고, 확인한 뒤에 컨테이너를 만든다")
	void deploysImagesSignedByCi() throws Exception {
		cosignExitsWith(0);

		assertThat(deploy().getExitCode()).isZero();

		List<String> calls = calls();
		String verify = calls.stream().filter(call -> call.contains(" verify ")).findFirst().orElseThrow();
		assertThat(verify).contains("--certificate-oidc-issuer https://token.actions.githubusercontent.com",
				"--certificate-identity https://github.com/Duskafka/codingtest-harness/.github/workflows/ci.yml@refs/heads/master")
			.contains(APP, WEB);
		assertThat(calls).filteredOn(call -> call.startsWith("compose") && call.contains(" up ")).singleElement()
			.satisfies(up -> assertThat(calls.indexOf(verify)).isLessThan(calls.indexOf(up)));
		assertThat(sh("cat /state/images.env").getStdout()).contains(APP, WEB);
	}

	@Test
	@DisplayName("S17 후속: 확인하지 못했던 이미지도 나중에 서명이 확인되면 배포한다 (서명 서비스에 잠깐 닿지 않은 때)")
	void deploysOnceTheSignatureCanBeVerified() throws Exception {
		cosignExitsWith(1);
		deploy();
		cosignExitsWith(0);

		assertThat(deploy().getExitCode()).isZero();

		assertThat(sh("ls /state").getStdout()).contains("images.env").doesNotContain("images.unverified.env");
		assertThat(lines("/run/alerts")).hasSize(2).last().asString().contains("배포 성공");
	}

	@Test
	@DisplayName("S17 후속: 지금 도는 이미지와 같으면 다시 확인하지 않는다 (서명 서비스가 멈춰도 지금 버전은 그대로다)")
	void doesNotVerifyTheRunningImagesAgain() throws Exception {
		cosignExitsWith(0);
		deploy();
		cosignExitsWith(1);

		assertThat(deploy().getExitCode()).isZero();

		assertThat(calls()).filteredOn(call -> call.contains(" verify ")).hasSize(1);
		assertThat(lines("/run/alerts")).hasSize(1);
	}

	@Test
	@DisplayName("S17 후속: CI와 서버는 같은 cosign(다이제스트 고정)과 같은 서명자로 확인하고, CI는 서명하고 확인한 다음에 prod 태그를 옮긴다")
	void ciSignsWithTheSameToolBeforeMovingTheTag() throws IOException {
		String workflow = Files.readString(WORKFLOW);
		String publish = workflow.substring(workflow.indexOf("\n  publish:"));

		String server = Files.readString(DEPLOY_SCRIPT);

		assertThat(cosignImage(publish)).isEqualTo(cosignImage(server));
		assertThat(first("--certificate-identity (\\S+)", publish)).isEqualTo(first("SIGNER_IDENTITY=(\\S+)", server));
		assertThat(first("--certificate-oidc-issuer (\\S+)", publish)).isEqualTo(first("SIGNER_ISSUER=(\\S+)", server));
		// 서명한 다이제스트가 prod 태그까지 그대로 가야 서버가 같은 서명을 찾는다
		assertThat(publish).containsSubsequence("cosign sign --yes", "cosign verify", "imagetools create --prefer-index=false --tag \"$APP_IMAGE:prod\"",
				"imagetools create --prefer-index=false --tag \"$WEB_IMAGE:prod\"");
	}

	private static String cosignImage(String text) {
		return first("(gcr\\.io/projectsigstore/cosign:v[0-9.]+@sha256:[0-9a-f]{64})", text);
	}

	private static String first(String pattern, String text) {
		Matcher matcher = Pattern.compile(pattern).matcher(text);
		assertThat(matcher.find()).as(pattern).isTrue();
		return matcher.group(1);
	}

	private static void cosignExitsWith(int code) throws Exception {
		sh("echo " + code + " > /run/verify-exit");
	}

	private static ExecResult deploy() throws Exception {
		return SERVER.execInContainer("bash", "-c", "PATH=/fake:$PATH STUDYBOT_STATE_DIR=/state "
				+ "OPS_DISCORD_WEBHOOK_URL=https://ops.test/webhook STUDYBOT_HEALTH_INTERVAL_SECONDS=0 /deploy/scripts/deploy.sh");
	}

	private static List<String> calls() throws Exception {
		return lines("/run/calls");
	}

	private static List<String> lines(String file) throws Exception {
		return sh("cat " + file).getStdout().lines().toList();
	}

	private static ExecResult sh(String script) throws Exception {
		ExecResult result = SERVER.execInContainer("bash", "-c", script);
		assertThat(result.getExitCode()).as("%s%s", result.getStdout(), result.getStderr()).isZero();
		return result;
	}

}
