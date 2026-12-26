package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.JudgmentRows.SeasonRow;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.LockWaiters;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 내보내기·닫기와 겹친 쓰기 (S23 만들 것 4, 결정 006). 테스트가 스터디 행을 먼저 잡고 두 작업을 정한 순서로 기다리게 한 뒤 놓아 준다. PostgreSQL은
 * 같은 행을 기다리는 트랜잭션을 기다린 순서대로 깨운다.
 */
class StudyClosingConcurrencyIntegrationTest extends StudyClosingTestSupport {

	@Test
	@DisplayName("S23: 내보내기가 먼저면 겹친 초대 수락은 409이고 다시 가입되지 않는다")
	void removalThenAccept() throws Exception {
		LedgerStudy study = study("s23-race-remove-first", "NONE");
		String token = invite(study);

		List<Integer> statuses = inOrder(study, () -> remove(study), () -> accept(study.memberId(), token));

		assertThat(statuses).containsExactly(204, 409);
		assertThat(activeUserIds(study)).containsExactly(study.ownerId());
	}

	@Test
	@DisplayName("S23: 이미 멤버인 사람의 수락이 먼저면 성공이고, 이어서 내보내기도 성공한다. 멤버십은 하나다")
	void acceptThenRemoval() throws Exception {
		LedgerStudy study = study("s23-race-accept-first", "NONE");
		String token = invite(study);

		List<Integer> statuses = inOrder(study, () -> accept(study.memberId(), token), () -> remove(study));

		assertThat(statuses).containsExactly(200, 204);
		assertThat(activeUserIds(study)).containsExactly(study.ownerId());
		assertThat(jdbc.sql("select count(*) from studybot.memberships where study_id = :s and user_id = :u")
			.param("s", study.studyId())
			.param("u", study.memberId())
			.query(Long.class)
			.single()).isOne();
	}

	@Test
	@DisplayName("S23 (T20): 정원 30명일 때 내보내기 뒤에 온 수락은 빈자리에 들어가고, 앞에 온 수락은 정원에 막힌다. 정원을 넘지 않는다")
	void removalFreesOneSeat() throws Exception {
		LedgerStudy removalFirst = fullStudy("s23-seat-a");
		LedgerStudy acceptFirst = fullStudy("s23-seat-b");
		String tokenA = invite(removalFirst);
		String tokenB = invite(acceptFirst);
		long joiner = rows.newUser("s23-seat-joiner");

		assertThat(inOrder(removalFirst, () -> remove(removalFirst), () -> accept(joiner, tokenA)))
			.containsExactly(204, 200);
		assertThat(inOrder(acceptFirst, () -> accept(joiner, tokenB), () -> remove(acceptFirst)))
			.containsExactly(409, 204);

		assertThat(activeUserIds(removalFirst)).hasSize(30);
		assertThat(activeUserIds(acceptFirst)).hasSize(29);
	}

	@Test
	@DisplayName("S23: 위임이 먼저면 옛 방장의 내보내기는 403이고, 내보내기가 먼저면 위임이 400이다. 방장은 늘 한 명이고 지금 멤버다")
	void removalAndDelegation() throws Exception {
		LedgerStudy delegateFirst = study("s23-delegate-a", "NONE");
		LedgerStudy removeFirst = study("s23-delegate-b", "NONE");

		assertThat(inOrder(delegateFirst, () -> delegate(delegateFirst), () -> remove(delegateFirst)))
			.containsExactly(200, 403);
		assertThat(inOrder(removeFirst, () -> remove(removeFirst), () -> delegate(removeFirst)))
			.containsExactly(204, 400);

		assertThat(owners(delegateFirst)).containsExactly(delegateFirst.memberId());
		assertThat(notifications.ownerOf(delegateFirst.studyId())).isEqualTo(delegateFirst.memberId());
		assertThat(owners(removeFirst)).containsExactly(removeFirst.ownerId());
		assertThat(notifications.ownerOf(removeFirst.studyId())).isEqualTo(removeFirst.ownerId());
	}

	@Test
	@DisplayName("S05 후속: 위임이 먼저면 겹친 옛 방장의 초대 만들기는 403이고, 초대 만들기가 먼저면 위임이 그 링크도 끈다. 옛 방장의 링크는 남지 않는다")
	void delegationAndNewInvitation() throws Exception {
		LedgerStudy delegateFirst = study("s05-delegate-invite-a", "NONE");
		LedgerStudy inviteFirst = study("s05-delegate-invite-b", "NONE");

		assertThat(inOrder(delegateFirst, () -> delegate(delegateFirst), () -> newInvitation(delegateFirst)))
			.containsExactly(200, 403);
		assertThat(inOrder(inviteFirst, () -> newInvitation(inviteFirst), () -> delegate(inviteFirst)))
			.containsExactly(201, 200);

		assertThat(usableInvitations(delegateFirst)).isZero();
		assertThat(usableInvitations(inviteFirst)).isZero();
	}

	@Test
	@DisplayName("S05 후속: 초대 만들기가 먼저면 모두 끄기가 그 링크도 끄고, 모두 끄기가 먼저면 그 뒤에 만든 링크는 쓸 수 있다")
	void turningOffAndNewInvitation() throws Exception {
		LedgerStudy inviteFirst = study("s05-off-invite-a", "NONE");
		LedgerStudy offFirst = study("s05-off-invite-b", "NONE");

		assertThat(inOrder(inviteFirst, () -> newInvitation(inviteFirst), () -> turnOff(inviteFirst)))
			.containsExactly(201, 204);
		assertThat(inOrder(offFirst, () -> turnOff(offFirst), () -> newInvitation(offFirst))).containsExactly(204, 201);

		assertThat(usableInvitations(inviteFirst)).isZero();
		assertThat(usableInvitations(offFirst)).isOne();
	}

	@Test
	@DisplayName("S05 후속: 모두 끄기가 먼저 커밋되면 겹친 하나 철회는 성공하되 처음 철회한 시각을 덮지 않는다")
	void turningOffAndRevokingOne() throws Exception {
		LedgerStudy study = study("s05-off-revoke-one", "NONE");
		invite(study);
		long invitationId = jdbc.sql("select id from studybot.invitations where study_id = :id")
			.param("id", study.studyId())
			.query(Long.class)
			.single();
		Instant turnedOffAt = clock.instant().minusSeconds(60);

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<Integer> revokeOne = new TransactionTemplate(transactionManager).execute(status -> {
				jdbc.sql("update studybot.invitations set revoked_at = :at where study_id = :id and revoked_at is null")
					.param("at", Timestamp.from(turnedOffAt))
					.param("id", study.studyId())
					.update();
				Future<Integer> running = executor.submit(() -> revoke(study, invitationId));
				await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("invitations") == 1);
				return running;
			});
			assertThat(revokeOne.get(30, TimeUnit.SECONDS)).isEqualTo(204);
		}

		assertThat(jdbc.sql("select revoked_at from studybot.invitations where id = :id")
			.param("id", invitationId)
			.query((rs, rowNum) -> rs.getTimestamp(1).toInstant())
			.single()).isEqualTo(turnedOffAt);
	}

	@Test
	@DisplayName("S05 후속: 초대 만들기가 먼저면 만들어지고, 닫기 예약이 먼저면 겹친 초대 만들기는 409다")
	void closingAndNewInvitation() throws Exception {
		LedgerStudy inviteFirst = study("s05-close-invite-a", "NONE");
		LedgerStudy closeFirst = study("s05-close-invite-b", "NONE");

		assertThat(inOrder(inviteFirst, () -> newInvitation(inviteFirst), () -> schedule(inviteFirst)))
			.containsExactly(201, 200);
		assertThat(inOrder(closeFirst, () -> schedule(closeFirst), () -> newInvitation(closeFirst)))
			.containsExactly(200, 409);

		assertThat(usableInvitations(closeFirst)).isZero();
	}

	@Test
	@DisplayName("S23: 초대 수락이 먼저면 가입하고, 닫기 예약이 먼저면 수락은 409다")
	void closingAndAccept() throws Exception {
		LedgerStudy acceptFirst = study("s23-close-accept-a", "NONE");
		LedgerStudy closeFirst = study("s23-close-accept-b", "NONE");
		String tokenA = invite(acceptFirst);
		String tokenB = invite(closeFirst);
		long joiner = rows.newUser("s23-close-joiner");

		assertThat(inOrder(acceptFirst, () -> accept(joiner, tokenA), () -> schedule(acceptFirst)))
			.containsExactly(200, 200);
		assertThat(inOrder(closeFirst, () -> schedule(closeFirst), () -> accept(joiner, tokenB)))
			.containsExactly(200, 409);

		assertThat(activeUserIds(acceptFirst)).hasSize(3);
		assertThat(activeUserIds(closeFirst)).hasSize(2);
	}

	@RepeatedTest(3)
	@DisplayName("S23 (5.10): 전날을 판정하는 배치와 닫기 예약이 겹쳐도 진행 지점과 예약을 모두 지키고, 기수 행은 하나씩이다")
	void closingWhileTheBatchRuns() throws Exception {
		LedgerStudy study = study("s23-close-batch", "FINE");
		judgments.setLastJudgedDay(study.studyId(), NOV_19.minusDays(1));
		clock.setInstant(seoul(NOV_20, 0, 40));

		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<JudgmentSummary> judging = executor.submit(() -> batch.judgeStudy(study.studyId()));
			Future<Integer> closing = executor.submit(() -> schedule(study));
			assertThat(judging.get(30, TimeUnit.SECONDS).errors()).as("판정 배치 오류").isZero();
			assertThat(closing.get(30, TimeUnit.SECONDS)).isEqualTo(200);
		}

		assertThat(judgments.lastJudgedDay(study.studyId())).isEqualTo(NOV_19);
		assertThat(closingDay(study.studyId())).isEqualTo(NOV_20);
		assertThat(status(study.studyId())).isEqualTo("ACTIVE");
		assertThat(judgments.seasons(study.studyId())).extracting(SeasonRow::seq, SeasonRow::endDay, SeasonRow::status)
			.containsExactly(tuple(1, NOV_20, "ACTIVE"), tuple(2, DEC_26, "CANCELLED"));
	}

	@Test
	@DisplayName("S23: 두 배치가 닫히는 날을 겹쳐 판정해도 닫기와 기수 전환은 한 번이다")
	void twoBatchesCloseOnce() throws Exception {
		LedgerStudy study = study("s23-two-batches", "FINE");
		close(study);
		clock.setInstant(JUDGE_AT);

		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<JudgmentSummary> first = executor.submit(() -> batch.judgeStudy(study.studyId()));
			Future<JudgmentSummary> second = executor.submit(() -> batch.judgeStudy(study.studyId()));
			assertThat(first.get(30, TimeUnit.SECONDS).errors()).as("판정 배치 오류").isZero();
			assertThat(second.get(30, TimeUnit.SECONDS).errors()).as("판정 배치 오류").isZero();
		}

		assertThat(status(study.studyId())).isEqualTo("CLOSED");
		assertThat(ledger.entries(study.studyId())).hasSize(2);
		assertThat(judgments.seasons(study.studyId())).extracting(SeasonRow::seq, SeasonRow::status)
			.containsExactly(tuple(1, "SETTLING"), tuple(2, "CANCELLED"));
		assertThat(notifications.ofStudy(study.studyId(), "DAILY_RESULT")).hasSize(1);
	}

	@Test
	@DisplayName("S23: 예약과 취소가 겹쳐도 닫히는 날과 기수 행이 서로 맞다")
	void closingAndCancelling() throws Exception {
		LedgerStudy study = study("s23-close-cancel", "NONE");

		assertThat(inOrder(study, () -> schedule(study), () -> cancel(study))).containsExactly(200, 200);
		assertThat(closingDay(study.studyId())).isNull();
		assertThat(judgments.seasons(study.studyId())).extracting(SeasonRow::seq, SeasonRow::endDay, SeasonRow::status)
			.containsExactly(tuple(1, NOV_28, "ACTIVE"), tuple(2, DEC_26, "SCHEDULED"));

		assertThat(inOrder(study, () -> cancel(study), () -> schedule(study))).containsExactly(200, 200);
		assertThat(closingDay(study.studyId())).isEqualTo(NOV_20);
		assertThat(judgments.seasons(study.studyId())).extracting(SeasonRow::seq, SeasonRow::endDay, SeasonRow::status)
			.containsExactly(tuple(1, NOV_20, "ACTIVE"), tuple(2, DEC_26, "CANCELLED"));
	}

	/** 스터디 행을 잡은 채 {@code first}, {@code second} 순서로 기다리게 하고 놓아 준다. 응답 상태를 그 순서로 돌려준다. */
	private List<Integer> inOrder(LedgerStudy study, Callable<Integer> first, Callable<Integer> second) throws Exception {
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			List<Future<Integer>> running = new TransactionTemplate(transactionManager).execute(status -> {
				jdbc.sql("select id from studybot.studies where id = :id for no key update")
					.param("id", study.studyId())
					.query(Long.class)
					.single();
				Future<Integer> firstRun = executor.submit(first);
				awaitWaiters(1);
				Future<Integer> secondRun = executor.submit(second);
				awaitWaiters(2);
				return List.of(firstRun, secondRun);
			});
			return List.of(running.get(0).get(30, TimeUnit.SECONDS), running.get(1).get(30, TimeUnit.SECONDS));
		}
	}

	private void awaitWaiters(int count) {
		await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("studies") == count);
	}

	private LedgerStudy fullStudy(String prefix) {
		LedgerStudy study = study(prefix, "NONE");
		for (int i = 0; i < 28; i++) {
			rows.join(study.studyId(), rows.newUser(prefix + "-filler"), NOV_19);
		}
		return study;
	}

	private String invite(LedgerStudy study) {
		return TestApi
			.json(api.postJson(study.ownerId(), "/api/studies/{id}/invitations", "{\"maxUses\": 5}", study.studyId()))
			.get("token")
			.asString();
	}

	private int newInvitation(LedgerStudy study) {
		return api.postJson(study.ownerId(), "/api/studies/{id}/invitations", "{}", study.studyId())
			.getResponse()
			.getStatus();
	}

	private int turnOff(LedgerStudy study) {
		return api.delete(study.ownerId(), "/api/studies/{id}/invitations", study.studyId()).getResponse().getStatus();
	}

	private int revoke(LedgerStudy study, long invitationId) {
		return api
			.delete(study.ownerId(), "/api/studies/{id}/invitations/{invitationId}", study.studyId(), invitationId)
			.getResponse()
			.getStatus();
	}

	private long usableInvitations(LedgerStudy study) {
		return jdbc.sql("select count(*) from studybot.invitations where study_id = :id and revoked_at is null")
			.param("id", study.studyId())
			.query(Long.class)
			.single();
	}

	private int accept(long userId, String token) {
		return api.postJson(userId, "/api/invitations/{token}/accept", "{}", token).getResponse().getStatus();
	}

	private int remove(LedgerStudy study) {
		return api.delete(study.ownerId(), "/api/studies/{id}/members/{userId}", study.studyId(), study.memberId())
			.getResponse()
			.getStatus();
	}

	private int delegate(LedgerStudy study) {
		return api.patchJson(study.ownerId(), "/api/studies/{id}", "{\"ownerUserId\": " + study.memberId() + "}",
				study.studyId())
			.getResponse()
			.getStatus();
	}

	private int schedule(LedgerStudy study) {
		return api.postJson(study.ownerId(), "/api/studies/{id}/closing", "{}", study.studyId()).getResponse().getStatus();
	}

	private int cancel(LedgerStudy study) {
		return api.delete(study.ownerId(), "/api/studies/{id}/closing", study.studyId()).getResponse().getStatus();
	}

	private List<Long> activeUserIds(LedgerStudy study) {
		return jdbc.sql("select user_id from studybot.memberships where study_id = :id and left_at is null order by id")
			.param("id", study.studyId())
			.query(Long.class)
			.list();
	}

	private List<Long> owners(LedgerStudy study) {
		return jdbc.sql("""
				select user_id from studybot.memberships where study_id = :id and left_at is null and role = 'OWNER'
				""").param("id", study.studyId()).query(Long.class).list();
	}

}
