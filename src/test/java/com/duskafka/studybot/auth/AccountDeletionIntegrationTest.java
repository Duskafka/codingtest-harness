package com.duskafka.studybot.auth;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.duskafka.studybot.ActiveDbConnections;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.github.GithubApiStub;
import com.duskafka.studybot.github.GithubConnectionRows;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.notification.NotificationSettingsRows;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * S15 계정 삭제 {@code DELETE /api/me} (5.16, T30, 결정 제안서 011). 개인정보는 지우거나 익명화하고, 판정(멤버 일)과 다른 멤버의 데이터는
 * 그대로 둔다. GitHub App 설치는 커밋 뒤 API로 지운다 ({@link GithubApiStub}).
 *
 * <p>테스트마다 사용자·스터디·설치를 새로 만든다. 설치 ID·레포 ID가 테스트마다 달라서 DB와 WireMock을 공유해도 섞이지 않는다.
 */
@IntegrationTest
class AccountDeletionIntegrationTest {

	private static final LocalDate NOV_18 = LocalDate.of(2026, 11, 18);

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	/** 11-20 정오(서울). 삭제 요청 시각. */
	private static final Instant NOV_20_NOON = seoul(NOV_20, 12, 0);

	private static final String ANONYMOUS_LOGIN = "탈퇴한 사용자";

	private static final String MANUAL_REMOVAL_URL = "https://github.com/settings/installations";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private DataSource dataSource;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch batch;

	private StudyDayRows rows;

	private GithubConnectionRows github;

	private NotificationRows notifications;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		github = new GithubConnectionRows(jdbc);
		notifications = new NotificationRows(jdbc);
		api = new TestApi(mvc, jdbc);
		clock.setInstant(NOV_20_NOON);
	}

	@Test
	@DisplayName("T30: 계정을 삭제하면 개인정보(GitHub ID·로그인명·프로필 사진, 푸시 구독, 연결 레포, 설치 행, 풀이 기록)가 지워지거나 익명화되고 판정 결과는 남는다")
	void t30DeletesPersonalDataAndKeepsJudgments() {
		long leaver = rows.newUser("t30-leaver");
		setAvatar(leaver, "https://avatars.example.com/u/t30");
		TestStudy study = rows.standardStudy(leaver);
		long stayer = rows.newUser("t30-stayer");
		rows.join(study.studyId(), stayer, NOV_1);
		rows.putMemberDay(study.studyId(), leaver, NOV_18, 1, "SUCCESS", null);
		rows.putMemberDay(study.studyId(), leaver, NOV_19, 0, "FAIL", null);
		rows.putMemberDay(study.studyId(), stayer, NOV_18, 1, "SUCCESS", null);
		long leaverSolve = rows.githubSolve(leaver, "BOJ", "1000", "A+B", seoul(NOV_18, 10, 0));
		rows.putCounted(study.studyId(), leaver, NOV_18, leaverSolve, "BOJ", "1000");
		rows.pendingSolve(leaver, seoul(NOV_19, 10, 0), "notes/memo.txt");
		long leaverReportSolve = rows.solve(leaver, "BOJ", "1001", seoul(NOV_20, 9, 0));
		insertSelfReport(study.studyId(), leaver, NOV_20, "1001", leaverReportSolve);
		long stayerSolve = rows.githubSolve(stayer, "BOJ", "1000", "A+B", seoul(NOV_18, 11, 0));
		rows.putCounted(study.studyId(), stayer, NOV_18, stayerSolve, "BOJ", "1000");
		long leaverInboxId = inboxOf(leaverSolve);
		insertSubscription(leaver);
		long stayerSubscription = insertSubscription(stayer);
		long leaverNotification = notifications.insertPending("REMINDER", study.studyId(), leaver, NOV_20, "{}",
				NOV_20_NOON, NOV_20_NOON.plusSeconds(3600));
		long stayerNotification = notifications.insertPending("REMINDER", study.studyId(), stayer, NOV_20, "{}",
				NOV_20_NOON, NOV_20_NOON.plusSeconds(3600));
		GithubConnectionRows.TestUser leaverAccount = account(leaver);
		long activeInstallation = github.insertLinkedInstallation(leaverAccount, NOV_20_NOON);
		long repoId = GithubConnectionRows.newRepoId();
		github.insertLink(leaverAccount, activeInstallation, repoId, "t30/algorithm", "ACTIVE", NOV_20_NOON);
		long deletedInstallation = GithubConnectionRows.newInstallationId();
		github.insertInstallation(deletedInstallation, leaver, leaverAccount.githubId(), "User",
				leaverAccount.githubId(), "DELETED", NOV_20_NOON.minusSeconds(86_400));
		github.insertLink(leaverAccount, deletedInstallation, GithubConnectionRows.newRepoId(), "t30/old", "INACTIVE",
				NOV_20_NOON.minusSeconds(86_400));
		insertSession(leaver);
		GithubApiStub.stubDeleteInstallation(activeInstallation, 202);

		MvcTestResult result = api.delete(leaver, "/api/me");

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode githubApp = TestApi.json(result).get("githubApp");
		assertThat(githubApp.get("result").asString()).isEqualTo("REMOVED");
		assertThat(githubApp.get("manualRemovalUrl").isNull()).isTrue();
		Map<String, Object> user = userRow(leaver);
		assertThat(user.get("github_id")).as("GitHub ID는 지운다").isNull();
		assertThat(user.get("github_login")).as("로그인명은 익명 값").isEqualTo(ANONYMOUS_LOGIN);
		assertThat(user.get("avatar_url")).as("프로필 사진은 지운다").isNull();
		assertThat(((Timestamp) user.get("deleted_at")).toInstant()).isEqualTo(NOV_20_NOON);
		assertThat(leftAt(study.membershipId())).as("모든 스터디에서 탈퇴").isEqualTo(NOV_20_NOON);
		assertThat(count("solve_records", leaver)).as("풀이 기록").isZero();
		assertThat(count("study_day_solves", leaver)).as("센 풀이").isZero();
		assertThat(count("self_reports", leaver)).as("수동 인증").isZero();
		assertThat(count("push_subscriptions", leaver)).as("푸시 구독").isZero();
		assertThat(notifications.byId(leaverNotification).status())
			.as("알림 기록은 남긴다 (지표 10.1, data-model '알림 테이블'. 지우는 것은 스펙 변경 제안)")
			.isEqualTo("PENDING");
		assertThat(count("linked_repositories", leaver)).as("연결 레포").isZero();
		assertThat(count("github_installations", leaver)).as("설치 행").isZero();
		assertThat(github.installation(activeInstallation)).isEmpty();
		assertThat(github.installation(deletedInstallation)).isEmpty();
		assertThat(sessionCount(leaver)).as("세션").isZero();
		assertThat(rows.memberDay(study.studyId(), leaver, NOV_18)).hasValueSatisfying(day -> {
			assertThat(day.result()).isEqualTo("SUCCESS");
			assertThat(day.solvedCount()).isEqualTo(1);
		});
		assertThat(rows.memberDay(study.studyId(), leaver, NOV_19)).hasValueSatisfying(
				day -> assertThat(day.result()).as("판정 결과는 익명으로 남는다").isEqualTo("FAIL"));
		assertThat(count("webhook_inbox", "id", leaverInboxId)).as("웹훅 원본 행은 14일 규칙대로 남는다").isOne();
		assertThat(count("solve_records", stayer)).as("다른 멤버의 풀이 기록").isOne();
		assertThat(count("study_day_solves", stayer)).isOne();
		assertThat(notifications.subscription(stayerSubscription)).isPresent();
		assertThat(notifications.byId(stayerNotification).status()).isEqualTo("PENDING");
		List<LoggedRequest> deleteRequests = GithubApiStub.deleteInstallationRequests(activeInstallation);
		assertThat(deleteRequests).as("설치 삭제는 한 번, App JWT로").hasSize(1);
		assertThat(deleteRequests.getFirst().getHeader("Authorization")).startsWith("Bearer ey");
		assertThat(GithubApiStub.deleteInstallationRequests(deletedInstallation)).as("이미 삭제된 설치는 부르지 않는다")
			.isEmpty();
	}

	@Test
	@DisplayName("S15 후속: 계정 삭제가 GitHub의 설치 삭제 답을 기다리는 동안 DB 연결을 잡지 않는다 (GitHub가 느려도 다른 요청이 연결을 기다리지 않게)")
	void doesNotHoldDbConnectionWhileWaitingForGithub() {
		long leaver = rows.newUser("waiting-leaver");
		long installation = github.insertLinkedInstallation(account(leaver), NOV_20_NOON);
		GithubApiStub.stubDeleteInstallation(installation, 202);
		ActiveDbConnections connections = new ActiveDbConnections(dataSource);
		GithubApiStub.beforeNextDeleteInstallationResponse(connections::record);

		assertThat(api.delete(leaver, "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(connections.fewest()).as("설치 삭제를 기다리는 동안 풀에서 빌려 간 연결 수").isZero();
	}

	@Test
	@DisplayName("T30: 계정을 삭제하면 개인 알림 설정(두 번째 알림, 방해 금지 시간)도 지워지고 다른 사람의 설정은 남는다 (S28)")
	void t30DeletesNotificationSettings() {
		long leaver = rows.newUser("t30-settings-leaver");
		long stayer = rows.newUser("t30-settings-stayer");
		TestStudy study = rows.standardStudy(leaver);
		rows.join(study.studyId(), stayer, NOV_1);
		NotificationSettingsRows settings = new NotificationSettingsRows(jdbc);
		for (long userId : new long[] { leaver, stayer }) {
			settings.secondReminder(userId, 60);
			settings.quietHours(userId, "23:00", "07:00");
		}

		assertThat(api.delete(leaver, "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(settings.of(leaver)).isEmpty();
		assertThat(settings.of(stayer)).isPresent();
	}

	@Test
	@DisplayName("S28: S28 이전 버전으로 되돌린 동안 계정을 삭제해 남은 알림 설정은 배포 문서의 SQL이 지운다. 다른 사람의 설정은 그대로다")
	void notificationSettingsLeftByTheOldVersionAreErasedByTheRollbackSql() throws IOException {
		long leaver = rows.newUser("s28-rollback-leaver");
		long stayer = rows.newUser("s28-rollback-stayer");
		NotificationSettingsRows settings = new NotificationSettingsRows(jdbc);
		settings.secondReminder(leaver, 60);
		settings.quietHours(stayer, "23:00", "07:00");
		// 옛 버전의 계정 삭제는 이 설정을 모른다
		jdbc.sql("""
				update studybot.users set github_id = null, github_login = '탈퇴한 사용자', avatar_url = null, deleted_at = :at
				where id = :id
				""").param("at", Timestamp.from(clock.instant())).param("id", leaver).update();

		String sql = Files.readString(Path.of("deploy", "db", "notification-settings-erase-deleted-users.sql"));
		jdbc.sql(sql).update();
		jdbc.sql(sql).update();

		assertThat(settings.of(leaver)).isEmpty();
		assertThat(settings.of(stayer)).isPresent();
	}

	@Test
	@DisplayName("S15: 다른 활성 멤버가 있는 스터디의 방장이면 계정 삭제는 409(OWNS_STUDY)로 거절하고 아무것도 바꾸지 않는다")
	void ownerCannotDeleteAccount() {
		long owner = rows.newUser("owner-leaver");
		TestStudy member = rows.standardStudy(owner);
		long ownedStudy = rows.newStudy(StudyDayRows.SEOUL);
		rows.addRule(ownedStudy, NOV_1, 1, java.time.LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(ownedStudy, 1, NOV_1, StudyDayRows.NOV_28);
		long ownerMembership = rows.joinAsOwner(ownedStudy, owner, NOV_1);
		// 혼자 남은 방장은 탈퇴할 수 있어서(R14, 사람이 정함 2026-11-29) 다른 활성 멤버를 둔다. 기대값은 그대로다
		// (사람이 정함 2026-11-29 "멤버를 더해 409 유지").
		rows.join(ownedStudy, rows.newUser("owner-study-member"), NOV_1);
		long solve = rows.githubSolve(owner, "BOJ", "1000", "A+B", seoul(NOV_20, 9, 0));
		long subscription = insertSubscription(owner);
		GithubConnectionRows.TestUser account = account(owner);
		long installation = github.insertLinkedInstallation(account, NOV_20_NOON);
		GithubApiStub.stubDeleteInstallation(installation, 202);

		MvcTestResult result = api.delete(owner, "/api/me");

		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("code").asString()).isEqualTo("OWNS_STUDY");
		assertThat(body.get("studyIds").get(0).asLong()).isEqualTo(ownedStudy);
		assertThat(userRow(owner).get("github_id")).isEqualTo(account.githubId());
		assertThat(userRow(owner).get("deleted_at")).isNull();
		assertThat(leftAt(member.membershipId())).as("방장이 아닌 스터디도 탈퇴하지 않는다 (전부 되돌림)").isNull();
		assertThat(leftAt(ownerMembership)).isNull();
		assertThat(count("solve_records", "id", solve)).isOne();
		assertThat(notifications.subscription(subscription)).isPresent();
		assertThat(github.installation(installation)).isPresent();
		assertThat(GithubApiStub.deleteInstallationRequests(installation)).isEmpty();
	}

	@Test
	@DisplayName("T19·S15: 탈퇴한 사용자가 있던 스터디의 다른 멤버 현황과 판정은 그대로다 (남의 데이터는 건드리지 않음)")
	void otherMembersStatusAndJudgmentsStayTheSame() {
		long leaver = rows.newUser("status-leaver");
		TestStudy study = rows.standardStudy(leaver);
		long stayer = rows.newUser("status-stayer");
		rows.join(study.studyId(), stayer, NOV_1);
		rows.putMemberDay(study.studyId(), stayer, NOV_18, 1, "SUCCESS", null);
		rows.putMemberDay(study.studyId(), stayer, NOV_19, 0, "FAIL", null);
		long stayerSolve = rows.githubSolve(stayer, "BOJ", "2000", "B", seoul(NOV_20, 8, 0));
		rows.putCounted(study.studyId(), stayer, NOV_20, stayerSolve, "BOJ", "2000");
		rows.putMemberDay(study.studyId(), stayer, NOV_20, 1, null, null);
		long leaverSolve = rows.githubSolve(leaver, "BOJ", "3000", "C", seoul(NOV_20, 9, 0));
		rows.putCounted(study.studyId(), leaver, NOV_20, leaverSolve, "BOJ", "3000");
		rows.putMemberDay(study.studyId(), leaver, NOV_20, 1, null, null);
		JsonNode todayBefore = member(api.get(stayer, "/api/studies/{id}/today", study.studyId()), stayer);
		JsonNode nov18Before = member(api.get(stayer, "/api/studies/{id}/days/{day}", study.studyId(), NOV_18), stayer);
		JsonNode nov19Before = member(api.get(stayer, "/api/studies/{id}/days/{day}", study.studyId(), NOV_19), stayer);

		assertThat(api.delete(leaver, "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(member(api.get(stayer, "/api/studies/{id}/today", study.studyId()), stayer)).isEqualTo(todayBefore);
		assertThat(member(api.get(stayer, "/api/studies/{id}/days/{day}", study.studyId(), NOV_18), stayer))
			.isEqualTo(nov18Before);
		assertThat(member(api.get(stayer, "/api/studies/{id}/days/{day}", study.studyId(), NOV_19), stayer))
			.isEqualTo(nov19Before);
		assertThat(rows.memberDay(study.studyId(), stayer, NOV_20))
			.hasValueSatisfying(day -> assertThat(day.solvedCount()).isEqualTo(1));
	}

	@Test
	@DisplayName("R14·T30: 탈퇴한 날도 탈퇴 전에 센 풀이로 판정한다. 풀이 기록을 지워도 멤버 일의 센 수는 남는다")
	void leftDayIsStillJudgedWithCountedSolves() {
		long leaver = rows.newUser("left-day-leaver");
		TestStudy study = rows.standardStudy(leaver);
		long solve = rows.githubSolve(leaver, "BOJ", "1000", "A+B", seoul(NOV_20, 9, 0));
		rows.putCounted(study.studyId(), leaver, NOV_20, solve, "BOJ", "1000");
		rows.putMemberDay(study.studyId(), leaver, NOV_20, 1, null, null);
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", NOV_19)
			.param("id", study.studyId())
			.update();
		assertThat(api.delete(leaver, "/api/me")).hasStatus(HttpStatus.OK);

		clock.setInstant(seoul(NOV_20.plusDays(1), 0, 40));
		batch.judgeStudy(study.studyId());

		assertThat(rows.memberDay(study.studyId(), leaver, NOV_20)).hasValueSatisfying(day -> {
			assertThat(day.result()).isEqualTo("SUCCESS");
			assertThat(day.solvedCount()).isEqualTo(1);
		});
	}

	@Test
	@DisplayName("S15: GitHub App 설치 삭제 API가 실패해도 계정 삭제는 끝나고, 응답이 제거 방법(설정 화면 주소)을 안내한다")
	void githubApiFailureStillDeletesAccountAndGuidesManualRemoval() {
		long leaver = rows.newUser("api-fail-leaver");
		GithubConnectionRows.TestUser account = account(leaver);
		long installation = github.insertLinkedInstallation(account, NOV_20_NOON);
		GithubApiStub.stubDeleteInstallation(installation, 502);

		MvcTestResult result = api.delete(leaver, "/api/me");

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode githubApp = TestApi.json(result).get("githubApp");
		assertThat(githubApp.get("result").asString()).isEqualTo("MANUAL_REMOVAL_NEEDED");
		assertThat(githubApp.get("manualRemovalUrl").asString()).isEqualTo(MANUAL_REMOVAL_URL);
		assertThat(userRow(leaver).get("github_id")).isNull();
		assertThat(github.installation(installation)).isEmpty();
		assertThat(GithubApiStub.deleteInstallationRequests(installation)).as("같은 요청 안에서 다시 시도하지 않는다").hasSize(1);
	}

	@Test
	@DisplayName("9.8·S15: 가입 전에 설치했는데 아직 사용자에게 잇지 못한 설치도 지우고 GitHub에서도 지운다")
	void deletesPreSignupInstallationNotYetClaimed() {
		long leaver = rows.newUser("unclaimed-leaver");
		GithubConnectionRows.TestUser account = account(leaver);
		long unclaimed = GithubConnectionRows.newInstallationId();
		github.insertInstallation(unclaimed, null, account.githubId(), "User", account.githubId(), "ACTIVE",
				NOV_20_NOON.minusSeconds(3600));
		long otherAccount = GithubConnectionRows.newInstallationId();
		long otherGithubId = GithubConnectionRows.newGithubId();
		github.insertInstallation(otherAccount, null, otherGithubId, "User", otherGithubId, "ACTIVE",
				NOV_20_NOON.minusSeconds(3600));
		GithubApiStub.stubDeleteInstallation(unclaimed, 202);

		MvcTestResult result = api.delete(leaver, "/api/me");

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(TestApi.json(result).get("githubApp").get("result").asString()).isEqualTo("REMOVED");
		assertThat(github.installation(unclaimed)).as("이 사람 계정의 가입 전 설치").isEmpty();
		assertThat(GithubApiStub.deleteInstallationRequests(unclaimed)).hasSize(1);
		assertThat(github.installation(otherAccount)).as("다른 계정의 설치는 그대로").isPresent();
		assertThat(GithubApiStub.deleteInstallationRequests(otherAccount)).isEmpty();
	}

	@Test
	@DisplayName("9.8·S15 후속: 사용자에게 잇지 못한 채 삭제된 가입 전 설치의 계정 값도 탈퇴할 때 비운다 (행은 남기고 API는 안 부름)")
	void clearsAccountValuesOfDeletedPreSignupInstallations() {
		long leaver = rows.newUser("deleted-presignup-leaver");
		GithubConnectionRows.TestUser account = account(leaver);
		long deletedPreSignup = GithubConnectionRows.newInstallationId();
		github.insertInstallation(deletedPreSignup, null, account.githubId(), "User", account.githubId(), "DELETED",
				NOV_20_NOON.minusSeconds(86_400));
		long otherAccount = GithubConnectionRows.newInstallationId();
		long otherGithubId = GithubConnectionRows.newGithubId();
		github.insertInstallation(otherAccount, null, otherGithubId, "User", otherGithubId, "DELETED",
				NOV_20_NOON.minusSeconds(86_400));

		MvcTestResult result = api.delete(leaver, "/api/me");

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(TestApi.json(result).get("githubApp").get("result").asString()).isEqualTo("NOT_INSTALLED");
		assertThat(github.existingInstallation(deletedPreSignup)).satisfies(row -> {
			assertThat(row.accountId()).as("account_id").isNull();
			assertThat(row.accountLogin()).as("account_login").isNull();
			assertThat(row.accountType()).as("account_type").isNull();
			assertThat(row.installedByOwner()).as("installed_by_owner").isNull();
			assertThat(row.status()).as("행은 남는다").isEqualTo("DELETED");
		});
		assertThat(GithubApiStub.deleteInstallationRequests(deletedPreSignup)).isEmpty();
		assertThat(github.existingInstallation(otherAccount).accountId()).as("다른 계정의 설치는 그대로")
			.isEqualTo(otherGithubId);
	}

	@Test
	@DisplayName("S15: GitHub가 설치를 이미 지웠으면(404) 지운 것으로 본다")
	void githubNotFoundCountsAsRemoved() {
		long leaver = rows.newUser("api-404-leaver");
		long installation = github.insertLinkedInstallation(account(leaver), NOV_20_NOON);
		GithubApiStub.stubDeleteInstallation(installation, 404);

		MvcTestResult result = api.delete(leaver, "/api/me");

		assertThat(result).hasStatus(HttpStatus.OK);
		assertThat(TestApi.json(result).get("githubApp").get("result").asString()).isEqualTo("REMOVED");
	}

	@Test
	@DisplayName("S15: GitHub App 설치가 없으면 API를 부르지 않고 NOT_INSTALLED로 답한다")
	void noInstallationMeansNotInstalled() {
		long leaver = rows.newUser("no-install-leaver");

		MvcTestResult result = api.delete(leaver, "/api/me");

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode githubApp = TestApi.json(result).get("githubApp");
		assertThat(githubApp.get("result").asString()).isEqualTo("NOT_INSTALLED");
		assertThat(githubApp.get("manualRemovalUrl").isNull()).isTrue();
	}

	@Test
	@DisplayName("S15: 로그인하지 않으면 401, CSRF 토큰이 없으면 403이고 계정은 그대로다")
	void requiresLoginAndCsrf() {
		long user = rows.newUser("csrf-leaver");
		long githubId = (Long) userRow(user).get("github_id");

		assertThat(mvc.delete().uri("/api/me").cookie(new Cookie("XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t"))
			.hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(mvc.delete().uri("/api/me").with(as(user, githubId))).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(userRow(user).get("deleted_at")).isNull();
	}

	@Test
	@DisplayName("S15: 이미 삭제한 계정의 남은 인증 주체로 다시 삭제하면 401이다")
	void deletingAgainIsUnauthorized() {
		long user = rows.newUser("twice-leaver");
		long githubId = (Long) userRow(user).get("github_id");
		assertThat(api.delete(user, "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(mvc.delete()
			.uri("/api/me")
			.cookie(new Cookie("XSRF-TOKEN", "t"))
			.header("X-XSRF-TOKEN", "t")
			.with(as(user, githubId))).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(userRow(user).get("github_login")).isEqualTo(ANONYMOUS_LOGIN);
	}

	private static org.springframework.test.web.servlet.request.RequestPostProcessor as(long userId, long githubId) {
		LoginUser principal = new LoginUser(userId, githubId);
		return authentication(new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "github"));
	}

	private GithubConnectionRows.TestUser account(long userId) {
		Map<String, Object> user = userRow(userId);
		return new GithubConnectionRows.TestUser(userId, (Long) user.get("github_id"), (String) user.get("github_login"));
	}

	private Map<String, Object> userRow(long userId) {
		return jdbc.sql("select github_id, github_login, avatar_url, deleted_at from studybot.users where id = :id")
			.param("id", userId)
			.query()
			.singleRow();
	}

	private void setAvatar(long userId, String url) {
		jdbc.sql("update studybot.users set avatar_url = :url where id = :id").param("url", url).param("id", userId).update();
	}

	private @Nullable Instant leftAt(long membershipId) {
		return jdbc.sql("select left_at from studybot.memberships where id = :id")
			.param("id", membershipId)
			.query((rs, rowNum) -> rs.getTimestamp("left_at") == null ? null : rs.getTimestamp("left_at").toInstant())
			.list()
			.getFirst();
	}

	private long count(String table, long userId) {
		return count(table, "user_id", userId);
	}

	private long count(String table, String column, long value) {
		return jdbc.sql("select count(*) from studybot." + table + " where " + column + " = :value")
			.param("value", value)
			.query(Long.class)
			.single();
	}

	private long inboxOf(long solveRecordId) {
		return jdbc.sql("select inbox_id from studybot.solve_records where id = :id")
			.param("id", solveRecordId)
			.query(Long.class)
			.single();
	}

	private void insertSelfReport(long studyId, long userId, LocalDate studyDay, String problemNo, long solveRecordId) {
		jdbc.sql("""
				insert into studybot.self_reports
					(study_id, user_id, study_day, platform, problem_no, evidence_url, memo, status, solve_record_id, created_at)
				values (:studyId, :userId, :studyDay, 'BOJ', :problemNo, 'https://example.com/proof', 's15 memo', 'ACCEPTED',
					:solveRecordId, :createdAt)
				""")
			.param("studyId", studyId)
			.param("userId", userId)
			.param("studyDay", studyDay)
			.param("problemNo", problemNo)
			.param("solveRecordId", solveRecordId)
			.param("createdAt", Timestamp.from(NOV_20_NOON))
			.update();
	}

	private long insertSubscription(long userId) {
		return jdbc.sql("""
				insert into studybot.push_subscriptions (user_id, endpoint, p256dh, auth, created_at)
				values (:userId, :endpoint, 'p256dh-s15', 'auth-s15', :createdAt) returning id
				""")
			.param("userId", userId)
			.param("endpoint", "https://fcm.googleapis.com/fcm/send/s15-" + UUID.randomUUID())
			.param("createdAt", Timestamp.from(NOV_20_NOON))
			.query(Long.class)
			.single();
	}

	/** 다른 기기의 로그인 세션 행 (Spring Session JDBC, 주체 이름 = 사용자 ID). */
	private void insertSession(long userId) {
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

	private long sessionCount(long userId) {
		return jdbc.sql("select count(*) from studybot.spring_session where principal_name = :principal")
			.param("principal", Long.toString(userId))
			.query(Long.class)
			.single();
	}

	private static JsonNode member(MvcTestResult result, long userId) {
		assertThat(result).hasStatus(HttpStatus.OK);
		for (JsonNode member : TestApi.json(result).get("members")) {
			if (member.get("userId").asLong() == userId) {
				return member;
			}
		}
		throw new AssertionError("멤버가 없다: " + userId);
	}

}
