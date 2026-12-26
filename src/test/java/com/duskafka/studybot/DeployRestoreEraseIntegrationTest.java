package com.duskafka.studybot;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.discord.DiscordRows;
import com.duskafka.studybot.github.GithubApiStub;
import com.duskafka.studybot.github.GithubConnectionRows;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.notification.NotificationSettingsRows;
import com.duskafka.studybot.notification.PushReceiver;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * 백업을 복원하면 그 뒤에 삭제한 계정이 되살아난다. 복구 런북({@code docs/ops/runbooks/restore.md} 4번)이 앱을 띄우기 전에 돌리는
 * {@code deploy/db/accounts-erase-deleted-after-backup.sql}이 앱의 계정 삭제와 같은 결과를 내는지 본다 (5.16, 9.8, infra.md 9.6, S17 후속).
 *
 * <p>같은 컨테이너에서 앱 DB를 덤프해 다른 DB에 복원하고, 앱 DB에서는 앱으로, 복원한 DB에서는 SQL로 지운 뒤 모든 테이블의 모든 행을 견준다. 그래서 앱의 계정
 * 삭제에 지울 것을 더하고 SQL에는 빠뜨리면 이 테스트가 실패한다.
 */
@IntegrationTest
class DeployRestoreEraseIntegrationTest {

	private static final String RESTORED = "studybot_erase_restored";

	private static final String DUMP = "/tmp/restore-erase.dump";

	/** SQL이 읽는 목록의 자리 (런북이 여기에 붙인다). */
	private static final String LIST = "/deleted-accounts.csv";

	private static final Instant CREATED_AT = seoul(LocalDate.of(2026, 11, 10), 12, 0);

	private static final Instant BACKED_UP_AT = seoul(LocalDate.of(2026, 11, 20), 4, 0);

	private static final Instant DELETED_AT = seoul(LocalDate.of(2026, 11, 22), 12, 0);

	private static final LocalDate NOV_18 = LocalDate.of(2026, 11, 18);

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	@Autowired
	private PostgreSQLContainer postgres;

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	private JdbcClient restored;

	private StudyDayRows rows;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		api = new TestApi(mvc, jdbc);
		restored = JdbcClient.create(new DriverManagerDataSource(
				postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/" + RESTORED), postgres.getUsername(),
				postgres.getPassword()));
		postgres.copyFileToContainer(MountableFile.forHostPath(Path.of("deploy", "db")), "/deploy-db");
	}

	@AfterEach
	void dropRestoredDatabase() throws Exception {
		run("psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(), "-c",
				"drop database if exists " + RESTORED + " with (force)");
		run("rm", "-f", DUMP, LIST);
	}

	@Test
	@DisplayName("T30·S17 후속: 삭제하기 전 백업을 복원하고 SQL을 돌리면 모든 테이블이 앱으로 지운 것과 같다 (이의가 닫힌 다른 사람에게 가는 알림만 없음). 다시 돌려도 그대로다")
	void restoredBackupEndsUpLikeTheDatabaseTheAppErased() throws Exception {
		clock.setInstant(CREATED_AT);
		long leaver = rows.newUser("restore-leaver");
		long other = rows.newUser("restore-other");
		useEveryFeature(leaver, other);
		for (String column : columnsPointingAtUsers()) {
			String[] name = column.split("\\.");
			assertThat(jdbc.sql("select count(*) from studybot." + name[0] + " where " + name[1] + " = :id")
				.param("id", leaver)
				.query(Long.class)
				.single()).as("사용자를 가리키는 %s에 이 사람의 행이 없어요. useEveryFeature에 더하고 SQL도 확인해 주세요", column).isPositive();
		}
		clock.setInstant(BACKED_UP_AT);
		backUpAndRestore();

		clock.setInstant(DELETED_AT);
		assertThat(api.delete(leaver, "/api/me")).hasStatus(HttpStatus.OK);
		// 런북 2-b와 같은 문장으로 목록을 뽑는다
		run("psql", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName(), "-v", "ON_ERROR_STOP=1", "-c",
				"\\copy (select id, created_at, deleted_at from studybot.users where deleted_at is not null) to '" + LIST + "' csv");
		assertThat(differences()).as("SQL을 돌리기 전에는 지운 정보가 복원한 DB에 있다")
			.containsKeys("users", "solve_records", "push_subscriptions", "github_installations", "spring_session");
		eraseDeletedAccounts();

		Map<String, Difference> differences = differences();
		assertThat(differences).containsOnlyKeys("notifications");
		assertThat(differences.get("notifications").onlyRestored()).isEmpty();
		assertThat(differences.get("notifications").onlyApp()).singleElement()
			.asString()
			.contains("\"type\": \"APPEAL\"", "\"user_id\": " + other + ",");

		List<String> users = tableRows(restored, "users");
		eraseDeletedAccounts();
		assertThat(differences()).as("다시 돌림").isEqualTo(differences);
		assertThat(tableRows(restored, "users")).isEqualTo(users);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	@DisplayName("S17 후속: DB가 읽히지 않을 때는 앱 로그의 줄에서 목록을 뽑는다. 줄에 사용자 ID와 가입 시각이 있고, DB의 값과 같다")
	void listCanBeRebuiltFromTheApplicationLog(CapturedOutput output) {
		clock.setInstant(DELETED_AT);
		long leaver = rows.newUser("restore-from-log");

		assertThat(api.delete(leaver, "/api/me")).hasStatus(HttpStatus.OK);

		// restore.md 2-b 4번의 sed와 같은 정규식
		Pattern line = Pattern.compile("^([^ ]+) .*계정을 삭제했어요: user=([0-9]+), createdAt=([^ ]+)$");
		assertThat(output.getOut().lines().map(line::matcher).filter(Matcher::matches)).singleElement()
			.satisfies(found -> assertThat(found.group(2)).isEqualTo(Long.toString(leaver)))
			.satisfies(found -> assertThat(Instant.parse(found.group(3))).isEqualTo(createdAt(leaver)));
	}

	@Test
	@DisplayName("S17 후속: 백업할 때 방장이던 사람을 지우면 남은 멤버 중 가장 먼저 가입한 사람이 방장이 된다. 그만하기로 한 멤버는 다른 사람이 없을 때만 맡고, 아무도 없으면 닫는다")
	void ownershipGoesToTheEarliestRemainingMember() throws Exception {
		long owner = rows.newUser("restore-owner");
		long alsoDeleted = rows.newUser("restore-also-deleted");
		long stopping = rows.newUser("restore-stopping");
		long early = rows.newUser("restore-early");
		long late = rows.newUser("restore-late");
		long busy = studyOwnedBy(owner);
		long revoked = insertInvitation(busy, owner, CREATED_AT.plusSeconds(60));
		long open = insertInvitation(busy, owner, null);
		rows.join(busy, alsoDeleted, CREATED_AT.plusSeconds(1), NOV_1);
		stop(rows.join(busy, stopping, CREATED_AT.plusSeconds(2), NOV_1));
		rows.join(busy, late, CREATED_AT.plusSeconds(4), NOV_1);
		rows.join(busy, early, CREATED_AT.plusSeconds(3), NOV_1);
		long onlyStopping = studyOwnedBy(owner);
		stop(rows.join(onlyStopping, stopping, CREATED_AT.plusSeconds(1), NOV_1));
		long nobody = studyOwnedBy(owner);
		rows.join(nobody, alsoDeleted, CREATED_AT.plusSeconds(1), NOV_1);
		rows.leave(rows.join(nobody, late, CREATED_AT.plusSeconds(1), NOV_1), BACKED_UP_AT);
		jdbc.sql("update studybot.studies set closing_day = date '2026-12-20' where id = :id").param("id", nobody).update();
		backUpAndRestore();

		writeList(listed(owner, createdAt(owner), DELETED_AT) + listed(alsoDeleted, createdAt(alsoDeleted), DELETED_AT));
		String output = eraseDeletedAccounts();

		assertThat(ownerOf(busy)).isEqualTo(new Owner(early, "ACTIVE", early));
		assertThat(ownerOf(onlyStopping)).isEqualTo(new Owner(stopping, "ACTIVE", stopping));
		assertThat(restored
			.sql("select count(*) from studybot.memberships where study_id = :id and user_id = :user and left_at is null and last_day is null")
			.param("id", onlyStopping)
			.param("user", stopping)
			.query(Long.class)
			.single()).as("방장은 다음 기수로 이어간다 (R13)").isOne();
		assertThat(restored.sql("select last_day from studybot.memberships where study_id = :id and user_id = :user")
			.param("id", busy)
			.param("user", stopping)
			.query(LocalDate.class)
			.single()).as("방장이 되지 않은 사람의 예약은 그대로").isEqualTo(LocalDate.of(2099, 1, 1));
		assertThat(ownerOf(nobody)).isEqualTo(new Owner(owner, "CLOSED", null));
		assertThat(restored.sql("select count(*) from studybot.studies where id = :id and closing_day is null")
			.param("id", nobody)
			.query(Long.class)
			.single()).isOne();
		assertThat(revokedAt(open)).as("전 방장이 나눈 초대").isEqualTo(DELETED_AT);
		assertThat(revokedAt(revoked)).as("이미 철회한 초대").isEqualTo(CREATED_AT.plusSeconds(60));
		assertThat(output.lines().map(line -> line.replace(" ", ""))).contains(busy + "|" + early,
				onlyStopping + "|" + stopping, Long.toString(nobody));
	}

	@Test
	@DisplayName("S17 후속: 번호가 같아도 가입한 시각이 다른 사람과 백업에 이미 지워져 있던 사람은 건드리지 않고, 한 사람이 두 번 적혀 있으면 이른 시각을 쓴다")
	void onlyAccountsThatTheBackupBroughtBackAreErased() throws Exception {
		long twice = rows.newUser("restore-twice");
		// 전에 한 번 복원했으면 사용자 번호도 되돌아가서, 삭제한 사람과 번호가 같은 다른 사람이 백업에 있을 수 있다
		long joinedEarlier = rows.newUser("restore-joined-earlier");
		long joinedLater = rows.newUser("restore-joined-later");
		long before = rows.newUser("restore-before");
		long unlisted = rows.newUser("restore-unlisted");
		jdbc.sql("update studybot.users set github_id = null, github_login = '탈퇴한 사용자', deleted_at = :at where id = :id")
			.param("at", Timestamp.from(CREATED_AT))
			.param("id", before)
			.update();
		backUpAndRestore();

		writeList(listed(twice, createdAt(twice), DELETED_AT.plusSeconds(5)) + listed(twice, createdAt(twice), DELETED_AT)
				+ listed(joinedEarlier, createdAt(joinedEarlier).plusMillis(1), DELETED_AT)
				+ listed(joinedLater, createdAt(joinedLater).minusMillis(1), DELETED_AT)
				+ listed(before, createdAt(before), DELETED_AT) + listed(Long.MAX_VALUE, CREATED_AT, DELETED_AT));
		eraseDeletedAccounts();

		assertThat(deletedAt(twice)).isEqualTo(DELETED_AT);
		assertThat(deletedAt(joinedEarlier)).isNull();
		assertThat(deletedAt(joinedLater)).isNull();
		assertThat(deletedAt(before)).isEqualTo(CREATED_AT);
		assertThat(deletedAt(unlisted)).isNull();
	}

	/** 이 사람이 모든 기능을 쓴 상태. 사용자를 가리키는 모든 열에 이 사람의 행이 생긴다. */
	private void useEveryFeature(long leaver, long other) {
		jdbc.sql("update studybot.users set avatar_url = 'https://avatars.example.com/u/restore' where id = :id")
			.param("id", leaver)
			.update();
		handOverAStudy(leaver, other);
		long solo = TestApi.json(api.postJson(leaver, "/api/studies", "{\"name\": \"혼자\", \"mode\": \"SOLO\"}"))
			.get("id")
			.asLong();
		jdbc.sql("update studybot.studies set closing_day = date '2026-12-20' where id = :id").param("id", solo).update();
		studyAsMember(leaver, other);
		// 그만하기로 한 스터디 둘: 삭제할 때 아직 멤버인 것과 마지막 날이 이미 끝난 것
		answerStop(rows.standardStudy(leaver), LocalDate.of(2026, 11, 28));
		answerStop(rows.standardStudy(leaver), LocalDate.of(2026, 11, 21));
		rows.leave(rows.standardStudy(leaver).membershipId(), CREATED_AT);
		connectGithub(leaver);
		NotificationSettingsRows settings = new NotificationSettingsRows(jdbc);
		DiscordRows discord = new DiscordRows(jdbc);
		for (long userId : List.of(leaver, other)) {
			new NotificationRows(jdbc).insertSubscription(userId, "https://fcm.googleapis.com/fcm/send/restore-" + userId,
					PushReceiver.create());
			settings.secondReminder(userId, 60);
			settings.quietHours(userId, "23:00", "07:00");
			discord.link(userId);
			jdbc.sql("""
					insert into studybot.discord_link_codes (user_id, code_hash, expires_at)
					values (:userId, sha256(convert_to('restore-' || :userId, 'UTF8')), :at)
					""").param("userId", userId).param("at", Timestamp.from(DELETED_AT)).update();
			jdbc.sql("""
					insert into studybot.spring_session
						(primary_id, session_id, creation_time, last_access_time, max_inactive_interval, expiry_time, principal_name)
					values (:primaryId, :sessionId, 0, 0, 2592000, 4102444800000, :principal)
					""")
				.param("primaryId", UUID.randomUUID().toString())
				.param("sessionId", UUID.randomUUID().toString())
				.param("principal", Long.toString(userId))
				.update();
		}
	}

	/** 만들고 초대하고 결정하던 스터디. 방장을 주고받은 뒤 멤버로 남는다. */
	private void handOverAStudy(long leaver, long other) {
		long studyId = TestApi.json(api.postJson(leaver, "/api/studies", "{\"name\": \"복원\", \"mode\": \"GROUP\"}"))
			.get("id")
			.asLong();
		String token = TestApi.json(api.postJson(leaver, "/api/studies/{id}/invitations", "{}", studyId))
			.get("token")
			.asString();
		assertThat(api.postJson(other, "/api/invitations/{token}/accept", "{}", token)).hasStatus(HttpStatus.OK);
		long seasonId = jdbc.sql("select id from studybot.seasons where study_id = :id order by seq limit 1")
			.param("id", studyId)
			.query(Long.class)
			.single();
		insertLedger(studyId, seasonId, other, leaver, 3000, "떠날 사람이 적은 남의 메모");
		insertLedger(studyId, seasonId, leaver, leaver, 5000, "김떠남 계좌 이체");
		insertLedger(studyId, seasonId, leaver, leaver, -5000, "김떠남 아님");
		long day = insertDay(studyId, other, NOV_18, "FAIL");
		insertSelfReport(studyId, other, NOV_18, "2001", leaver);
		insertAppeal(studyId, "JUDGMENT", null, day, other, other, "REJECTED", leaver);
		delegate(studyId, leaver, other);
		delegate(studyId, other, leaver);
		delegate(studyId, leaver, other);
	}

	/** 멤버로만 있는 스터디: 풀이, 센 풀이, 수동 인증, 판정, 이의, 알림. */
	private void studyAsMember(long leaver, long other) {
		TestStudy study = rows.standardStudy(leaver);
		long studyId = study.studyId();
		rows.join(studyId, other, NOV_1);
		long owner = jdbc.sql("select owner_id from studybot.studies where id = :id")
			.param("id", studyId)
			.query(Long.class)
			.single();
		long[] days = { insertDay(studyId, leaver, NOV_18, "SUCCESS"), insertDay(studyId, leaver, NOV_19, "FAIL") };
		long otherDay = insertDay(studyId, other, NOV_18, "SUCCESS");
		for (long userId : List.of(leaver, other)) {
			long solve = rows.githubSolve(userId, "BOJ", "1000", "A+B", seoul(NOV_18, 10, 0));
			rows.putCounted(studyId, userId, NOV_18, solve, "BOJ", "1000");
			rows.pendingSolve(userId, seoul(NOV_19, 10, 0), "notes/memo.txt");
			new NotificationRows(jdbc).insertPending("REMINDER", studyId, userId, NOV_19, "{}", BACKED_UP_AT,
					BACKED_UP_AT.plusSeconds(3600));
		}
		long openReport = insertSelfReport(studyId, leaver, NOV_18, "1001", null);
		long closedReport = insertSelfReport(studyId, leaver, NOV_18, "1002", null);
		long otherReport = insertSelfReport(studyId, other, NOV_18, "1001", null);
		insertAppeal(studyId, "JUDGMENT", null, days[0], leaver, leaver, "REJECTED", owner);
		insertAppeal(studyId, "JUDGMENT", null, days[1], leaver, leaver, "OPEN", null);
		insertAppeal(studyId, "SELF_REPORT_OBJECTION", openReport, days[0], other, leaver, "OPEN", null);
		insertAppeal(studyId, "SELF_REPORT_OBJECTION", closedReport, days[0], other, leaver, "REJECTED", owner);
		insertAppeal(studyId, "SELF_REPORT_OBJECTION", otherReport, otherDay, leaver, other, "OPEN", null);
		insertLedger(studyId, study.seasonId(), leaver, owner, 1000, "김떠남 납부");
	}

	private void connectGithub(long leaver) {
		GithubConnectionRows github = new GithubConnectionRows(jdbc);
		GithubConnectionRows.TestUser account = jdbc.sql("select id, github_id, github_login from studybot.users where id = :id")
			.param("id", leaver)
			.query((rs, rowNum) -> new GithubConnectionRows.TestUser(rs.getLong(1), rs.getLong(2), rs.getString(3)))
			.single();
		long linked = github.insertLinkedInstallation(account, CREATED_AT);
		github.insertLink(account, linked, GithubConnectionRows.newRepoId(), "restore/algorithm", "ACTIVE", CREATED_AT);
		long removed = GithubConnectionRows.newInstallationId();
		github.insertInstallation(removed, leaver, account.githubId(), "User", account.githubId(), "DELETED", CREATED_AT);
		github.insertLink(account, removed, GithubConnectionRows.newRepoId(), "restore/old", "INACTIVE", CREATED_AT);
		// 아직 이 사람에게 잇지 못한 설치와, 잇지 못한 채 삭제된 설치
		long unclaimed = GithubConnectionRows.newInstallationId();
		github.insertInstallation(unclaimed, null, account.githubId(), "User", account.githubId(), "ACTIVE", CREATED_AT);
		github.insertInstallation(GithubConnectionRows.newInstallationId(), null, account.githubId(), "User",
				account.githubId(), "DELETED", CREATED_AT);
		// 남이 이 사람 계정에 대신 설치한 것은 이 사람 것으로 보지 않는다 (S07)
		github.insertInstallation(GithubConnectionRows.newInstallationId(), null, account.githubId(), "User",
				account.githubId() + 1, "ACTIVE", CREATED_AT);
		GithubApiStub.stubDeleteInstallation(linked, 202);
		GithubApiStub.stubDeleteInstallation(unclaimed, 202);
	}

	private void delegate(long studyId, long from, long to) {
		assertThat(api.patchJson(from, "/api/studies/{id}", "{\"ownerUserId\": " + to + "}", studyId)).as("방장 위임")
			.hasStatus(HttpStatus.OK);
	}

	private void answerStop(TestStudy study, LocalDate lastDay) {
		jdbc.sql("update studybot.memberships set last_day = :lastDay, left_at = :leftAt where id = :id")
			.param("lastDay", lastDay)
			.param("leftAt", Timestamp.from(seoul(lastDay.plusDays(1), 0, 0)))
			.param("id", study.membershipId())
			.update();
		jdbc.sql("""
				insert into studybot.season_answers (season_id, membership_id, answer, answered_at)
				values (:seasonId, :membershipId, 'STOP', :at)
				""")
			.param("seasonId", study.seasonId())
			.param("membershipId", study.membershipId())
			.param("at", Timestamp.from(CREATED_AT))
			.update();
	}

	/** 이 사람이 방장인 스터디. */
	private long studyOwnedBy(long owner) {
		long studyId = rows.newStudy(StudyDayRows.SEOUL);
		new NotificationRows(jdbc).setOwner(studyId, owner);
		rows.joinAsOwner(studyId, owner, NOV_1);
		return studyId;
	}

	/** 그만하기로 한 멤버. SQL은 DB의 지금 시각으로 아직 멤버인지 봐서, 마지막 날을 먼 앞날로 둔다. */
	private void stop(long membershipId) {
		jdbc.sql("update studybot.memberships set last_day = date '2099-01-01', left_at = '2099-01-02T00:00:00Z' where id = :id")
			.param("id", membershipId)
			.update();
	}

	private long insertInvitation(long studyId, long createdBy, @Nullable Instant revokedAt) {
		return jdbc.sql("""
				insert into studybot.invitations (study_id, token_hash, expires_at, max_uses, revoked_at, created_by, created_at)
				values (:studyId, sha256(convert_to(:token, 'UTF8')), :expiresAt, 10, :revokedAt, :createdBy, :createdAt)
				returning id
				""")
			.param("studyId", studyId)
			.param("token", UUID.randomUUID().toString())
			.param("expiresAt", Timestamp.from(DELETED_AT))
			.param("revokedAt", revokedAt == null ? null : Timestamp.from(revokedAt), Types.TIMESTAMP)
			.param("createdBy", createdBy)
			.param("createdAt", Timestamp.from(CREATED_AT))
			.query(Long.class)
			.single();
	}

	private long insertDay(long studyId, long userId, LocalDate day, String result) {
		rows.putMemberDay(studyId, userId, day, 1, result, null);
		return jdbc
			.sql("select id from studybot.member_days where study_id = :studyId and user_id = :userId and study_day = :day")
			.param("studyId", studyId)
			.param("userId", userId)
			.param("day", day)
			.query(Long.class)
			.single();
	}

	private long insertSelfReport(long studyId, long userId, LocalDate day, String problemNo, @Nullable Long decidedBy) {
		return jdbc.sql("""
				insert into studybot.self_reports (study_id, user_id, study_day, platform, problem_no, evidence_url, memo, status,
					solve_record_id, decided_by, decided_at, created_at)
				values (:studyId, :userId, :day, 'BOJ', :problemNo, 'https://example.com/restore-proof', '복원 메모', 'ACCEPTED',
					:solve, :decidedBy, case when cast(:decidedBy as bigint) is not null then cast(:at as timestamptz) end, :at)
				returning id
				""")
			.param("studyId", studyId)
			.param("userId", userId)
			.param("day", day)
			.param("problemNo", problemNo)
			.param("solve", rows.solve(userId, "BOJ", problemNo, seoul(day, 11, 0)))
			.param("decidedBy", decidedBy, Types.BIGINT)
			.param("at", Timestamp.from(CREATED_AT))
			.query(Long.class)
			.single();
	}

	private void insertAppeal(long studyId, String type, @Nullable Long selfReportId, long memberDayId, long requestedBy, long target,
			String status, @Nullable Long decidedBy) {
		jdbc.sql("""
				insert into studybot.appeals (study_id, type, self_report_id, member_day_id, requested_by, target_user_id, reason,
					evidence_url, status, owner_related, created_at, decided_by, decided_at)
				values (:studyId, :type, :selfReportId, :memberDayId, :requestedBy, :target, '복원 사유',
					'https://example.com/restore-evidence', :status, case when :status <> 'OPEN' then false end, :at, :decidedBy,
					case when :status <> 'OPEN' then cast(:at as timestamptz) end)
				""")
			.param("studyId", studyId)
			.param("type", type)
			.param("selfReportId", selfReportId, Types.BIGINT)
			.param("memberDayId", memberDayId)
			.param("requestedBy", requestedBy)
			.param("target", target)
			.param("status", status)
			.param("decidedBy", decidedBy, Types.BIGINT)
			.param("at", Timestamp.from(CREATED_AT))
			.update();
	}

	private void insertLedger(long studyId, long seasonId, long userId, long createdBy, int amount, String memo) {
		jdbc.sql("""
				insert into studybot.penalty_ledger (study_id, season_id, user_id, entry_type, amount, memo, created_by, created_at,
					idempotency_key)
				values (:studyId, :seasonId, :userId, 'PAYMENT', :amount, :memo, :createdBy, :at, :key)
				""")
			.param("studyId", studyId)
			.param("seasonId", seasonId)
			.param("userId", userId)
			.param("amount", amount)
			.param("memo", memo)
			.param("createdBy", createdBy)
			.param("at", Timestamp.from(CREATED_AT))
			.param("key", UUID.randomUUID().toString())
			.update();
	}

	/** {@code users}를 가리키는 외래 키의 열 전부 ({@code 테이블.열}). */
	private List<String> columnsPointingAtUsers() {
		List<String> columns = jdbc.sql("""
				select c.relname || '.' || a.attname
				from pg_constraint k
				join pg_class c on c.oid = k.conrelid
				join pg_attribute a on a.attrelid = k.conrelid and a.attnum = k.conkey[1]
				where k.contype = 'f' and k.confrelid = 'studybot.users'::regclass
				order by 1
				""").query(String.class).list();
		assertThat(columns).contains("memberships.user_id", "appeals.target_user_id");
		return columns;
	}

	private void backUpAndRestore() throws Exception {
		String database = postgres.getDatabaseName();
		// deploy/scripts/backup.sh와 같은 옵션이다. 역할과 권한은 DeployDbRolesIntegrationTest가 본다.
		run("pg_dump", "-U", postgres.getUsername(), "-d", database, "--format=custom", "--schema=studybot", "--no-owner",
				"--no-privileges", "--file=" + DUMP);
		run("createdb", "-U", postgres.getUsername(), RESTORED);
		run("pg_restore", "-U", postgres.getUsername(), "-d", RESTORED, "--no-owner", "--no-privileges", "--exit-on-error",
				DUMP);
	}

	/** 목록의 한 줄: 사용자 ID, 가입 시각, 삭제 시각. */
	private static String listed(long userId, Instant createdAt, Instant deletedAt) {
		return userId + "," + createdAt + "," + deletedAt + "\n";
	}

	private Instant createdAt(long userId) {
		return jdbc.sql("select created_at from studybot.users where id = :id")
			.param("id", userId)
			.query(Timestamp.class)
			.single()
			.toInstant();
	}

	private void writeList(String csv) {
		postgres.copyFileToContainer(Transferable.of(csv), LIST);
	}

	private String eraseDeletedAccounts() throws Exception {
		return run("psql", "-U", postgres.getUsername(), "-d", RESTORED, "-v", "ON_ERROR_STOP=1", "-f",
				"/deploy-db/accounts-erase-deleted-after-backup.sql");
	}

	private String run(String... command) throws Exception {
		ExecResult result = postgres.execInContainer(command);
		assertThat(result.getExitCode()).as("%s: %s", command[0], result.getStderr()).isZero();
		return result.getStdout();
	}

	/** 행이 다른 테이블만 모은다. */
	private Map<String, Difference> differences() {
		Map<String, Difference> differences = new TreeMap<>();
		for (String table : jdbc.sql("select tablename from pg_tables where schemaname = 'studybot' order by 1")
			.query(String.class)
			.list()) {
			List<String> onlyApp = new ArrayList<>(tableRows(jdbc, table));
			List<String> onlyRestored = new ArrayList<>(tableRows(restored, table));
			List<String> app = List.copyOf(onlyApp);
			onlyApp.removeAll(onlyRestored);
			onlyRestored.removeAll(app);
			if (!onlyApp.isEmpty() || !onlyRestored.isEmpty()) {
				differences.put(table, new Difference(onlyApp, onlyRestored));
			}
		}
		return differences;
	}

	private static List<String> tableRows(JdbcClient database, String table) {
		return database.sql("select to_jsonb(t)::text from studybot." + table + " t order by 1").query(String.class).list();
	}

	private Owner ownerOf(long studyId) {
		return restored.sql("""
				select s.owner_id, s.status, (select m.user_id from studybot.memberships m
					where m.study_id = s.id and m.role = 'OWNER' and m.left_at is null) as active_owner
				from studybot.studies s where s.id = :id
				""")
			.param("id", studyId)
			.query((rs, rowNum) -> new Owner(rs.getLong("owner_id"), rs.getString("status"),
					(Long) rs.getObject("active_owner")))
			.single();
	}

	private Instant revokedAt(long invitationId) {
		return restored.sql("select revoked_at from studybot.invitations where id = :id")
			.param("id", invitationId)
			.query(Timestamp.class)
			.single()
			.toInstant();
	}

	private @Nullable Instant deletedAt(long userId) {
		return restored.sql("select deleted_at from studybot.users where id = :id")
			.param("id", userId)
			.query((rs, rowNum) -> rs.getTimestamp(1) == null ? List.<Instant>of() : List.of(rs.getTimestamp(1).toInstant()))
			.single()
			.stream()
			.findFirst()
			.orElse(null);
	}

	private record Difference(List<String> onlyApp, List<String> onlyRestored) {
	}

	private record Owner(long ownerId, String status, @Nullable Long activeOwner) {
	}

}
