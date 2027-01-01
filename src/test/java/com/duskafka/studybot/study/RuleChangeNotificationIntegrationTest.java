package com.duskafka.studybot.study;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import com.duskafka.studybot.notification.dispatch.NotificationDispatcher;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 규칙 변경 알림 {@code RULE_CHANGED} (S13 만들 것 4, R2, 5.8 '알림 종류', 알려진 충돌 5번).
 *
 * <p>study → notification 화살표가 없어서 study는 규칙 변경 트랜잭션 안에서 이벤트를 발행하고, notification이 같은 트랜잭션에서 알림 행을
 * 넣는다 (사람이 정함, 2026-11-27 S13 세션 "Listener in the same transaction (Recommended)"). 그래서 규칙 변경이 롤백되면 알림도
 * 없다.
 */
class RuleChangeNotificationIntegrationTest extends StudyTestSupport {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** 11/20 12:00 KST: 스터디를 만드는 시각. 시작일 11/21. */
	private static final String CREATED_AT = "2026-11-20T03:00:00Z";

	/** 11/25 12:00 KST: 1기 중간. */
	private static final Instant MID_SEASON = Instant.parse("2026-11-25T03:00:00Z");

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private NotificationDispatcher dispatcher;

	private NotificationRows notifications;

	private TestUser owner;

	private TestUser member;

	private long studyId;

	@BeforeEach
	void setUp() {
		notifications = new NotificationRows(jdbc);
		setClock(CREATED_AT);
		owner = newUser("rule-notify-owner");
		member = newUser("rule-notify-member");
		studyId = createStudy(owner, "GROUP");
		join(owner, studyId, member);
		clock.setInstant(MID_SEASON);
	}

	@Test
	@DisplayName("규칙이 바뀌면 바꾼 방장을 뺀 멤버에게 RULE_CHANGED를 만든다. dedupe_key는 RULE:{스터디}:{마지막 버전}:{사용자}다")
	void ruleChangeNotifiesMembersExceptActor() {
		assertThat(putRules(rules(Map.of("dailyGoal", 2)))).hasStatus(HttpStatus.OK);

		List<NotificationRow> rows = notifications.ofStudy(studyId, "RULE_CHANGED");
		assertThat(rows).extracting(NotificationRow::userId).containsExactly(member.id());
		NotificationRow row = rows.getFirst();
		assertThat(row.dedupeKey()).isEqualTo("RULE:" + studyId + ":" + latestRuleId() + ":" + member.id());
		assertThat(row.channel()).isEqualTo("WEB_PUSH");
		assertThat(row.status()).isEqualTo("PENDING");
		assertThat(row.studyDay()).isNull();
		assertThat(row.expiresAt()).isEqualTo(MID_SEASON.plus(Duration.ofHours(24)));
		JsonNode payload = JSON.readTree(row.payload());
		assertThat(payload.path("type").asString()).isEqualTo("RULE_CHANGED");
		assertThat(payload.path("url").asString()).isEqualTo("/studies/" + studyId);
		assertThat(payload.path("body").asString()).contains("11월 26일");
	}

	@Test
	@DisplayName("지금 규칙과 같게 보내 새 버전이 생기지 않으면 알림도 없다")
	void noNewVersionNoNotification() {
		assertThat(putRules(rules(Map.of()))).hasStatus(HttpStatus.OK);

		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).isEmpty();
	}

	@Test
	@DisplayName("예정된 변경을 취소하면(지금 규칙과 같게 보냄) 바꾼 방장을 뺀 멤버에게 취소 알림을 만든다 (사람이 정함 2026-11-28 '예정된 규칙 변경을 취소만 할 때도 알리자')")
	void cancellingUpcomingChangeNotifiesMembers() {
		assertThat(putRules(rules(Map.of("dailyGoal", 2)))).hasStatus(HttpStatus.OK);
		long cancelledRuleId = latestRuleId();

		assertThat(putRules(rules(Map.of()))).hasStatus(HttpStatus.OK);

		List<NotificationRow> cancels = notifications.ofStudy(studyId, "RULE_CHANGED")
			.stream()
			.filter(row -> row.dedupeKey().endsWith(":cancelled"))
			.toList();
		assertThat(cancels).singleElement().satisfies(row -> {
			assertThat(row.userId()).isEqualTo(member.id());
			assertThat(row.dedupeKey())
				.isEqualTo("RULE:" + studyId + ":" + cancelledRuleId + ":" + member.id() + ":cancelled");
			assertThat(JSON.readTree(row.payload()).path("body").asString()).contains("취소");
			assertThat(JSON.readTree(row.payload()).path("url").asString()).isEqualTo("/studies/" + studyId);
		});
		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).hasSize(2);
	}

	@Test
	@DisplayName("예정 버전 둘(다음 날·다음 기수)을 한꺼번에 취소하면 멤버마다 취소 알림 하나이고 키는 취소된 마지막 예정 버전이다")
	void cancellingTwoUpcomingVersionsMakesOneNoticeKeyedByLastVersion() {
		assertThat(putRules(rules(Map.of("dailyGoal", 2, "seasonLengthDays", 14)))).hasStatus(HttpStatus.OK);
		long lastUpcomingRuleId = latestRuleId();
		assertThat(jdbc.sql("select count(*) from studybot.study_rules where study_id = :studyId")
			.param("studyId", studyId)
			.query(Long.class)
			.single()).isEqualTo(3);

		assertThat(putRules(rules(Map.of()))).hasStatus(HttpStatus.OK);

		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).filteredOn(row -> row.dedupeKey().endsWith(":cancelled"))
			.extracting(NotificationRow::dedupeKey)
			.containsExactly("RULE:" + studyId + ":" + lastUpcomingRuleId + ":" + member.id() + ":cancelled");
	}

	@Test
	@DisplayName("변경 알림이 아직 안 나간 채로 취소되면 옛 변경 알림은 SKIPPED다: 나중에 나가 틀린 정보가 마지막에 남지 않게 (같은 스터디·사람의 더 새 규칙 알림이 있으면 옛것은 보내지 않음)")
	void olderRuleNoticeIsSkippedWhenNewerExists() {
		notifications.expireLeftovers();
		putRules(rules(Map.of("dailyGoal", 2)));
		putRules(rules(Map.of()));

		dispatcher.run();

		List<NotificationRow> rows = notifications.ofStudy(studyId, "RULE_CHANGED");
		assertThat(rows).hasSize(2);
		assertThat(rows.get(0).status()).isEqualTo("SKIPPED");
		assertThat(rows.get(1).dedupeKey()).endsWith(":cancelled");
		assertThat(rows.get(1).status()).isNotEqualTo("SKIPPED");
	}

	@Test
	@DisplayName("S25 후속: 규칙을 다시 바꾸면 아직 보내지 않은 옛 규칙 알림은 그 자리에서 SKIPPED다. 발송을 기다리는 규칙 알림은 스터디·사람마다 최신 것 하나뿐이다")
	void onlyLatestRuleNoticeStaysPending() {
		TestUser second = newUser("rule-notify-second");
		join(owner, studyId, second);
		putRules(rules(Map.of("dailyGoal", 2)));
		putRules(rules(Map.of("dailyGoal", 3)));
		putRules(rules(Map.of()));

		for (TestUser recipient : List.of(member, second)) {
			assertThat(noticesOf(recipient)).extracting(NotificationRow::status)
				.containsExactly("SKIPPED", "SKIPPED", "PENDING");
			assertThat(noticesOf(recipient).getLast().dedupeKey()).endsWith(":cancelled");
			assertThat(noticesOf(recipient)).as("보내 본 것이 아니다").allSatisfy(row -> assertThat(row.attempts()).isZero());
		}
	}

	@Test
	@DisplayName("S25 후속: 다시 보내기를 기다리던 옛 규칙 알림을 정리하면 지난 실패 까닭도 지운다 (발송기가 SKIPPED로 끝낼 때와 같음)")
	void supersededNoticeForgetsItsLastError() {
		long retrying = notifications.insertPending("RULE_CHANGED", studyId, member.id(), null, "{}", MID_SEASON,
				MID_SEASON.plus(Duration.ofHours(1)));
		jdbc.sql("update studybot.notifications set attempts = 1, last_error = 'HTTP_503' where id = :id")
			.param("id", retrying)
			.update();

		assertThat(putRules(rules(Map.of("dailyGoal", 2)))).hasStatus(HttpStatus.OK);

		NotificationRow row = notifications.byId(retrying);
		assertThat(row.status()).isEqualTo("SKIPPED");
		assertThat(row.lastError()).isNull();
		assertThat(row.attempts()).isEqualTo(1);
	}

	@Test
	@DisplayName("S25 후속: 옛 규칙 알림을 정리할 때 보내는 중이거나 끝난 것, 다른 종류, 다른 스터디의 알림은 건드리지 않는다")
	void supersedingLeavesOtherNotificationsAlone() {
		String anyPayload = "{}";
		Instant expiresAt = MID_SEASON.plus(Duration.ofHours(1));
		long sending = notifications.insertPending("RULE_CHANGED", studyId, member.id(), null, anyPayload, MID_SEASON, expiresAt);
		notifications.markSending(sending, expiresAt);
		long expired = notifications.insertPending("RULE_CHANGED", studyId, member.id(), null, anyPayload, MID_SEASON, expiresAt);
		jdbc.sql("update studybot.notifications set status = 'EXPIRED' where id = :id").param("id", expired).update();
		long reminder = notifications.insertPending("REMINDER", studyId, member.id(), null, anyPayload, MID_SEASON, expiresAt);
		TestUser otherOwner = newUser("rule-notify-other-owner");
		long otherStudy = createStudy(otherOwner, "GROUP");
		join(otherOwner, otherStudy, member);
		long otherNotice = notifications.insertPending("RULE_CHANGED", otherStudy, member.id(), null, anyPayload, MID_SEASON, expiresAt);

		assertThat(putRules(rules(Map.of("dailyGoal", 2)))).hasStatus(HttpStatus.OK);

		assertThat(notifications.byId(sending).status()).isEqualTo("SENDING");
		assertThat(notifications.byId(expired).status()).isEqualTo("EXPIRED");
		assertThat(notifications.byId(reminder).status()).isEqualTo("PENDING");
		assertThat(notifications.byId(otherNotice).status()).isEqualTo("PENDING");
	}

	@Test
	@DisplayName("S25 후속: 발송기가 잡고 있는 옛 규칙 알림은 기다리지 않는다. 남은 것은 발송 직전 재확인이 건너뛴다")
	void ruleChangeDoesNotWaitForDispatcherLock() throws Exception {
		notifications.expireLeftovers();
		putRules(rules(Map.of("dailyGoal", 2)));
		long old = noticesOf(member).getFirst().id();

		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			jdbc.sql("select id from studybot.notifications where id = :id for update").param("id", old).query(Long.class).single();
			MvcTestResult changed = CompletableFuture.supplyAsync(() -> putRules(rules(Map.of("dailyGoal", 3))))
				.orTimeout(20, TimeUnit.SECONDS)
				.join();
			assertThat(changed).hasStatus(HttpStatus.OK);
		});
		assertThat(noticesOf(member)).extracting(NotificationRow::status).containsExactly("PENDING", "PENDING");

		dispatcher.run();

		assertThat(notifications.byId(old).status()).isEqualTo("SKIPPED");
		assertThat(noticesOf(member).getLast().status()).isNotIn("SKIPPED", "PENDING");
	}

	@Test
	@DisplayName("바꾸고 취소하기를 두 번 하면 취소 알림도 두 번이다 (취소된 버전 ID가 달라 키가 겹치지 않음)")
	void cancellingTwiceMakesTwoCancelNotifications() {
		putRules(rules(Map.of("dailyGoal", 2)));
		putRules(rules(Map.of()));
		putRules(rules(Map.of("dailyGoal", 3)));
		putRules(rules(Map.of()));

		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).filteredOn(row -> row.dedupeKey().endsWith(":cancelled"))
			.extracting(NotificationRow::dedupeKey)
			.doesNotHaveDuplicates()
			.hasSize(2);
	}

	@Test
	@DisplayName("1기 시작 전에 지금 규칙과 같게 보내면(버전은 다시 저장되지만 내용이 같음) 알림이 없다 (S13 만들 것 4, R2 '바뀌면 알림', S13 PR 판단 기록)")
	void sameRulesBeforeFirstSeasonMakeNoNotification() {
		setClock(CREATED_AT);

		assertThat(putRules(rules(Map.of()))).hasStatus(HttpStatus.OK);

		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).isEmpty();
	}

	@Test
	@DisplayName("같은 예정 변경을 다시 보내면(예정 버전이 새 ID로 다시 저장되지만 내용이 같음) 알림을 또 만들지 않는다 (S13 만들 것 4, S13 PR 판단 기록)")
	void sameUpcomingChangeTwiceMakesOneNotification() {
		assertThat(putRules(rules(Map.of("dailyGoal", 2)))).hasStatus(HttpStatus.OK);
		assertThat(putRules(rules(Map.of("dailyGoal", 2)))).hasStatus(HttpStatus.OK);

		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).hasSize(1);
	}

	@Test
	@DisplayName("알림을 만든 뒤 탈퇴했으면 보내기 직전에 SKIPPED다 (사람이 정함 2026-11-27 '탈퇴한 멤버에게 보내지 않음')")
	void memberWhoLeftAfterChangeIsSkippedWhenSending() {
		notifications.expireLeftovers();
		assertThat(putRules(rules(Map.of("dailyGoal", 2)))).hasStatus(HttpStatus.OK);
		assertThat(delete(member, "/api/studies/" + studyId + "/members/me")).hasStatus(HttpStatus.NO_CONTENT);

		dispatcher.run();

		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).singleElement()
			.extracting(NotificationRow::status)
			.isEqualTo("SKIPPED");
	}

	@Test
	@DisplayName("탈퇴한 멤버에게는 보내지 않는다")
	void memberWhoLeftIsNotNotified() {
		assertThat(delete(member, "/api/studies/" + studyId + "/members/me")).hasStatus(HttpStatus.NO_CONTENT);

		assertThat(putRules(rules(Map.of("dailyGoal", 2)))).hasStatus(HttpStatus.OK);

		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).isEmpty();
	}

	@Test
	@DisplayName("알림 행은 규칙 변경과 같은 트랜잭션에 들어간다: 커밋 전 같은 트랜잭션에서 이미 보이고, 규칙 변경이 롤백되면 알림도 남지 않는다")
	void rolledBackChangeLeavesNoNotification() {
		long before = latestRuleId();
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);

		transaction.executeWithoutResult(status -> {
			assertThat(putRules(rules(Map.of("dailyGoal", 2)))).hasStatus(HttpStatus.OK);
			// 커밋 뒤 이벤트였다면 아직 없다. 같은 트랜잭션(같은 연결)이라 커밋 전에 보인다.
			assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).hasSize(1);
			status.setRollbackOnly();
		});

		assertThat(latestRuleId()).isEqualTo(before);
		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).isEmpty();
	}

	@Test
	@DisplayName("다시 바꾸면 새 마지막 버전으로 새 알림을 만든다 (예정 버전은 바꿀 때마다 새 ID)")
	void secondChangeMakesAnotherNotification() {
		putRules(rules(Map.of("dailyGoal", 2)));
		putRules(rules(Map.of("dailyGoal", 3)));

		assertThat(notifications.ofStudy(studyId, "RULE_CHANGED")).extracting(NotificationRow::dedupeKey)
			.hasSize(2)
			.last()
			.isEqualTo("RULE:" + studyId + ":" + latestRuleId() + ":" + member.id());
	}

	private List<NotificationRow> noticesOf(TestUser recipient) {
		return notifications.ofStudy(studyId, "RULE_CHANGED").stream().filter(row -> row.userId() == recipient.id()).toList();
	}

	private MvcTestResult putRules(String body) {
		ObjectNode node = (ObjectNode) JSON.readTree(body);
		node.put("basedOnRuleId", latestRuleId());
		return putJson(owner, "/api/studies/" + studyId + "/rules", JSON.writeValueAsString(node));
	}

	private long latestRuleId() {
		return jdbc.sql("select id from studybot.study_rules where study_id = :studyId order by effective_from desc limit 1")
			.param("studyId", studyId)
			.query(Long.class)
			.single();
	}

	/** R1 기본값으로 채운 규칙 전체에 바꿀 값만 덮어쓴다 (스터디 만들 때의 기본 규칙과 같음). */
	private static String rules(Map<String, Object> overrides) {
		ObjectNode node = JSON.createObjectNode();
		node.put("dailyGoal", 1);
		node.put("dayBoundary", "00:00");
		node.put("graceMinutes", 30);
		node.set("restDays", JSON.createArrayNode());
		node.put("penaltyType", "NONE");
		node.put("fineAmount", 1000);
		node.put("exemptionsPerSeason", 4);
		node.put("reminderOffsetMinutes", 120);
		node.put("selfReportMode", "IMMEDIATE");
		node.put("seasonLengthDays", 28);
		node.put("showFineAmount", false);
		overrides.forEach((key, value) -> node.set(key, JSON.valueToTree(value)));
		return JSON.writeValueAsString(node);
	}

}
