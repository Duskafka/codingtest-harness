package com.duskafka.studybot.study;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.RateLimitedRequests;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 한 사람이 하는 스터디 수와 스터디마다 쓸 수 있는 초대 수, 스터디마다 하루에 규칙을 바꾸는 수, 만들기 요청의 수 제한 (S25 후속, security.md 9.7 '남용
 * 방지'). 값은 사람이 정했다 (2026-12-26: 하는 스터디 20개, 쓸 수 있는 초대 10개, 1분에 20번. 2027-01-01: 규칙 변경 하루 30번).
 */
class StudyCountLimitIntegrationTest extends StudyTestSupport {

	private static final int STUDIES_PER_USER = 20;

	private static final int USABLE_INVITATIONS_PER_STUDY = 10;

	private static final int RULE_CHANGES_PER_DAY = 30;

	private static final String GROUP_STUDY = "{\"name\": \"한도 스터디\", \"mode\": \"GROUP\"}";

	// --- 하는 스터디 20개 ---

	@Test
	@DisplayName("S25 후속: 하는 스터디가 20개면 새로 만들 수 없다 (409 STUDY_LIMIT_REACHED). 만든 것과 가입한 것을 함께 세고, 하나를 나가면 다시 만들 수 있다")
	void createsUpToTwentyStudies() {
		TestUser user = newUser("limit-create");
		long own = createStudy(user, "SOLO");
		long joined = joinOthersStudies(user, STUDIES_PER_USER - 2);
		assertThat(postJson(user, "/api/studies", GROUP_STUDY)).as("20번째").hasStatus(HttpStatus.CREATED);

		assertConflict(postJson(user, "/api/studies", GROUP_STUDY), "STUDY_LIMIT_REACHED");
		assertThat(studiesOf(user)).isEqualTo(STUDIES_PER_USER);
		assertThat(own).isPositive();

		assertThat(delete(user, "/api/studies/" + joined + "/members/me")).hasStatus(HttpStatus.NO_CONTENT);
		assertThat(postJson(user, "/api/studies", GROUP_STUDY)).as("하나를 나간 뒤").hasStatus(HttpStatus.CREATED);
	}

	@Test
	@DisplayName("S25 후속: 하는 스터디가 20개면 초대로 가입할 수도 없고 초대의 사용 횟수도 쓰지 않는다. 이미 멤버인 스터디의 초대는 전처럼 200이다")
	void joinsUpToTwentyStudies() {
		TestUser user = newUser("limit-join");
		joinOthersStudies(user, STUDIES_PER_USER);
		TestUser owner = newUser("limit-join-owner");
		long studyId = createStudy(owner, "GROUP");
		var invitation = createInvitation(owner, studyId, null);
		String token = invitation.get("token").asString();

		assertConflict(accept(user, token), "STUDY_LIMIT_REACHED");
		assertThat(membershipsOf(studyId, user)).isEmpty();
		assertThat(jdbc.sql("select used_count from studybot.invitations where id = :id")
			.param("id", invitation.get("id").asLong())
			.query(Integer.class)
			.single()).isZero();

		insertActiveMember(studyId, user);
		assertThat(accept(user, token)).as("이미 멤버 (한도를 이미 넘은 사람)").hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S25 후속: 닫힌 스터디와 나간 스터디는 세지 않는다")
	void closedAndLeftStudiesAreNotCounted() {
		TestUser user = newUser("limit-closed");
		joinOthersStudies(user, STUDIES_PER_USER);
		jdbc.sql("""
				update studybot.studies set status = 'CLOSED' where id =
					(select min(study_id) from studybot.memberships where user_id = :userId)
				""").param("userId", user.id()).update();
		assertThat(postJson(user, "/api/studies", GROUP_STUDY)).as("하나가 닫힌 뒤").hasStatus(HttpStatus.CREATED);

		jdbc.sql("""
				update studybot.memberships set left_at = joined_at where id =
					(select max(m.id) from studybot.memberships m where m.user_id = :userId and m.role = 'MEMBER')
				""").param("userId", user.id()).update();
		assertThat(postJson(user, "/api/studies", GROUP_STUDY)).as("하나를 나간 뒤").hasStatus(HttpStatus.CREATED);
	}

	@Test
	@DisplayName("S25 후속: 닫기를 예약한 스터디와 이번 기수까지만 하는 스터디는 끝날 때까지 세고, 내보낸 스터디는 세지 않는다")
	void endingStudiesAreCountedUntilTheyEnd() {
		TestUser user = newUser("limit-ending");
		joinOthersStudies(user, STUDIES_PER_USER - 3);
		long closing = createStudy(user, "GROUP");
		assertThat(postJson(user, "/api/studies/" + closing + "/closing", "")).hasStatus(HttpStatus.OK);
		long stopping = joinOthersStudies(user, 1);
		jdbc.sql("""
				update studybot.memberships set last_day = '2099-12-31', left_at = '2100-01-01T00:00:00Z'
				where study_id = :studyId and user_id = :userId
				""").param("studyId", stopping).param("userId", user.id()).update();
		TestUser host = newUser("limit-ending-host");
		long removing = createStudy(host, "GROUP");
		insertActiveMember(removing, user);
		assertConflict(postJson(user, "/api/studies", GROUP_STUDY), "STUDY_LIMIT_REACHED");

		assertThat(delete(host, "/api/studies/" + removing + "/members/" + user.id())).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(postJson(user, "/api/studies", GROUP_STUDY)).as("내보낸 뒤").hasStatus(HttpStatus.CREATED);
		assertConflict(postJson(user, "/api/studies", GROUP_STUDY), "STUDY_LIMIT_REACHED");
	}

	@RepeatedTest(5)
	@DisplayName("S25 후속: 19개를 하는 사람이 만들기와 가입을 동시에 보내도 20개를 넘지 않는다")
	void concurrentRequestsDoNotExceedTheLimit() throws Exception {
		TestUser user = newUser("limit-race");
		joinOthersStudies(user, STUDIES_PER_USER - 1);
		TestUser owner = newUser("limit-race-owner");
		String first = createInvitation(owner, createStudy(owner, "GROUP"), null).get("token").asString();
		String second = createInvitation(owner, createStudy(owner, "GROUP"), null).get("token").asString();

		List<Integer> statuses = concurrently(() -> postJson(user, "/api/studies", GROUP_STUDY),
				() -> postJson(user, "/api/studies", GROUP_STUDY), () -> accept(user, first), () -> accept(user, second));

		assertThat(statuses).filteredOn(status -> status == HttpStatus.CONFLICT.value()).hasSize(3);
		assertThat(studiesOf(user)).isEqualTo(STUDIES_PER_USER);
	}

	// --- 스터디마다 쓸 수 있는 초대 10개 ---

	@Test
	@DisplayName("S25 후속: 쓸 수 있는 초대가 10개면 새로 만들 수 없다 (409 INVITATION_LIMIT_REACHED). 다른 스터디와는 따로 세고, 철회·만료·소진된 것은 세지 않는다")
	void keepsUpToTenUsableInvitations() {
		TestUser owner = newUser("limit-invite");
		long studyId = createStudy(owner, "GROUP");
		String path = "/api/studies/" + studyId + "/invitations";
		long first = createInvitation(owner, studyId, null).get("id").asLong();
		String once = createInvitation(owner, studyId, 1).get("token").asString();
		for (int i = 2; i < USABLE_INVITATIONS_PER_STUDY; i++) {
			createInvitation(owner, studyId, null);
		}

		assertConflict(postJson(owner, path, "{}"), "INVITATION_LIMIT_REACHED");
		createInvitation(owner, createStudy(owner, "GROUP"), null);

		assertThat(delete(owner, path + "/" + first)).hasStatus(HttpStatus.NO_CONTENT);
		createInvitation(owner, studyId, null);
		assertConflict(postJson(owner, path, "{}"), "INVITATION_LIMIT_REACHED");

		assertThat(accept(newUser("limit-invite-joiner"), once)).hasStatus(HttpStatus.OK);
		createInvitation(owner, studyId, null);
		assertConflict(postJson(owner, path, "{}"), "INVITATION_LIMIT_REACHED");

		clock.advance(Duration.ofDays(7));
		createInvitation(owner, studyId, null);
	}

	@RepeatedTest(3)
	@DisplayName("S25 후속: 쓸 수 있는 초대가 9개일 때 동시에 만들어도 10개를 넘지 않는다")
	void concurrentInvitationsDoNotExceedTheLimit() throws Exception {
		TestUser owner = newUser("limit-invite-race");
		long studyId = createStudy(owner, "GROUP");
		for (int i = 1; i < USABLE_INVITATIONS_PER_STUDY; i++) {
			createInvitation(owner, studyId, null);
		}
		Callable<MvcTestResult> create = () -> postJson(owner, "/api/studies/" + studyId + "/invitations", "{}");

		assertThat(concurrently(create, create, create)).containsExactlyInAnyOrder(201, 409, 409);
	}

	// --- 1분에 20번 ---

	@Test
	@DisplayName("S25 후속: 스터디 만들기는 1분에 20번까지다. 넘으면 429와 Retry-After이고 만들지 않는다. 다른 사용자는 막지 않는다")
	void studyCreationIsRateLimited() {
		TestUser user = newUser("rate-create");
		RateLimitedRequests.useUp(HttpStatus.BAD_REQUEST,
				() -> postJson(user, "/api/studies", "{\"name\": \"x\", \"mode\": \"GROUP\", \"timezone\": \"+09:00\"}"));

		RateLimitedRequests.assertRejected(postJson(user, "/api/studies", GROUP_STUDY));
		assertThat(studiesOf(user)).isZero();
		assertThat(postJson(newUser("rate-create-other"), "/api/studies", GROUP_STUDY)).hasStatus(HttpStatus.CREATED);
		clock.advance(Duration.ofSeconds(RateLimitedRequests.SECONDS_PER_REQUEST));
		assertThat(postJson(user, "/api/studies", GROUP_STUDY)).as("시간이 지난 뒤").hasStatus(HttpStatus.CREATED);
	}

	@Test
	@DisplayName("S25 후속: 초대 만들기는 1분에 20번까지다. 넘으면 429와 Retry-After이고, 초대 수락과는 따로 센다")
	void invitationCreationIsRateLimited() {
		TestUser owner = newUser("rate-invite");
		long studyId = createStudy(owner, "GROUP");
		RateLimitedRequests.useUp(() -> postJson(owner, "/api/studies/999999999/invitations", "{}"));

		RateLimitedRequests.assertRejected(postJson(owner, "/api/studies/" + studyId + "/invitations", "{}"));
		assertThat(accept(owner, "A".repeat(43))).as("초대 수락").hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S25 후속: 규칙 변경은 1분에 20번까지다. 넘으면 429와 Retry-After이고 규칙도 알림도 그대로다. 다른 사용자는 막지 않는다")
	void ruleChangeIsRateLimited() {
		TestUser owner = newUser("rate-rules");
		TestUser member = newUser("rate-rules-member");
		long studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		RateLimitedRequests.useUp(() -> putJson(owner, "/api/studies/999999999/rules", rulesWithGoal(2, 1)));

		RateLimitedRequests.assertRejected(changeGoal(owner, studyId, 2));
		assertThat(ruleVersionsOf(studyId)).isEqualTo(1);
		assertThat(ruleNoticesOf(studyId)).isZero();
		TestUser other = newUser("rate-rules-other");
		assertThat(changeGoal(other, createStudy(other, "GROUP"), 2)).as("다른 사용자").hasStatus(HttpStatus.OK);
		clock.advance(Duration.ofSeconds(RateLimitedRequests.SECONDS_PER_REQUEST));
		assertThat(changeGoal(owner, studyId, 2)).as("시간이 지난 뒤").hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S25 후속: 스터디 이름 변경과 방장 넘기기는 합쳐서 1분에 20번까지다. 넘으면 429와 Retry-After이고 방장은 그대로다. 규칙 변경과는 따로 센다")
	void studyUpdateIsRateLimited() {
		TestUser owner = newUser("rate-update");
		TestUser member = newUser("rate-update-member");
		long studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		RateLimitedRequests.useUp(() -> patchJson(owner, "/api/studies/999999999", "{\"name\": \"새 이름\"}"));

		RateLimitedRequests
			.assertRejected(patchJson(owner, "/api/studies/" + studyId, "{\"ownerUserId\": " + member.id() + "}"));
		assertThat(jdbc.sql("select owner_id from studybot.studies where id = :id")
			.param("id", studyId)
			.query(Long.class)
			.single()).isEqualTo(owner.id());
		assertThat(changeGoal(owner, studyId, 2)).as("규칙 변경").hasStatus(HttpStatus.OK);
	}

	// --- 규칙 변경 하루 30번 ---

	@Test
	@DisplayName("S25 후속: 한 스터디의 규칙은 하루에 30번까지 바꿀 수 있다. 넘으면 409 RULE_CHANGE_DAILY_LIMIT이고 규칙도 알림도 기록도 그대로다. 같은 값을 다시 저장하는 것과 다른 스터디는 막지 않는다")
	void ruleChangesHaveDailyLimit() {
		setClock("2026-11-20T10:00:00Z");
		TestUser owner = newUser("daily-rules");
		TestUser member = newUser("daily-rules-member");
		long studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		int lastGoal = useUpRuleChangesOfDay(owner, studyId, "00:00");
		long notices = ruleNoticesOf(studyId);
		long changes = ruleChangesOf(studyId);
		String rules = rulesAndSeasonsOf(studyId);

		assertConflict(changeRules(owner, studyId, lastGoal + 1, "00:00", 14), "RULE_CHANGE_DAILY_LIMIT");

		assertThat(ruleNoticesOf(studyId)).as("알림").isEqualTo(notices);
		assertThat(ruleChangesOf(studyId)).as("변경 기록").isEqualTo(changes);
		assertThat(rulesAndSeasonsOf(studyId)).as("규칙 버전과 기수 끝 날짜").isEqualTo(rules);
		assertThat(changeGoal(owner, studyId, lastGoal)).as("같은 값").hasStatus(HttpStatus.OK);
		assertThat(changeGoal(owner, createStudy(owner, "GROUP"), 2)).as("다른 스터디").hasStatus(HttpStatus.OK);
	}

	@Test
	@DisplayName("S25 후속: 규칙 변경의 하루는 스터디 일이 아니라 스터디 시간대의 날짜다. 기수 중에 예정된 변경을 취소한 것도 세고, 방장을 넘겨도 이어서 세고, 자정이 지나면 다시 바꿀 수 있다")
	void dailyRuleLimitFollowsStudyAndItsDate() {
		setClock("2026-11-10T03:00:00Z");
		TestUser owner = newUser("daily-rules-owner");
		TestUser next = newUser("daily-rules-next");
		long studyId = createStudy(owner, "GROUP");
		join(owner, studyId, next);
		String boundary = "05:00";
		assertThat(changeRules(owner, studyId, 1, boundary, 28)).as("기준 시각을 자정이 아닌 때로").hasStatus(HttpStatus.OK);
		setClock("2026-11-20T10:00:00Z");
		int lastGoal = useUpRuleChangesOfDay(owner, studyId, boundary);

		assertThat(patchJson(owner, "/api/studies/" + studyId, "{\"ownerUserId\": " + next.id() + "}"))
			.hasStatus(HttpStatus.OK);
		assertConflict(changeRules(next, studyId, lastGoal + 1, boundary, 28), "RULE_CHANGE_DAILY_LIMIT");
		setClock("2026-11-20T14:59:59Z");
		assertConflict(changeRules(next, studyId, lastGoal + 1, boundary, 28), "RULE_CHANGE_DAILY_LIMIT");
		setClock("2026-11-20T15:00:00Z");
		assertThat(changeRules(next, studyId, lastGoal + 1, boundary, 28)).as("한국 시각으로 자정. 스터디 일은 05:00에 바뀐다")
			.hasStatus(HttpStatus.OK);
	}

	// --- 도우미 ---

	/**
	 * 오늘 바꿀 수 있는 만큼 규칙을 바꾼다. 하루 목표를 2로 바꾸고 1로 되돌리기를 되풀이한다. 기수 중에 되돌리면 예정된 변경을 취소하는 것이 된다. 1분 20번
	 * 제한에 걸리지 않게 사이에 시간을 보낸다. 마지막으로 저장한 하루 목표를 돌려준다.
	 */
	private int useUpRuleChangesOfDay(TestUser owner, long studyId, String dayBoundary) {
		int goal = 0;
		for (int i = 1; i <= RULE_CHANGES_PER_DAY; i++) {
			goal = 1 + i % 2;
			assertThat(changeRules(owner, studyId, goal, dayBoundary, 28)).as("%d번째 변경", i).hasStatus(HttpStatus.OK);
			clock.advance(Duration.ofSeconds(RateLimitedRequests.SECONDS_PER_REQUEST));
		}
		return goal;
	}

	private long ruleChangesOf(long studyId) {
		return jdbc.sql("select count(*) from studybot.study_rule_changes where study_id = :id")
			.param("id", studyId)
			.query(Long.class)
			.single();
	}

	private String rulesAndSeasonsOf(long studyId) {
		return jdbc.sql("""
				select (select string_agg(r.id || ':' || r.effective_from || ':' || r.daily_goal, ',' order by r.id)
						from studybot.study_rules r where r.study_id = :id)
					|| ' / ' || (select string_agg(s.id || ':' || s.end_day, ',' order by s.id)
						from studybot.seasons s where s.study_id = :id)
				""").param("id", studyId).query(String.class).single();
	}

	private MvcTestResult changeGoal(TestUser owner, long studyId, int dailyGoal) {
		return changeRules(owner, studyId, dailyGoal, "00:00", 28);
	}

	private MvcTestResult changeRules(TestUser owner, long studyId, int dailyGoal, String dayBoundary, int seasonDays) {
		long latest = jdbc.sql("select id from studybot.study_rules where study_id = :id order by effective_from desc limit 1")
			.param("id", studyId)
			.query(Long.class)
			.single();
		return putJson(owner, "/api/studies/" + studyId + "/rules", rules(latest, dailyGoal, dayBoundary, seasonDays));
	}

	/** 스터디를 만들 때의 기본 규칙에서 하루 목표만 바꾼 요청. */
	private static String rulesWithGoal(int dailyGoal, long basedOnRuleId) {
		return rules(basedOnRuleId, dailyGoal, "00:00", 28);
	}

	private static String rules(long basedOnRuleId, int dailyGoal, String dayBoundary, int seasonDays) {
		return """
				{"basedOnRuleId": %d, "dailyGoal": %d, "dayBoundary": "%s", "graceMinutes": 30, "restDays": [],
				"penaltyType": "NONE", "fineAmount": 1000, "exemptionsPerSeason": 4, "reminderOffsetMinutes": 120,
				"selfReportMode": "IMMEDIATE", "seasonLengthDays": %d, "showFineAmount": false}
				""".formatted(basedOnRuleId, dailyGoal, dayBoundary, seasonDays);
	}

	private long ruleVersionsOf(long studyId) {
		return jdbc.sql("select count(*) from studybot.study_rules where study_id = :id")
			.param("id", studyId)
			.query(Long.class)
			.single();
	}

	private long ruleNoticesOf(long studyId) {
		return jdbc.sql("select count(*) from studybot.notifications where study_id = :id and type = 'RULE_CHANGED'")
			.param("id", studyId)
			.query(Long.class)
			.single();
	}

	/** 다른 사람이 만든 스터디 여러 개에 이 사람을 멤버로 넣고, 마지막 스터디의 ID를 돌려준다. 만들기 요청을 쓰지 않게 DB에 바로 넣는다. */
	private long joinOthersStudies(TestUser user, int count) {
		long studyId = 0;
		for (int i = 0; i < count; i++) {
			studyId = createStudy(newUser("limit-host"), "GROUP");
			insertActiveMember(studyId, user);
		}
		return studyId;
	}

	private long studiesOf(TestUser user) {
		return jdbc.sql("select count(*) from studybot.memberships where user_id = :userId and left_at is null")
			.param("userId", user.id())
			.query(Long.class)
			.single();
	}

	private static void assertConflict(MvcTestResult result, String code) {
		assertThat(result).hasStatus(HttpStatus.CONFLICT).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(json(result).path("code").asString("(없음)")).isEqualTo(code);
	}

	/** 요청들을 한꺼번에 보내고 상태 코드를 돌려준다. */
	@SafeVarargs
	private static List<Integer> concurrently(Callable<MvcTestResult>... requests) throws Exception {
		CountDownLatch ready = new CountDownLatch(requests.length);
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(requests.length);
		try {
			List<Future<MvcTestResult>> futures = new ArrayList<>();
			for (Callable<MvcTestResult> request : requests) {
				futures.add(executor.submit(() -> {
					ready.countDown();
					go.await();
					return request.call();
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			go.countDown();
			List<Integer> statuses = new ArrayList<>();
			for (Future<MvcTestResult> future : futures) {
				statuses.add(future.get(30, TimeUnit.SECONDS).getResponse().getStatus());
			}
			return statuses;
		}
		finally {
			executor.shutdownNow();
		}
	}

}
