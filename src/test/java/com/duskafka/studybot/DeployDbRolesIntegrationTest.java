package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.github.GithubApiStub;
import com.duskafka.studybot.github.GithubAppTestKeys;
import com.duskafka.studybot.notification.DiscordStub;
import com.duskafka.studybot.notification.DiscordTestKeys;
import com.duskafka.studybot.notification.WebPushTestKeys;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * 운영 DB 역할 셋({@code deploy/db/roles.sql}, {@code deploy/db/schema.sql})이 마이그레이션·앱·백업 권한을 나누고,
 * 백업이 그 권한 그대로 복원된다 (S17 만들 것 2·6·7, infra.md 9.4 'DB 역할 분리', 결정 제안서 004 '적용 방법',
 * {@code docs/ops/runbooks/restore.md}).
 *
 * <p>운영(Supabase)처럼 슈퍼유저가 아닌 관리 계정(CREATEROLE, DB에 CREATE 권한)으로 roles.sql을 그대로 돌리고,
 * 앱을 운영과 같은 계정 나눔으로 띄운다: Flyway는 studybot_migrator, 앱은 studybot_app
 * ({@code deploy/env/app.env.example}의 {@code SPRING_FLYWAY_USER}와 {@code SPRING_DATASOURCE_USERNAME}).
 * 새 마이그레이션이 만드는 테이블에도 앱·백업 권한이 따라오는지(기본 권한) 이 테스트가 계속 지킨다.
 * 앱 컨텍스트가 DB 계정 설정에 따라 달라서 {@link IntegrationTest} 컨텍스트를 쓰지 않고 {@code SessionRestartTest}처럼 직접 띄운다.
 */
class DeployDbRolesIntegrationTest {

	private static final String DATABASE = "studybot";

	private static final String RESTORE_DATABASE = "studybot_restore";

	private static final String ADMIN = "studybot_admin";

	private static final String MIGRATOR = "studybot_migrator";

	private static final String APP = "studybot_app";

	private static final String BACKUP = "studybot_backup";

	// 테스트 컨테이너 안에서만 쓰는 값이다. roles.sql은 비밀번호를 넣지 않고, 운영에서는 사람이 psql \password로 넣는다
	// (roles.sql 머리말, deploy/README.md 'DB 역할'). 테스트는 같은 관리 계정 권한으로 ALTER ROLE을 쓴다.
	private static final String MIGRATOR_PASSWORD = "s17-migrator-test";

	private static final String APP_PASSWORD = "s17-app-test";

	private static final String BACKUP_PASSWORD = "s17-backup-test";

	private static final String INSUFFICIENT_PRIVILEGE = "42501";

	/** 추가만 하는 원장 테이블 (S20). */
	private static final String LEDGER = "penalty_ledger";

	/** 더하기만 하는 기록 테이블 (V25). 앱은 줄을 넣고 읽기만 한다 (V26). */
	private static final List<String> RECORDS = List.of("study_rule_changes", "study_owner_changes");

	/** Flyway가 적용한 마이그레이션의 이력. 앱 계정은 읽기만 한다 (V26). */
	private static final String FLYWAY_HISTORY = "flyway_schema_history";

	/** 권한 쿼리에서 규칙·방장 기록과 Flyway 이력의 회수한 쓰기를 고르는 조건. 복구 런북의 확인 쿼리와 같다. */
	private static final String REVOKED_RECORD_WRITES = "(t.tablename in ('study_rule_changes', 'study_owner_changes')"
			+ " and p in ('UPDATE','DELETE') or t.tablename = 'flyway_schema_history' and p <> 'SELECT')";

	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:17"))
		.withDatabaseName(DATABASE)
		.withCopyFileToContainer(MountableFile.forHostPath(Path.of("deploy", "db", "roles.sql")), "/deploy-db/roles.sql")
		.withCopyFileToContainer(MountableFile.forHostPath(Path.of("deploy", "db", "schema.sql")), "/deploy-db/schema.sql")
		.withCopyFileToContainer(MountableFile.forHostPath(Path.of("deploy", "db", "ledger-revoke.sql")),
				"/deploy-db/ledger-revoke.sql")
		.withCopyFileToContainer(MountableFile.forHostPath(Path.of("deploy", "db", "ledger-erase-memos.sql")),
				"/deploy-db/ledger-erase-memos.sql")
		// 다른 SQL 파일을 불러서 폴더째 둔다
		.withCopyFileToContainer(MountableFile.forHostPath(Path.of("deploy", "db")), "/deploy-db-all");

	private static ConfigurableApplicationContext application;

	@BeforeAll
	static void applyRolesAndStartApplication() throws Exception {
		POSTGRES.start();
		// Supabase의 postgres 계정처럼 슈퍼유저가 아닌 관리 계정. roles.sql에 필요한 것만 준다.
		psqlAsSuperuser(DATABASE,
				"CREATE ROLE " + ADMIN + " LOGIN CREATEROLE; GRANT CREATE ON DATABASE " + DATABASE + " TO " + ADMIN);
		ExecResult roles = POSTGRES.execInContainer("psql", "-U", ADMIN, "-d", DATABASE, "-v", "ON_ERROR_STOP=1", "-f",
				"/deploy-db/roles.sql");
		assertThat(roles.getExitCode()).as("roles.sql 실행: %s", roles.getStderr()).isZero();
		// 비밀번호는 SQL 문장이나 명령 인자로 서버에 가지 않게 roles.sql에 넣지 않는다 (infra.md 9.6 '로그에 비밀 없음').
		assertThat(psqlValue(DATABASE,
				"select count(*) from pg_authid where rolname in ('" + MIGRATOR + "', '" + APP + "', '" + BACKUP
						+ "') and rolpassword is not null"))
			.as("roles.sql이 넣은 비밀번호")
			.isEqualTo("0");
		setPasswordAsAdmin(MIGRATOR, MIGRATOR_PASSWORD);
		setPasswordAsAdmin(APP, APP_PASSWORD);
		setPasswordAsAdmin(BACKUP, BACKUP_PASSWORD);
		application = startApplication();
	}

	@AfterAll
	static void stopApplicationAndDatabase() {
		if (application != null) {
			application.close();
		}
		POSTGRES.stop();
	}

	@Test
	@DisplayName("S17: Flyway는 마이그레이션 계정으로 돌고, studybot 스키마의 테이블은 모두 그 계정이 소유한다")
	void migrationsRunAsMigrator() throws SQLException {
		assertThat(strings("select distinct tableowner from pg_tables where schemaname = 'studybot'"))
			.containsExactly(MIGRATOR);
		assertThat(strings("select tablename from pg_tables where schemaname = 'studybot'")).contains("users",
				"spring_session", "flyway_schema_history");
		assertThat(strings("select distinct installed_by from studybot.flyway_schema_history")).containsExactly(MIGRATOR);
		assertThat(strings("select relname from pg_class c join pg_namespace n on n.oid = c.relnamespace "
				+ "where n.nspname = 'studybot' and pg_get_userbyid(c.relowner) <> '" + MIGRATOR + "'"))
			.as("마이그레이션 계정이 아닌 계정이 소유한 테이블·시퀀스·인덱스")
			.isEmpty();
	}

	@Test
	// S20에서 원장만 예외로 기대값을 바꿨다: 앱 계정에는 penalty_ledger의 UPDATE·DELETE가 없다 (infra.md 9.4, 사람이 승인함 2026-12-21 S20
	// 세션 "마이그레이션 + 테스트 수정 승인").
	// S17 후속에서 예외를 더했다: 규칙·방장 기록의 UPDATE·DELETE와 Flyway 이력의 쓰기가 없다 (사람이 승인함 2026-12-27 "여덟가지를 추천대로 해").
	@DisplayName("S17·S20: 앱 계정은 모든 테이블을 조회·쓰기하고 시퀀스를 쓸 수 있다. 원장과 기록은 고치거나 지우지 못하고 Flyway 이력은 읽기만 한다 (새 마이그레이션도 기본 권한으로 따라온다)")
	void appRoleCanReadAndWriteEveryTable() throws SQLException {
		assertThat(tablesMissing(APP, "SELECT", "INSERT", "UPDATE", "DELETE")).containsExactlyInAnyOrder(
				LEDGER + ":UPDATE", LEDGER + ":DELETE", "study_rule_changes:UPDATE", "study_rule_changes:DELETE",
				"study_owner_changes:UPDATE", "study_owner_changes:DELETE", FLYWAY_HISTORY + ":INSERT",
				FLYWAY_HISTORY + ":UPDATE", FLYWAY_HISTORY + ":DELETE");
		assertThat(strings("select sequencename from pg_sequences where schemaname = 'studybot'")).isNotEmpty();
		assertThat(sequencesMissing(APP, "USAGE", "SELECT")).isEmpty();

		execute(APP, APP_PASSWORD, "insert into studybot.users (github_id, github_login, created_at) "
				+ "values (9170001, 's17-app-role', now())");
		execute(APP, APP_PASSWORD, "update studybot.users set github_login = 's17-app-role-2' where github_id = 9170001");
		execute(APP, APP_PASSWORD, "delete from studybot.users where github_id = 9170001");
	}

	@Test
	@DisplayName("S20: 앱 계정으로 원장 줄을 넣고 읽을 수 있지만, 고치거나 지우거나 비우면 DB가 거절한다. 메모 열만 바꿀 수 있다 (계정 삭제)")
	void appRoleCannotChangeLedgerEntries() throws SQLException {
		String key = "s20-app-role";
		execute(MIGRATOR, MIGRATOR_PASSWORD, """
				with u as (insert into studybot.users (github_id, github_login, created_at)
						values (9200001, 's20-ledger', now()) returning id),
					s as (insert into studybot.studies (name, mode, owner_id, timezone, status, created_at)
						select 'S20', 'SOLO', id, 'Asia/Seoul', 'ACTIVE', now() from u returning id)
				insert into studybot.seasons (study_id, seq, start_day, end_day, status, created_at)
				select id, 1, date '2026-11-01', date '2026-11-28', 'ACTIVE', now() from s
				""");
		try {
			// 앱이 쓰는 것과 같은 모양이다: 같은 키면 넣지 않는다.
			String insert = """
					insert into studybot.penalty_ledger (study_id, season_id, user_id, entry_type, amount, created_by, created_at,
						idempotency_key)
					select s.id, n.id, s.owner_id, 'PAYMENT', 1000, s.owner_id, now(), '%s'
					from studybot.studies s join studybot.seasons n on n.study_id = s.id
					where s.owner_id = (select id from studybot.users where github_id = 9200001)
					on conflict (idempotency_key) do nothing
					""".formatted(key);
			execute(APP, APP_PASSWORD, insert);
			execute(APP, APP_PASSWORD, insert);
			assertThat(strings("select amount from studybot.penalty_ledger where idempotency_key = '" + key + "'"))
				.containsExactly("1000");
			execute(APP, APP_PASSWORD, "select count(*) from studybot.penalty_ledger");

			assertInsufficientPrivilege(APP, APP_PASSWORD, "update studybot.penalty_ledger set amount = 1");
			assertInsufficientPrivilege(APP, APP_PASSWORD, "update studybot.penalty_ledger set memo = null, user_id = user_id");
			assertThat(strings(ledgerPrivilegeGapsQuery())).containsExactly("0");
			// 계정 삭제가 당사자 줄의 메모를 지운다 (사람이 정함 2026-12-22 S20 세션 "메모 칸만 지우기").
			execute(APP, APP_PASSWORD, "update studybot.penalty_ledger set memo = null where idempotency_key = '" + key + "'");
			assertInsufficientPrivilege(APP, APP_PASSWORD, "delete from studybot.penalty_ledger");
			assertInsufficientPrivilege(APP, APP_PASSWORD, "truncate studybot.penalty_ledger");
		}
		finally {
			execute(MIGRATOR, MIGRATOR_PASSWORD, "delete from studybot.penalty_ledger where idempotency_key = '" + key + "'");
			execute(MIGRATOR, MIGRATOR_PASSWORD, "delete from studybot.seasons where study_id in (select id from studybot.studies "
					+ "where owner_id = (select id from studybot.users where github_id = 9200001))");
			execute(MIGRATOR, MIGRATOR_PASSWORD,
					"delete from studybot.studies where owner_id = (select id from studybot.users where github_id = 9200001)");
			execute(MIGRATOR, MIGRATOR_PASSWORD, "delete from studybot.users where github_id = 9200001");
		}
	}

	@Test
	@DisplayName("S17 후속: 앱 계정은 규칙·방장 기록에 줄을 넣고 읽을 수 있지만, 고치거나 지우거나 비우면 DB가 거절한다. Flyway 이력은 읽기만 한다")
	void appRoleCannotChangeRecordsOrMigrationHistory() throws SQLException {
		execute(MIGRATOR, MIGRATOR_PASSWORD, """
				with u as (insert into studybot.users (github_id, github_login, created_at)
						values (9260001, 's17-records-1', now()), (9260002, 's17-records-2', now()) returning id)
				insert into studybot.studies (name, mode, owner_id, timezone, status, created_at)
				select 'S17 기록', 'SOLO', min(id), 'Asia/Seoul', 'ACTIVE', now() from u
				""");
		try {
			execute(APP, APP_PASSWORD, """
					insert into studybot.study_rule_changes (study_id, changed_by, changed_at, rules)
					select id, owner_id, now(), '{}' from studybot.studies where name = 'S17 기록'
					""");
			execute(APP, APP_PASSWORD, """
					insert into studybot.study_owner_changes (study_id, from_user_id, to_user_id, changed_at)
					select s.id, s.owner_id, u.id, now() from studybot.studies s, studybot.users u
					where s.name = 'S17 기록' and u.github_id = 9260002
					""");
			for (String table : RECORDS) {
				execute(APP, APP_PASSWORD, "select count(*) from studybot." + table);
				assertInsufficientPrivilege(APP, APP_PASSWORD, "update studybot." + table + " set changed_at = now()");
				assertInsufficientPrivilege(APP, APP_PASSWORD, "delete from studybot." + table);
				assertInsufficientPrivilege(APP, APP_PASSWORD, "truncate studybot." + table);
			}

			execute(APP, APP_PASSWORD, "select count(*) from studybot.flyway_schema_history");
			assertInsufficientPrivilege(APP, APP_PASSWORD, "update studybot.flyway_schema_history set checksum = 0");
			assertInsufficientPrivilege(APP, APP_PASSWORD, "delete from studybot.flyway_schema_history");
			assertInsufficientPrivilege(APP, APP_PASSWORD, "truncate studybot.flyway_schema_history");
			assertInsufficientPrivilege(APP, APP_PASSWORD, """
					insert into studybot.flyway_schema_history (installed_rank, description, type, script, installed_by,
						execution_time, success)
					values (9999, 's17', 'SQL', 's17.sql', 's17', 0, true)
					""");
		}
		finally {
			String study = "(select id from studybot.studies where name = 'S17 기록')";
			for (String table : RECORDS) {
				execute(MIGRATOR, MIGRATOR_PASSWORD, "delete from studybot." + table + " where study_id = " + study);
			}
			execute(MIGRATOR, MIGRATOR_PASSWORD, "delete from studybot.studies where name = 'S17 기록'");
			execute(MIGRATOR, MIGRATOR_PASSWORD, "delete from studybot.users where github_id in (9260001, 9260002)");
		}
	}

	@Test
	@DisplayName("S17: 앱 계정은 테이블을 만들거나 바꾸거나 지우지 못한다")
	void appRoleCannotChangeSchema() {
		assertInsufficientPrivilege(APP, APP_PASSWORD, "create table studybot.s17_probe (id int)");
		assertInsufficientPrivilege(APP, APP_PASSWORD, "create table public.s17_probe (id int)");
		assertInsufficientPrivilege(APP, APP_PASSWORD, "alter table studybot.users add column s17_probe int");
		assertInsufficientPrivilege(APP, APP_PASSWORD, "drop table studybot.users");
		assertInsufficientPrivilege(APP, APP_PASSWORD, "truncate studybot.users");
	}

	@Test
	@DisplayName("S17: 백업 계정은 조회만 하고, pg_dump로 studybot 스키마를 덤프할 수 있다")
	void backupRoleIsReadOnlyAndCanDump() throws Exception {
		assertThat(tablesMissing(BACKUP, "SELECT")).isEmpty();
		assertThat(sequencesMissing(BACKUP, "SELECT")).isEmpty();
		for (String privilege : List.of("INSERT", "UPDATE", "DELETE", "TRUNCATE")) {
			assertThat(tablesHaving(BACKUP, privilege)).as("백업 계정의 %s 권한", privilege).isEmpty();
		}
		assertInsufficientPrivilege(BACKUP, BACKUP_PASSWORD,
				"insert into studybot.users (github_id, github_login, created_at) values (9170002, 's17-backup', now())");

		// 백업 스크립트(deploy/scripts/backup.sh)와 같은 옵션이다.
		ExecResult dump = POSTGRES.execInContainer("pg_dump", "-U", BACKUP, "-d", DATABASE, "--format=custom",
				"--schema=studybot", "--no-owner", "--no-privileges", "--file=/tmp/s17-backup.dump");
		assertThat(dump.getExitCode()).as("pg_dump: %s", dump.getStderr()).isZero();
		ExecResult list = POSTGRES.execInContainer("pg_restore", "--list", "/tmp/s17-backup.dump");
		assertThat(list.getStdout()).contains("TABLE DATA studybot users", "TABLE DATA studybot flyway_schema_history");
	}

	@Test
	@DisplayName("S17: 마이그레이션 계정이 새로 만든 테이블에도 앱의 쓰기와 백업의 조회 권한이 따라온다 (기본 권한)")
	void newMigratorTablesInheritPrivileges() throws SQLException {
		execute(MIGRATOR, MIGRATOR_PASSWORD,
				"create table studybot.s17_future_table (id bigint generated always as identity primary key, note text)");
		try {
			execute(APP, APP_PASSWORD, "insert into studybot.s17_future_table (note) values ('app')");
			execute(APP, APP_PASSWORD, "update studybot.s17_future_table set note = 'app-2'");
			execute(BACKUP, BACKUP_PASSWORD, "select count(*) from studybot.s17_future_table");
			assertInsufficientPrivilege(BACKUP, BACKUP_PASSWORD,
					"insert into studybot.s17_future_table (note) values ('backup')");
			execute(APP, APP_PASSWORD, "delete from studybot.s17_future_table");
		}
		finally {
			execute(MIGRATOR, MIGRATOR_PASSWORD, "drop table studybot.s17_future_table");
		}
	}

	@Test
	// S17 후속에서 규칙·방장 기록과 Flyway 이력도 같은 방법으로 확인한다 (사람이 승인함 2026-12-27 "여덟가지를 추천대로 해").
	// S20에서 원장만 예외로 권한 확인을 바꿨다 (사람이 승인함 2026-12-21 S20 세션 "마이그레이션 + 테스트 수정 승인"). 복원은 --no-privileges라
	// 원장에도 기본 권한(UPDATE·DELETE 포함)이 다시 붙고, 런북이 ledger-revoke.sql로 다시 회수한다.
	@DisplayName("S17·S20: 백업 덤프를 schema.sql로 만든 빈 스키마에 복원하고 원장 권한을 다시 회수하면 데이터·소유자·권한이 그대로다 (복구 런북)")
	void backupRestoresIntoFreshSchemaWithSamePrivileges() throws Exception {
		execute(APP, APP_PASSWORD, "insert into studybot.users (github_id, github_login, created_at) "
				+ "values (9170003, 's17-restore', now())");
		try {
			ExecResult dump = POSTGRES.execInContainer("pg_dump", "-U", BACKUP, "-d", DATABASE, "--format=custom",
					"--schema=studybot", "--no-owner", "--no-privileges", "--file=/tmp/s17-restore.dump");
			assertThat(dump.getExitCode()).as("pg_dump: %s", dump.getStderr()).isZero();

			// 운영 복구에서는 마이그레이션 계정이 스키마를 지운 뒤 같은 DB에서 한다. 여기서는 떠 있는 앱을 건드리지 않게 새 DB에서 한다.
			psqlAsSuperuser(DATABASE, "CREATE DATABASE " + RESTORE_DATABASE);
			psqlAsSuperuser(DATABASE, "GRANT CREATE ON DATABASE " + RESTORE_DATABASE + " TO " + ADMIN);
			ExecResult schema = POSTGRES.execInContainer("psql", "-U", ADMIN, "-d", RESTORE_DATABASE, "-v",
					"ON_ERROR_STOP=1", "-f", "/deploy-db/schema.sql");
			assertThat(schema.getExitCode()).as("schema.sql: %s", schema.getStderr()).isZero();

			// 런북과 같은 명령: 스키마 항목은 schema.sql이 만들었으니 빼고, 마이그레이션 계정으로 복원한다.
			ExecResult restore = POSTGRES.execInContainer("sh", "-c",
					"pg_restore --list /tmp/s17-restore.dump | grep -v ' SCHEMA - studybot ' > /tmp/s17-restore.list"
							+ " && pg_restore --use-list=/tmp/s17-restore.list --no-owner --no-privileges --exit-on-error"
							+ " -U " + MIGRATOR + " -d " + RESTORE_DATABASE + " /tmp/s17-restore.dump");
			assertThat(restore.getExitCode()).as("pg_restore: %s", restore.getStderr()).isZero();

			String tables = "select string_agg(tablename, ',' order by tablename) from pg_tables where schemaname = 'studybot'";
			assertThat(psqlValue(RESTORE_DATABASE, tables)).isEqualTo(psqlValue(DATABASE, tables));
			assertThat(psqlValue(RESTORE_DATABASE, "select github_login from studybot.users where github_id = 9170003"))
				.isEqualTo("s17-restore");
			assertThat(psqlValue(RESTORE_DATABASE, "select count(*) from studybot.flyway_schema_history"))
				.isEqualTo(psqlValue(DATABASE, "select count(*) from studybot.flyway_schema_history"));
			assertThat(psqlValue(RESTORE_DATABASE, "select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace "
					+ "where n.nspname = 'studybot' and pg_get_userbyid(c.relowner) <> '" + MIGRATOR + "'"))
				.as("마이그레이션 계정이 아닌 계정이 소유한 객체 수")
				.isEqualTo("0");
			assertThat(psqlValue(RESTORE_DATABASE, ledgerMutationPrivilegesQuery())).as("복원 직후에는 원장에 UPDATE·DELETE가 다시 붙는다")
				.isEqualTo("2");
			assertThat(psqlValue(RESTORE_DATABASE, recordMutationPrivilegesQuery()))
				.as("복원 직후에는 기록 둘의 UPDATE·DELETE와 Flyway 이력의 쓰기 셋이 다시 붙는다")
				.isEqualTo("7");

			// 런북 '원장 권한 다시 회수': 마이그레이션 계정으로 돌린다. 두 번 돌려도 된다.
			for (int i = 0; i < 2; i++) {
				ExecResult revoke = POSTGRES.execInContainer("psql", "-U", MIGRATOR, "-d", RESTORE_DATABASE, "-v",
						"ON_ERROR_STOP=1", "-f", "/deploy-db/ledger-revoke.sql");
				assertThat(revoke.getExitCode()).as("ledger-revoke.sql: %s", revoke.getStderr()).isZero();
			}
			// 이어서 계정을 삭제한 사람의 메모를 지운다. 무엇을 지우는지는 LedgerAccountDeletionIntegrationTest가 본다.
			ExecResult erase = POSTGRES.execInContainer("psql", "-U", MIGRATOR, "-d", RESTORE_DATABASE, "-v",
					"ON_ERROR_STOP=1", "-f", "/deploy-db/ledger-erase-memos.sql");
			assertThat(erase.getExitCode()).as("ledger-erase-memos.sql: %s", erase.getStderr()).isZero();
			// 끝으로 백업 뒤에 삭제한 계정을 다시 지운다. 여기서는 마이그레이션 계정의 권한으로 되는지만 보고, 무엇을 지우는지는
			// DeployRestoreEraseIntegrationTest가 본다.
			ExecResult eraseAccounts = POSTGRES.execInContainer("sh", "-c",
					"psql -U " + MIGRATOR + " -d " + RESTORE_DATABASE + " -At -c \"select id || ',' || created_at || ',' || now() from studybot.users"
							+ " where github_id = 9170003\" > /deleted-accounts.csv && psql -U " + MIGRATOR + " -d "
							+ RESTORE_DATABASE + " -v ON_ERROR_STOP=1 -f /deploy-db-all/accounts-erase-deleted-after-backup.sql");
			assertThat(eraseAccounts.getExitCode()).as("accounts-erase-deleted-after-backup.sql: %s", eraseAccounts.getStderr())
				.isZero();
			assertThat(psqlValue(RESTORE_DATABASE, "select count(*) from studybot.users where github_id = 9170003")).isEqualTo("0");
			assertThat(psqlValue(RESTORE_DATABASE, ledgerMutationPrivilegesQuery())).as("원장에 남은 UPDATE·DELETE 권한")
				.isEqualTo("0");
			assertThat(psqlValue(RESTORE_DATABASE, ledgerPrivilegeGapsQuery())).as("메모 열의 UPDATE만 남는다").isEqualTo("0");
			assertThat(psqlValue(RESTORE_DATABASE, recordMutationPrivilegesQuery())).as("기록과 Flyway 이력에 남은 쓰기 권한")
				.isEqualTo("0");
			assertThat(psqlValue(RESTORE_DATABASE, privilegeGapsQuery())).as("복원한 DB의 권한 빈틈 (일부러 회수한 것은 뺌)")
				.isEqualTo("0");
		}
		finally {
			execute(APP, APP_PASSWORD, "delete from studybot.users where github_id = 9170003");
		}
	}

	private static ConfigurableApplicationContext startApplication() {
		Map<String, Object> properties = new HashMap<>();
		properties.put("server.port", "0");
		properties.put("spring.datasource.url", POSTGRES.getJdbcUrl());
		properties.put("spring.datasource.username", APP);
		properties.put("spring.datasource.password", APP_PASSWORD);
		properties.put("spring.flyway.user", MIGRATOR);
		properties.put("spring.flyway.password", MIGRATOR_PASSWORD);
		// 앱이 뜨는 데 필요한 키와 GitHub API 주소는 SessionRestartTest와 같은 테스트 값이다.
		return new SpringApplicationBuilder(StudybotApplication.class).properties(properties)
			.run("--studybot.github.app.private-key-path=" + GithubAppTestKeys.pkcs1PemFile(),
					"--studybot.github.app.api-base-url=" + GithubApiStub.baseUrl(),
					"--studybot.webpush.vapid.public-key=" + WebPushTestKeys.vapidPublicKeyBase64Url(),
					"--studybot.webpush.vapid.private-key=" + WebPushTestKeys.vapidPrivateKeyBase64Url(),
					"--studybot.discord.encryption.key=" + DiscordTestKeys.current(),
					"--studybot.ops.discord.webhook-url=" + DiscordStub.opsWebhook().officialUrl());
	}

	/** 운영에서 관리 계정이 psql {@code \password}로 하는 일. 역할을 만든 관리 계정 권한으로 비밀번호를 넣는다. */
	private static void setPasswordAsAdmin(String role, String password) throws Exception {
		ExecResult result = POSTGRES.execInContainer("psql", "-U", ADMIN, "-d", DATABASE, "-v", "ON_ERROR_STOP=1", "-c",
				"ALTER ROLE " + role + " PASSWORD '" + password + "'");
		assertThat(result.getExitCode()).as("%s 비밀번호: %s", role, result.getStderr()).isZero();
	}

	private static void psqlAsSuperuser(String database, String sql) throws Exception {
		ExecResult result = POSTGRES.execInContainer("psql", "-U", POSTGRES.getUsername(), "-d", database, "-v",
				"ON_ERROR_STOP=1", "-c", sql);
		assertThat(result.getExitCode()).as("psql: %s", result.getStderr()).isZero();
	}

	private static String psqlValue(String database, String sql) throws Exception {
		ExecResult result = POSTGRES.execInContainer("psql", "-U", POSTGRES.getUsername(), "-d", database, "-v",
				"ON_ERROR_STOP=1", "-At", "-c", sql);
		assertThat(result.getExitCode()).as("psql: %s", result.getStderr()).isZero();
		return result.getStdout().strip();
	}

	/** 앱 계정의 원장 권한 가운데 어긋난 것의 수: DELETE가 있거나, 메모가 아닌 열을 고칠 수 있거나, 메모 열을 고칠 수 없음. 복구 런북의 확인 쿼리와 같다. */
	private static String ledgerPrivilegeGapsQuery() {
		return "select (select count(*) from pg_attribute a where a.attrelid = to_regclass('studybot." + LEDGER + "')"
				+ " and a.attnum > 0 and not a.attisdropped and has_column_privilege('" + APP
				+ "', a.attrelid, a.attnum, 'UPDATE') <> (a.attname = 'memo'))"
				+ " + (select count(*) from pg_tables t where t.schemaname = 'studybot' and t.tablename = '" + LEDGER
				+ "' and has_table_privilege('" + APP + "', format('%I.%I', t.schemaname, t.tablename), 'DELETE'))";
	}

	/** 앱 계정이 원장 테이블 전체에 가진 UPDATE·DELETE 권한의 수. 0이어야 한다 (infra.md 9.4). */
	private static String ledgerMutationPrivilegesQuery() {
		return "select count(*) from unnest(array['UPDATE','DELETE']) p where has_table_privilege('" + APP
				+ "', 'studybot." + LEDGER + "', p)";
	}

	/** 앱 계정이 규칙·방장 기록에 가진 UPDATE·DELETE와 Flyway 이력에 가진 쓰기 권한의 수. 0이어야 한다. 복구 런북의 확인 쿼리와 같다. */
	private static String recordMutationPrivilegesQuery() {
		return "select count(*) from pg_tables t, unnest(array['INSERT','UPDATE','DELETE']) p where t.schemaname = 'studybot' and "
				+ REVOKED_RECORD_WRITES + " and has_table_privilege('" + APP
				+ "', format('%I.%I', t.schemaname, t.tablename), p)";
	}

	/** 앱의 테이블 쓰기(일부러 회수한 것은 뺌)·시퀀스 사용, 백업의 조회 가운데 빠진 권한의 수. 복구 런북의 확인 쿼리와 같다. */
	private static String privilegeGapsQuery() {
		return "select (select count(*) from pg_tables t, unnest(array['SELECT','INSERT','UPDATE','DELETE']) p "
				+ "where t.schemaname = 'studybot' and not (t.tablename = '" + LEDGER + "' and p in ('UPDATE','DELETE'))"
				+ " and not " + REVOKED_RECORD_WRITES
				+ " and not has_table_privilege('" + APP + "', format('%I.%I', t.schemaname, t.tablename), p))"
				+ " + (select count(*) from pg_sequences s, unnest(array['USAGE','SELECT']) p "
				+ "where s.schemaname = 'studybot' and not has_sequence_privilege('" + APP
				+ "', format('%I.%I', s.schemaname, s.sequencename), p))"
				+ " + (select count(*) from pg_tables t where t.schemaname = 'studybot' and not has_table_privilege('"
				+ BACKUP + "', format('%I.%I', t.schemaname, t.tablename), 'SELECT'))"
				+ " + (select count(*) from pg_sequences s where s.schemaname = 'studybot' and not has_sequence_privilege('"
				+ BACKUP + "', format('%I.%I', s.schemaname, s.sequencename), 'SELECT'))";
	}

	/** 스키마 studybot의 테이블 가운데 role에게 privileges 중 하나라도 없는 것. */
	private static List<String> tablesMissing(String role, String... privileges) throws SQLException {
		List<String> missing = new ArrayList<>();
		for (String privilege : privileges) {
			for (String table : strings("select tablename from pg_tables where schemaname = 'studybot' "
					+ "and not has_table_privilege('" + role + "', format('%I.%I', schemaname, tablename), '" + privilege
					+ "')")) {
				missing.add(table + ":" + privilege);
			}
		}
		return missing;
	}

	private static List<String> tablesHaving(String role, String privilege) throws SQLException {
		return strings("select tablename from pg_tables where schemaname = 'studybot' and has_table_privilege('" + role
				+ "', format('%I.%I', schemaname, tablename), '" + privilege + "')");
	}

	private static List<String> sequencesMissing(String role, String... privileges) throws SQLException {
		List<String> missing = new ArrayList<>();
		for (String privilege : privileges) {
			for (String sequence : strings("select sequencename from pg_sequences where schemaname = 'studybot' "
					+ "and not has_sequence_privilege('" + role + "', format('%I.%I', schemaname, sequencename), '"
					+ privilege + "')")) {
				missing.add(sequence + ":" + privilege);
			}
		}
		return missing;
	}

	/** 카탈로그 조회는 테스트 컨테이너의 슈퍼유저로 한다. */
	private static List<String> strings(String sql) throws SQLException {
		try (Connection connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(),
				POSTGRES.getPassword()); Statement statement = connection.createStatement();
				ResultSet rows = statement.executeQuery(sql)) {
			List<String> values = new ArrayList<>();
			while (rows.next()) {
				values.add(rows.getString(1));
			}
			return values;
		}
	}

	private static void execute(String user, String password, String sql) throws SQLException {
		try (Connection connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), user, password);
				Statement statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}

	private static void assertInsufficientPrivilege(String user, String password, String sql) {
		assertThatThrownBy(() -> execute(user, password, sql)).as(sql)
			.isInstanceOfSatisfying(SQLException.class,
					error -> assertThat(error.getSQLState()).as(error.getMessage()).isEqualTo(INSUFFICIENT_PRIVILEGE));
	}

}
