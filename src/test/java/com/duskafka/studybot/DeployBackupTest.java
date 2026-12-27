package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * 백업 작업의 비밀과 남은 파일 (S17 만들 것 6, infra.md 9.6, 사람이 정함 2026-12-27 "여덟가지를 추천대로 해").
 *
 * <p>스크립트({@code deploy/scripts/backup.sh})는 리눅스 컨테이너에서 그대로 돌린다. 밖으로 나가는 {@code docker}(pg_dump), {@code age},
 * {@code curl}(R2)만 흉내 낸 것으로 바꾼다. 이미지는 다른 테스트가 쓰는 PostgreSQL이고, DB는 띄우지 않는다.
 */
class DeployBackupTest {

	private static final Path DEPLOY = Path.of("deploy");

	private static final int EXECUTABLE = 0755;

	private static final GenericContainer<?> SERVER = new GenericContainer<>(DockerImageName.parse("postgres:17"))
		.withCreateContainerCmdModifier(command -> command.withEntrypoint("sleep", "infinity"))
		.withCopyFileToContainer(MountableFile.forHostPath(DEPLOY.resolve("scripts"), EXECUTABLE), "/deploy/scripts")
		.withCopyToContainer(Transferable.of("#!/bin/sh\necho dump\n", EXECUTABLE), "/fake/docker")
		.withCopyToContainer(Transferable.of("""
				#!/bin/sh
				while [ "$1" != "--output" ]; do shift; done
				cat > "$2"
				""", EXECUTABLE), "/fake/age")
		.withCopyToContainer(Transferable.of("#!/bin/sh\ncat > /dev/null\n", EXECUTABLE), "/fake/curl")
		.withCopyToContainer(Transferable.of("#!/bin/sh\nexit 1\n", EXECUTABLE), "/broken/find");

	@BeforeAll
	static void startServer() {
		SERVER.start();
	}

	@AfterAll
	static void stopServer() {
		SERVER.stop();
	}

	@Test
	@DisplayName("S17 후속: 강제로 끝난 백업이 남긴 파일은 다음 백업이 지운다. 도는 중일 수 있는 것과 사람이 둔 것은 지우지 않는다")
	void nextBackupRemovesFilesLeftByAKilledBackup() throws Exception {
		sh("""
				mkdir -p /state/backup.a1B2c3 /state/backup.d4E5f6 /state/backup.manual
				touch /state/backup.a1B2c3/backup.dump.age /state/backup.d4E5f6/backup.dump.age /state/backup.manual/note.txt
				touch -d '3 hours ago' /state/backup.a1B2c3 /state/backup.manual
				touch /state/images.env
				""");

		ExecResult backup = backUp("/fake");

		assertThat(backup.getStderr()).contains("백업 성공");
		assertThat(sh("find /state -mindepth 1 | sort").getStdout().lines()).containsExactly("/state/backup.d4E5f6",
				"/state/backup.d4E5f6/backup.dump.age", "/state/backup.manual", "/state/backup.manual/note.txt",
				"/state/images.env");
	}

	@Test
	@DisplayName("S17 후속: 남은 파일을 찾지 못해도 백업은 계속하고, 실패했다고 알리지 않는다")
	void failingToLookForLeftFilesIsNotAFailedBackup() throws Exception {
		ExecResult backup = backUp("/broken:/fake");

		assertThat(backup.getStderr()).contains("백업 성공").doesNotContain("백업 실패");
	}

	@Test
	@DisplayName("S17 후속: 배포 작업은 운영 채널 주소만 받고, 백업 DB 비밀번호와 R2 키는 백업 작업만 받는다")
	void onlyTheBackupJobReceivesBackupSecrets() throws IOException {
		assertThat(environmentFiles("studybot-deploy.service")).containsExactly("/etc/studybot/ops.env");
		assertThat(environmentFiles("studybot-backup.service")).containsExactly("/etc/studybot/ops.env",
				"/etc/studybot/backup.env");

		assertThat(variables("ops.env.example")).containsExactly("OPS_DISCORD_WEBHOOK_URL");
		assertThat(variables("backup.env.example")).contains("BACKUP_PGPASSWORD", "R2_SECRET_ACCESS_KEY")
			.allMatch(name -> name.startsWith("BACKUP_") || name.startsWith("R2_"));
	}

	private static ExecResult backUp(String fakes) throws Exception {
		return sh("""
				PATH=%s:$PATH STUDYBOT_STATE_DIR=/state STUDYBOT_BACKUP_MIN_BYTES=1 BACKUP_PGHOST=db BACKUP_PGUSER=u \
				BACKUP_PGPASSWORD=p BACKUP_AGE_RECIPIENTS_FILE=/dev/null R2_ENDPOINT=https://r2.test R2_BUCKET=b \
				R2_ACCESS_KEY_ID=k R2_SECRET_ACCESS_KEY=s /deploy/scripts/backup.sh
				""".formatted(fakes));
	}

	private static ExecResult sh(String script) throws Exception {
		ExecResult result = SERVER.execInContainer("bash", "-c", script);
		assertThat(result.getExitCode()).as("%s%s", result.getStdout(), result.getStderr()).isZero();
		return result;
	}

	private static List<String> environmentFiles(String unit) throws IOException {
		return values(DEPLOY.resolve("systemd").resolve(unit), "EnvironmentFile=(.+)");
	}

	private static List<String> variables(String example) throws IOException {
		return values(DEPLOY.resolve("env").resolve(example), "([A-Z][A-Z0-9_]*)=.*");
	}

	/** 줄 전체가 pattern과 맞는 줄에서 첫 번째 묶음. */
	private static List<String> values(Path file, String pattern) throws IOException {
		return Files.readAllLines(file).stream().filter(line -> line.matches(pattern)).map(line -> line.replaceAll(pattern, "$1")).toList();
	}

}
