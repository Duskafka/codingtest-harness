package com.duskafka.studybot.study;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 규칙 변경과 방장 위임이 누가 언제 했는지와 함께 DB에 남는다 (S05 후속). 원장과 이의처럼 방장이 바꾼 것도 누가 언제 했는지 나중에 확인할 수 있어야 한다.
 */
class StudyChangeHistoryIntegrationTest extends StudyTestSupport {

	private static final String CREATED = "2026-11-10T03:00:00Z";

	private static final String BEFORE_SEASON = "2026-11-10T04:00:00Z";

	private static final String FIRST_DELEGATION = "2026-11-12T03:00:00Z";

	private static final String MID_SEASON = "2026-11-20T03:00:00Z";

	private static final String SECOND_DELEGATION = "2026-11-21T03:00:00Z";

	private static final String LATER_IN_SEASON = "2026-11-22T03:00:00Z";

	private static final String LAST_DAY_OF_SEASON = "2026-12-08T03:00:00Z";

	@Test
	@DisplayName("S05 후속: 스터디를 만들 때와 규칙을 바꿀 때마다 누가 언제 무엇으로 바꿨는지 남는다. 한 번에 여러 항목을 바꿔도 한 줄이다")
	void everyRuleChangeIsKept() {
		setClock(CREATED);
		TestUser first = newUser("history-first");
		TestUser second = newUser("history-second");
		long studyId = createStudy(first, "GROUP");
		join(first, studyId, second);
		setClock(FIRST_DELEGATION);
		delegate(first, studyId, second);
		setClock(MID_SEASON);

		// 하루 목표는 다음 날부터, 벌금은 다음 기수부터라 규칙 버전은 둘이 생긴다
		putRule(second, studyId, 2, 3000, 4);

		List<RuleChange> changes = ruleChanges(studyId);
		assertThat(changes).hasSize(2);
		assertThat(changes.getFirst().by()).isEqualTo(first.id());
		assertThat(changes.getFirst().at()).isEqualTo(Instant.parse(CREATED));
		assertThat(changes.getLast()).isEqualTo(new RuleChange(second.id(), Instant.parse(MID_SEASON), 2, 3000, 4));
	}

	@Test
	@DisplayName("S05 후속: 남은 값은 규칙 버전 행의 항목 전체다 (버전의 번호, 스터디, 적용 시작일, 만든 시각은 뺌)")
	void changeKeepsEveryRuleItem() {
		setClock(CREATED);
		TestUser owner = newUser("history-items");
		long studyId = createStudy(owner, "SOLO");

		List<String> kept = jdbc.sql("""
				select jsonb_object_keys(rules) as item from studybot.study_rule_changes where study_id = :studyId
				""").param("studyId", studyId).query(String.class).list();

		List<String> items = jdbc.sql("""
				select column_name from information_schema.columns
				where table_schema = 'studybot' and table_name = 'study_rules'
				and column_name not in ('id', 'study_id', 'effective_from', 'created_at')
				""").query(String.class).list();
		assertThat(kept).contains("daily_goal", "fine_amount").containsExactlyInAnyOrderElementsOf(items);
	}

	@Test
	@DisplayName("S05 후속: 앞 방장이 예약한 벌금이 적용되기 전에 새 방장이 다른 항목을 바꿔도, 벌금을 바꾼 사람과 다른 항목을 바꾼 사람이 모두 남는다")
	void changesByDifferentOwnersBeforeTheyApplyAreAllKept() {
		setClock(CREATED);
		TestUser first = newUser("history-scheduled-first");
		TestUser second = newUser("history-scheduled-second");
		long studyId = createStudy(first, "GROUP");
		join(first, studyId, second);
		setClock(MID_SEASON);
		putRule(first, studyId, 2, 3000, 4);
		setClock(SECOND_DELEGATION);
		delegate(first, studyId, second);
		setClock(LATER_IN_SEASON);
		putRule(second, studyId, 2, 3000, 6);
		setClock(LAST_DAY_OF_SEASON);
		putRule(second, studyId, 3, 3000, 6);

		assertThat(ruleChanges(studyId).stream().skip(1)).containsExactly(
				new RuleChange(first.id(), Instant.parse(MID_SEASON), 2, 3000, 4),
				new RuleChange(second.id(), Instant.parse(LATER_IN_SEASON), 2, 3000, 6),
				new RuleChange(second.id(), Instant.parse(LAST_DAY_OF_SEASON), 3, 3000, 6));
	}

	@Test
	@DisplayName("S05 후속: 예정된 변경을 취소한 것도 남고, 같은 값을 다시 보낸 것은 남지 않는다")
	void cancellingIsKeptButResendingIsNot() {
		setClock(CREATED);
		TestUser owner = newUser("history-cancel");
		long studyId = createStudy(owner, "GROUP");
		setClock(BEFORE_SEASON);
		putRule(owner, studyId, 1, 1000, 4);
		assertThat(ruleChanges(studyId)).as("1기 전에 벌금 방식을 바꿈").hasSize(2);
		putRule(owner, studyId, 1, 1000, 4);
		assertThat(ruleChanges(studyId)).as("1기 전에 같은 값을 다시 보냄").hasSize(2);

		setClock(MID_SEASON);
		putRule(owner, studyId, 1, 3000, 4);
		putRule(owner, studyId, 1, 3000, 4);
		setClock(LATER_IN_SEASON);
		putRule(owner, studyId, 1, 1000, 4);
		putRule(owner, studyId, 1, 1000, 4);

		assertThat(ruleChanges(studyId).stream().skip(1)).containsExactly(
				new RuleChange(owner.id(), Instant.parse(BEFORE_SEASON), 1, 1000, 4),
				new RuleChange(owner.id(), Instant.parse(MID_SEASON), 1, 3000, 4),
				new RuleChange(owner.id(), Instant.parse(LATER_IN_SEASON), 1, 1000, 4));
	}

	@Test
	@DisplayName("S05 후속: 거절된 규칙 변경은 남지 않는다 (방장이 아님, 옛 버전에서 출발함)")
	void rejectedRuleChangesAreNotKept() {
		setClock(CREATED);
		TestUser owner = newUser("history-reject-owner");
		TestUser member = newUser("history-reject-member");
		long studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		long basedOn = lastRuleId(studyId);

		assertThat(putRule(member, studyId, basedOn, 2, 3000, 4)).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(putRule(owner, studyId, basedOn - 1, 2, 3000, 4)).hasStatus(HttpStatus.CONFLICT);

		assertThat(ruleChanges(studyId)).hasSize(1);
	}

	@Test
	@DisplayName("S05 후속: 방장을 넘길 때마다 누가 누구에게 언제 넘겼는지 남는다")
	void everyDelegationIsKept() {
		setClock(CREATED);
		TestUser first = newUser("history-owner");
		TestUser second = newUser("history-next");
		long studyId = createStudy(first, "GROUP");
		join(first, studyId, second);
		assertThat(ownerChanges(studyId)).as("만들기만 한 스터디").isEmpty();

		setClock(FIRST_DELEGATION);
		delegate(first, studyId, second);
		setClock(SECOND_DELEGATION);
		delegate(second, studyId, first);

		assertThat(ownerChanges(studyId)).containsExactly(
				new OwnerChange(first.id(), second.id(), Instant.parse(FIRST_DELEGATION)),
				new OwnerChange(second.id(), first.id(), Instant.parse(SECOND_DELEGATION)));
	}

	@Test
	@DisplayName("S05 후속: 거절된 위임, 나에게 하는 위임, 이름만 바꾸기는 위임으로 남지 않는다")
	void onlyRealDelegationsAreKept() {
		setClock(CREATED);
		TestUser owner = newUser("history-only-owner");
		TestUser member = newUser("history-only-member");
		TestUser stranger = newUser("history-only-stranger");
		long studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);

		assertThat(patchOwner(owner, studyId, stranger)).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(patchOwner(member, studyId, member)).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(patchOwner(owner, studyId, owner)).hasStatus(HttpStatus.OK);
		assertThat(patchJson(owner, "/api/studies/" + studyId, "{\"name\": \"새 이름\"}")).hasStatus(HttpStatus.OK);

		assertThat(ownerChanges(studyId)).isEmpty();
	}

	@Test
	@DisplayName("T30·5.16·S05 후속: 규칙을 저장하고 방장을 넘긴 사람이 계정을 삭제해도 기록은 남고, 익명이 된 사용자 행을 가리킨다")
	void historyStaysAnonymousAfterAccountDeletion() {
		setClock(CREATED);
		TestUser leaver = newUser("history-leaver");
		TestUser stayer = newUser("history-stayer");
		long studyId = createStudy(leaver, "GROUP");
		join(leaver, studyId, stayer);
		setClock(FIRST_DELEGATION);
		delegate(leaver, studyId, stayer);

		assertThat(delete(leaver, "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(ruleChanges(studyId)).extracting(RuleChange::by).containsExactly(leaver.id());
		assertThat(ownerChanges(studyId)).extracting(OwnerChange::from).containsExactly(leaver.id());
		assertThat(jdbc.sql("select github_login from studybot.users where id = :id and github_id is null")
			.param("id", leaver.id())
			.query(String.class)
			.single()).isEqualTo("탈퇴한 사용자");
	}

	private void delegate(TestUser owner, long studyId, TestUser next) {
		assertThat(patchOwner(owner, studyId, next)).as("방장 위임").hasStatus(HttpStatus.OK);
	}

	private MvcTestResult patchOwner(TestUser actor, long studyId, TestUser next) {
		return patchJson(actor, "/api/studies/" + studyId, "{\"ownerUserId\": " + next.id() + "}");
	}

	private void putRule(TestUser owner, long studyId, int dailyGoal, int fineAmount, int exemptions) {
		assertThat(putRule(owner, studyId, lastRuleId(studyId), dailyGoal, fineAmount, exemptions)).as("규칙 바꾸기")
			.hasStatus(HttpStatus.OK);
	}

	private MvcTestResult putRule(TestUser actor, long studyId, long basedOn, int dailyGoal, int fineAmount,
			int exemptions) {
		return putJson(actor, "/api/studies/" + studyId + "/rules", """
				{"basedOnRuleId": %d, "dailyGoal": %d, "dayBoundary": "00:00", "graceMinutes": 0, "restDays": [],
				"penaltyType": "FINE", "fineAmount": %d, "exemptionsPerSeason": %d, "reminderOffsetMinutes": 120,
				"selfReportMode": "IMMEDIATE", "seasonLengthDays": 28, "showFineAmount": false}
				""".formatted(basedOn, dailyGoal, fineAmount, exemptions));
	}

	private long lastRuleId(long studyId) {
		return jdbc.sql("select max(id) from studybot.study_rules where study_id = :studyId")
			.param("studyId", studyId)
			.query(Long.class)
			.single();
	}

	private List<RuleChange> ruleChanges(long studyId) {
		return jdbc.sql("""
				select changed_by, changed_at, cast(rules ->> 'daily_goal' as int) as daily_goal,
					cast(rules ->> 'fine_amount' as int) as fine_amount,
					cast(rules ->> 'exemptions_per_season' as int) as exemptions
				from studybot.study_rule_changes where study_id = :studyId order by id
				""")
			.param("studyId", studyId)
			.query((rs, rowNum) -> new RuleChange(rs.getLong("changed_by"), instant(rs.getTimestamp("changed_at")),
					rs.getInt("daily_goal"), rs.getInt("fine_amount"), rs.getInt("exemptions")))
			.list();
	}

	private List<OwnerChange> ownerChanges(long studyId) {
		return jdbc.sql("""
				select from_user_id, to_user_id, changed_at from studybot.study_owner_changes
				where study_id = :studyId order by id
				""")
			.param("studyId", studyId)
			.query((rs, rowNum) -> new OwnerChange(rs.getLong("from_user_id"), rs.getLong("to_user_id"),
					instant(rs.getTimestamp("changed_at"))))
			.list();
	}

	private static Instant instant(Timestamp timestamp) {
		return timestamp.toInstant();
	}

	record RuleChange(long by, Instant at, int dailyGoal, int fineAmount, int exemptions) {
	}

	record OwnerChange(long from, long to, Instant at) {
	}

}
