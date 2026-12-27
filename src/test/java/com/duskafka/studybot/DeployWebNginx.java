package com.duskafka.studybot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * web 이미지와 같은 Nginx({@code deploy/web/Dockerfile}의 마지막 {@code FROM})에 운영 설정 파일({@code deploy/web/nginx})만 넣은 컨테이너. app은
 * 없어서 app으로 넘어간 요청은 502다.
 */
final class DeployWebNginx {

	static final Path CONF = Path.of("deploy", "web", "nginx");

	private DeployWebNginx() {
	}

	static GenericContainer<?> container() {
		return new GenericContainer<>(DockerImageName.parse(image()))
			.withCopyFileToContainer(MountableFile.forHostPath(CONF.resolve("default.conf")), "/etc/nginx/conf.d/default.conf")
			.withCopyFileToContainer(MountableFile.forHostPath(CONF.resolve("security-headers.conf")),
					"/etc/nginx/snippets/security-headers.conf")
			.withCopyFileToContainer(MountableFile.forHostPath(CONF.resolve("proxy-to-app.conf")),
					"/etc/nginx/snippets/proxy-to-app.conf")
			.withExposedPorts(8080)
			.waitingFor(Wait.forHttp("/").forStatusCode(200));
	}

	/** web 이미지의 Nginx. 이미지를 올리면 테스트도 같이 올라간다. */
	private static String image() {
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
