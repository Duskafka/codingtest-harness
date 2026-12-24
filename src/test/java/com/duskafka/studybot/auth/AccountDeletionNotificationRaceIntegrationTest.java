package com.duskafka.studybot.auth;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.LockWaiters;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.notification.NotificationRows.NotificationRow;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.study.JudgingDays;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S15 후속: 스터디 행을 잠근 채 사람에게 보낼 알림 행을 넣는 쓰기(규칙 변경, 하루 판정 마치기)와 계정 삭제의 잠금 순서 (결정 제안서 011 '잠금').
 *
 * <p>알림 행의 FK 확인은 받는 사람의 사용자 행을 {@code FOR KEY SHARE}로 잡는다. 계정 삭제는 사용자 행을 잠근 뒤 스터디 행을 잠근다. 순서가 반대라 둘이
 * 겹치면 교착이 나서 한쪽이 실패했다. 받는 사람의 사용자 행을 스터디 행보다 먼저 잡게 해 순서를 맞춘다.
 *
 * <p>순서를 재현하려고 테스트가 스터디 행을 먼저 잠그고, 두 작업이 정한 순서로 기다리게 한 뒤 푼다. 판정 배치는 기수를 준비할 때도 스터디 행을 잠가서, 여기서는
 * 진행 지점을 올리는 {@link JudgingDays#markJudged}만 부른다.
 */
@IntegrationTest
class AccountDeletionNotificationRaceIntegrationTest {

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private JudgingDays judgingDays;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private NotificationRows notifications;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		notifications = new NotificationRows(jdbc);
		api = new TestApi(mvc, jdbc);
		clock.setInstant(seoul(NOV_21, 0, 40));
	}

	@ParameterizedTest(name = "규칙 변경이 먼저: {0}")
	@ValueSource(booleans = { true, false })
	@DisplayName("S15 후속: 규칙 변경과 멤버의 계정 삭제가 겹쳐도 교착 없이 둘 다 끝나고, 남은 멤버는 규칙 변경 알림을 받는다")
	void ruleChangeAndDeletionOfMember(boolean ruleChangeFirst) {
		LedgerStudy study = study("race-rule");
		long staying = rows.newUser("race-rule-staying");
		rows.join(study.studyId(), staying, NOV_1);

		Overlapped<MvcTestResult> result = overlapWithDeletion(study, study.memberId(), ruleChangeFirst,
				() -> changeRules(study));

		assertThat(result.work()).as("규칙 변경").hasStatus(HttpStatus.OK);
		assertThat(result.deletion()).as("계정 삭제").hasStatus(HttpStatus.OK);
		assertThat(receivers(study, "RULE_CHANGED")).as("먼저 삭제한 사람에게는 만들지 않는다")
			.isEqualTo(ruleChangeFirst ? List.of(study.memberId(), staying) : List.of(staying));
		assertThat(activeUserIds(study)).containsExactly(study.ownerId(), staying);
	}

	@ParameterizedTest(name = "규칙 변경이 먼저: {0}")
	@ValueSource(booleans = { true, false })
	@DisplayName("S15 후속 (5.8 '빠지는 건 안 돼요'): 다른 스터디의 방장이라 계정 삭제가 409로 거절된 멤버도, 겹친 규칙 변경의 알림을 받는다")
	void ruleChangeAndRejectedDeletionOfMember(boolean ruleChangeFirst) {
		LedgerStudy study = study("race-rule-rejected");
		long ownedStudyId = rows.newStudy(SEOUL);
		rows.joinAsOwner(ownedStudyId, study.memberId(), NOV_1);
		rows.join(ownedStudyId, rows.newUser("race-rule-other-member"), NOV_1);

		Overlapped<MvcTestResult> result = overlapWithDeletion(study, study.memberId(), ruleChangeFirst,
				() -> changeRules(study));

		assertThat(result.work()).as("규칙 변경").hasStatus(HttpStatus.OK);
		assertOwnsStudy(result.deletion());
		assertThat(receivers(study, "RULE_CHANGED")).containsExactly(study.memberId());
	}

	@ParameterizedTest(name = "그 사람이 계정을 삭제하는 중: {0}")
	@ValueSource(booleans = { false, true })
	@DisplayName("S15 후속: 규칙 변경이 스터디 행을 기다리는 사이 들어온 멤버도 알림을 받는다. 그 사람이 벌써 계정을 삭제하는 중이면 기다리지 않고 뺀다")
	void memberWhoJoinsWhileTheRuleChangeWaits(boolean deletingAccount) {
		LedgerStudy study = study("race-rule-joiner");
		long joiner = rows.newUser("race-rule-joiner");
		// 가입 INSERT의 FK도 사용자 행을 잡아서, 나갔던 멤버십을 되살려 가입을 흉내 낸다
		long membershipId = rows.join(study.studyId(), joiner, NOV_1);
		rows.leave(membershipId, seoul(NOV_19, 12, 0));

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			MvcTestResult changed = new TransactionTemplate(transactionManager).execute(status -> {
				if (deletingAccount) {
					jdbc.sql("select id from studybot.users where id = :id for update")
						.param("id", joiner)
						.query(Long.class)
						.single();
				}
				return changingWhileWaiting(executor, study, () -> changeRules(study),
						() -> jdbc.sql("update studybot.memberships set left_at = null where id = :id")
							.param("id", membershipId)
							.update());
			});

			assertThat(changed).as("규칙 변경").hasStatus(HttpStatus.OK);
		}
		assertThat(receivers(study, "RULE_CHANGED"))
			.isEqualTo(deletingAccount ? List.of(study.memberId()) : List.of(study.memberId(), joiner));
	}

	@ParameterizedTest(name = "판정이 먼저: {0}")
	@ValueSource(booleans = { true, false })
	@DisplayName("S15 후속 (결정 제안서 010): 하루 판정을 마치는 순간 방장이 계정을 삭제하려다 409로 거절돼도, 교착 없이 진행 지점이 올라가고 방장은 결과 알림을 받는다")
	void judgedDayAndRejectedDeletionOfOwner(boolean judgingFirst) {
		LedgerStudy study = study("race-result");

		Overlapped<Boolean> result = overlapWithDeletion(study, study.ownerId(), judgingFirst, () -> finishNov20(study));

		assertThat(result.work()).as("진행 지점을 올림").isTrue();
		assertOwnsStudy(result.deletion());
		assertThat(receivers(study, "DAILY_RESULT")).containsExactly(study.ownerId());
	}

	@ParameterizedTest(name = "판정이 먼저: {0}")
	@ValueSource(booleans = { true, false })
	@DisplayName("S15 후속 (R14 예외): 하루 판정을 마치는 순간 혼자 남은 방장이 계정을 삭제하면 교착 없이 스터디가 닫힌다. 삭제가 먼저면 그날은 지나가지 않고 알림도 만들지 않는다")
	void judgedDayAndDeletionOfSoleOwner(boolean judgingFirst) {
		LedgerStudy study = study("race-result-sole");
		rows.leave(study.membershipId(), seoul(NOV_20, 12, 0));

		Overlapped<Boolean> result = overlapWithDeletion(study, study.ownerId(), judgingFirst, () -> finishNov20(study));

		assertThat(result.deletion()).as("계정 삭제").hasStatus(HttpStatus.OK);
		assertThat(jdbc.sql("select status from studybot.studies where id = :id")
			.param("id", study.studyId())
			.query(String.class)
			.single()).isEqualTo("CLOSED");
		assertThat(result.work()).as("진행 지점을 올림").isEqualTo(judgingFirst);
		assertThat(receivers(study, "DAILY_RESULT")).isEqualTo(judgingFirst ? List.of(study.ownerId()) : List.of());
	}

	@Test
	@DisplayName("S15 후속 (결정 제안서 010): 진행 지점을 올리려고 기다리는 사이 방장이 바뀌면 이번에는 올리지 않고, 다음 실행이 새 방장에게 결과를 알린다")
	void ownerChangesWhileFinishingTheDay() {
		LedgerStudy study = study("race-result-delegated");

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			boolean advanced = changingWhileWaiting(executor, study, () -> finishNov20(study),
					() -> assertThat(api.patchJson(study.ownerId(), "/api/studies/{id}",
							"{\"ownerUserId\": " + study.memberId() + "}", study.studyId()))
						.hasStatus(HttpStatus.OK));

			assertThat(advanced).as("진행 지점을 올림").isFalse();
		}
		assertThat(receivers(study, "DAILY_RESULT")).isEmpty();
		assertThat(finishNov20(study)).as("다음 실행").isTrue();
		assertThat(receivers(study, "DAILY_RESULT")).containsExactly(study.memberId());
	}

	/** 방장과 멤버 한 명이 있고, 11-19까지 지나갔고, 11-20은 방장의 판정 결과만 남아 있는 스터디. */
	private LedgerStudy study(String prefix) {
		LedgerStudy study = new LedgerRows(jdbc).study(prefix, "NONE", 1000);
		notifications.setOwner(study.studyId(), study.ownerId());
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", NOV_19)
			.param("id", study.studyId())
			.update();
		rows.markJudged(study.studyId(), study.ownerId(), NOV_20, "SUCCESS");
		return study;
	}

	private MvcTestResult changeRules(LedgerStudy study) {
		long ruleId = jdbc.sql("select id from studybot.study_rules where study_id = :id")
			.param("id", study.studyId())
			.query(Long.class)
			.single();
		return api.putJson(study.ownerId(), "/api/studies/{id}/rules", """
				{"basedOnRuleId": %d, "dailyGoal": 2, "dayBoundary": "00:00", "graceMinutes": 30, "restDays": [],
				"penaltyType": "NONE", "fineAmount": 1000, "exemptionsPerSeason": 4, "reminderOffsetMinutes": 120,
				"selfReportMode": "IMMEDIATE", "seasonLengthDays": 28, "showFineAmount": false}
				""".formatted(ruleId), study.studyId());
	}

	private boolean finishNov20(LedgerStudy study) {
		return judgingDays.markJudged(study.studyId(), NOV_20);
	}

	private static void assertOwnsStudy(MvcTestResult deletion) {
		assertThat(deletion).as("계정 삭제").hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(deletion).path("code").asString("(없음)")).isEqualTo("OWNS_STUDY");
	}

	private List<Long> receivers(LedgerStudy study, String type) {
		return notifications.ofStudy(study.studyId(), type).stream().map(NotificationRow::userId).toList();
	}

	private List<Long> activeUserIds(LedgerStudy study) {
		return jdbc.sql("select user_id from studybot.memberships where study_id = :id and left_at is null order by id")
			.param("id", study.studyId())
			.query(Long.class)
			.list();
	}

	/** 스터디 행을 잠근 채 {@code work}와 계정 삭제를 정한 순서로 기다리게 하고 푼다. */
	private <T> Overlapped<T> overlapWithDeletion(LedgerStudy study, long deletedUserId, boolean workFirst, Supplier<T> work) {
		CompletableFuture<T> working = new CompletableFuture<>();
		CompletableFuture<MvcTestResult> deleting = new CompletableFuture<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Runnable startWork = () -> working.completeAsync(work, executor);
			Runnable startDeletion = () -> deleting.completeAsync(() -> api.delete(deletedUserId, "/api/me"), executor);
			lockingStudy(study, () -> {
				(workFirst ? startWork : startDeletion).run();
				awaitWaiters(1);
				(workFirst ? startDeletion : startWork).run();
				awaitWaiters(2);
			});
			return new Overlapped<>(resultOf(working), resultOf(deleting));
		}
	}

	/** 스터디 행을 잠근 채 {@code work}를 기다리게 하고, {@code change}를 커밋하며 푼다. 바깥 트랜잭션이 잡은 잠금은 그대로다. */
	private <T> T changingWhileWaiting(ExecutorService executor, LedgerStudy study, Supplier<T> work, Runnable change) {
		CompletableFuture<T> working = new CompletableFuture<>();
		lockingStudy(study, () -> {
			working.completeAsync(work, executor);
			awaitWaiters(1);
			change.run();
		});
		return resultOf(working);
	}

	private void lockingStudy(LedgerStudy study, Runnable whileLocked) {
		TransactionTemplate blocker = new TransactionTemplate(transactionManager);
		blocker.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		blocker.executeWithoutResult(status -> {
			jdbc.sql("select id from studybot.studies where id = :id for no key update")
				.param("id", study.studyId())
				.query(Long.class)
				.single();
			whileLocked.run();
		});
	}

	/** 고치기 전과 뒤에 기다리는 행이 달라서 어느 행을 기다리는지는 가리지 않는다. */
	private void awaitWaiters(int count) {
		await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("") == count);
	}

	private static <T> T resultOf(CompletableFuture<T> running) {
		return running.orTimeout(20, TimeUnit.SECONDS).join();
	}

	private record Overlapped<T>(T work, MvcTestResult deletion) {
	}

}
