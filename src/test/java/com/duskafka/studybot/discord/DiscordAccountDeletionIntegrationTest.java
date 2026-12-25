package com.duskafka.studybot.discord;

import static com.duskafka.studybot.discord.DiscordInteractions.newDiscordUserId;
import static com.duskafka.studybot.discord.DiscordInteractions.textOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * S30, T30: 계정을 삭제하면 디스코드 연결과 아직 쓰지 않은 연결 코드도 지운다 (5.16, 9.8 '디스코드 사용자 ID', 사람이 정함 2026-12-25 S30 세션 "함께
 * 지우기").
 */
@IntegrationTest
class DiscordAccountDeletionIntegrationTest {

	private static final Instant NOW = Instant.parse("2026-11-20T12:00:00Z");

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	private DiscordInteractions discord;

	private DiscordRows links;

	private TestApi api;

	private long leaver;

	private long stayer;

	@BeforeEach
	void setUp() {
		clock.setInstant(NOW);
		discord = new DiscordInteractions(mvc, clock);
		links = new DiscordRows(jdbc);
		api = new TestApi(mvc, jdbc);
		StudyDayRows rows = new StudyDayRows(jdbc);
		leaver = rows.newUser("s30-leaver");
		stayer = rows.newUser("s30-stayer");
	}

	@Test
	@DisplayName("T30: 계정을 삭제하면 디스코드 연결이 지워지고 그 디스코드 계정의 명령은 다시 연결하라고 안내한다. 다른 사람의 연결은 남는다")
	void t30DeletesTheLink() {
		long discordUser = links.link(leaver);
		long othersDiscordUser = links.link(stayer);

		assertThat(api.delete(leaver, "/api/me")).hasStatus(200);

		assertThat(links.discordUserOf(leaver)).isEmpty();
		assertThat(textOf(discord.command(discordUser, "현황"))).contains("먼저 계정을 연결해 주세요");
		assertThat(links.usersOf(othersDiscordUser)).containsExactly(stayer);
	}

	@Test
	@DisplayName("T30: 계정을 삭제하면 받아 둔 연결 코드도 지워져서 그 코드로 연결할 수 없다. 다른 사람의 코드는 쓸 수 있다")
	void t30DeletesTheUnusedCode() {
		String code = newCode(leaver);
		String othersCode = newCode(stayer);

		assertThat(api.delete(leaver, "/api/me")).hasStatus(200);

		assertThat(links.codeHashOf(leaver)).isEmpty();
		assertThat(textOf(discord.command(newDiscordUserId(), "연결", "코드", code))).contains("코드가 맞지 않거나 만료됐어요");
		assertThat(links.discordUserOf(leaver)).isEmpty();
		long othersDiscordUser = newDiscordUserId();
		discord.command(othersDiscordUser, "연결", "코드", othersCode);
		assertThat(links.usersOf(othersDiscordUser)).containsExactly(stayer);
	}

	@Test
	@DisplayName("S30: S30 이전 버전으로 되돌린 동안 계정을 삭제해 남은 연결과 코드는 배포 문서의 SQL이 지운다. 다른 사람의 것은 그대로다")
	void rowsLeftByTheOldVersionAreErasedByTheRollbackSql() throws IOException {
		links.link(leaver);
		links.link(stayer);
		long leaverWithCode = new StudyDayRows(jdbc).newUser("s30-leaver-code");
		long stayerWithCode = new StudyDayRows(jdbc).newUser("s30-stayer-code");
		newCode(leaverWithCode);
		newCode(stayerWithCode);
		deleteWithTheOldVersion(leaver);
		deleteWithTheOldVersion(leaverWithCode);

		String sql = Files.readString(Path.of("deploy", "db", "discord-links-erase-deleted-users.sql"));
		jdbc.sql(sql).update();
		jdbc.sql(sql).update();

		assertThat(links.discordUserOf(leaver)).isEmpty();
		assertThat(links.codeHashOf(leaverWithCode)).isEmpty();
		assertThat(links.discordUserOf(stayer)).isPresent();
		assertThat(links.codeHashOf(stayerWithCode)).isPresent();
	}

	@Test
	@DisplayName("S30: 되돌린 동안 삭제한 계정에 코드가 남아 있어도 그 코드로는 연결할 수 없다. 탈퇴한 사람에게 디스코드 사용자 ID가 다시 생기지 않는다")
	void codesLeftByTheOldVersionCannotBeUsed() {
		String code = newCode(leaver);
		deleteWithTheOldVersion(leaver);
		assertThat(links.codeHashOf(leaver)).isPresent();

		assertThat(textOf(discord.command(newDiscordUserId(), "연결", "코드", code))).contains("코드가 맞지 않거나 만료됐어요");

		assertThat(links.discordUserOf(leaver)).isEmpty();
	}

	/** S30 이전 버전의 계정 삭제. 디스코드 연결 테이블을 몰라서 그대로 둔다. */
	private void deleteWithTheOldVersion(long userId) {
		jdbc.sql("""
				update studybot.users set github_id = null, github_login = '탈퇴한 사용자', avatar_url = null, deleted_at = :at
				where id = :id
				""").param("at", Timestamp.from(NOW)).param("id", userId).update();
	}

	private String newCode(long userId) {
		MvcTestResult result = api.postJson(userId, "/api/me/discord-link/code", "");
		assertThat(result).hasStatus(201);
		return TestApi.json(result).path("code").asString();
	}

}
