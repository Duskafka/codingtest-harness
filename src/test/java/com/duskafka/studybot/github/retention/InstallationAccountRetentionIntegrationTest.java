package com.duskafka.studybot.github.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.github.GithubConnectionRows;
import com.duskafka.studybot.github.GithubConnectionRows.InstallationRow;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * S15 만들 것 6: 삭제된 지 30일({@code deleted_at} 기준)이 지난 GitHub App 설치 행의 계정 값 네 개와 {@code user_id}를 비운다. 행과 연결
 * 행은 지우지 않는다 (security.md 9.8, data-model 4.3 'GitHub 연결 테이블').
 *
 * <p>공유 DB의 다른 테스트 행을 건드리지 않게 삭제 시각을 2020년으로 두고 시계도 그때로 맞춘다.
 */
@IntegrationTest
class InstallationAccountRetentionIntegrationTest {

	private static final Instant NOW = Instant.parse("2020-04-30T03:00:00Z");

	private static final Duration THIRTY_DAYS = Duration.ofDays(30);

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private InstallationAccountRetention retention;

	private GithubConnectionRows rows;

	@BeforeEach
	void setUp() {
		clock.setInstant(NOW);
		rows = new GithubConnectionRows(jdbc);
	}

	@Test
	@DisplayName("9.8: 삭제된 지 30일이 지난 설치 행만 계정 값과 user_id를 지우고, 행(상태·삭제 시각)과 연결 행은 남긴다")
	void clearsAccountValuesOfInstallationsDeletedThirtyDaysAgo() {
		TestUser user = rows.newUser("retention-owner", NOW.minus(Duration.ofDays(400)));
		long older = deletedInstallation(user, NOW.minus(THIRTY_DAYS).minusSeconds(1));
		long olderLink = rows.insertLink(user, older, GithubConnectionRows.newRepoId(), user.login() + "/old", "INACTIVE",
				NOW.minus(Duration.ofDays(100)));
		long exactly = deletedInstallation(user, NOW.minus(THIRTY_DAYS));
		long newer = deletedInstallation(user, NOW.minus(THIRTY_DAYS).plusSeconds(1));
		long active = GithubConnectionRows.newInstallationId();
		rows.insertInstallation(active, user.id(), user.githubId(), "User", user.githubId(), "ACTIVE",
				NOW.minus(Duration.ofDays(200)));

		int cleared = retention.clearExpired();

		assertThat(cleared).isGreaterThanOrEqualTo(2);
		assertCleared(rows.existingInstallation(older), NOW.minus(THIRTY_DAYS).minusSeconds(1));
		assertCleared(rows.existingInstallation(exactly), NOW.minus(THIRTY_DAYS));
		InstallationRow kept = rows.existingInstallation(newer);
		assertThat(kept.userId()).isEqualTo(user.id());
		assertThat(kept.accountId()).isEqualTo(user.githubId());
		InstallationRow activeRow = rows.existingInstallation(active);
		assertThat(activeRow.userId()).as("설치 중인 행은 그대로").isEqualTo(user.id());
		assertThat(activeRow.accountLogin()).isNotNull();
		assertThat(rows.link(olderLink).userId()).as("연결 행은 그대로").isEqualTo(user.id());
		assertThat(rows.link(olderLink).installationId()).isEqualTo(older);
	}

	@Test
	@DisplayName("9.8: 다시 돌려도 결과가 그대로다 (이미 비운 행은 세지 않음)")
	void runningTwiceIsSafe() {
		TestUser user = rows.newUser("retention-twice", NOW.minus(Duration.ofDays(400)));
		long older = deletedInstallation(user, NOW.minus(THIRTY_DAYS).minusSeconds(60));
		retention.clearExpired();

		int second = retention.clearExpired();

		assertThat(second).isZero();
		assertCleared(rows.existingInstallation(older), NOW.minus(THIRTY_DAYS).minusSeconds(60));
	}

	private long deletedInstallation(TestUser user, Instant deletedAt) {
		long installationId = GithubConnectionRows.newInstallationId();
		rows.insertInstallation(installationId, user.id(), user.githubId(), "User", user.githubId(), "DELETED", deletedAt);
		return installationId;
	}

	private static void assertCleared(InstallationRow row, Instant deletedAt) {
		assertThat(row.userId()).as("user_id").isNull();
		assertThat(row.accountId()).as("account_id").isNull();
		assertThat(row.accountLogin()).as("account_login").isNull();
		assertThat(row.accountType()).as("account_type").isNull();
		assertThat(row.installedByOwner()).as("installed_by_owner").isNull();
		assertThat(row.status()).isEqualTo("DELETED");
		assertThat(row.deletedAt()).isEqualTo(deletedAt);
	}

}
