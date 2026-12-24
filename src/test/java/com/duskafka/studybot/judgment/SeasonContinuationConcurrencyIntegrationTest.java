package com.duskafka.studybot.judgment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.LockWaiters;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 이어가기 응답과 겹친 쓰기 (S27, 결정 006·020). 테스트가 스터디 행을 먼저 잡고 두 요청을 정한 순서로 기다리게 한 뒤 놓아 준다. PostgreSQL은 같은 행을
 * 기다리는 트랜잭션을 기다린 순서대로 깨운다.
 */
class SeasonContinuationConcurrencyIntegrationTest extends SeasonStopTestSupport {

	private static final Stop STAYS = new Stop(null, null, false);

	private static final Stop STOPS = new Stop(LEAVES_AT, LocalDate.of(2026, 11, 28), false);

	@Test
	@DisplayName("S27: 그만하기가 먼저면 겹친 위임은 409이고, 위임이 먼저면 그만하기가 409다. 방장은 어느 쪽이든 그만하지 않는다")
	void stopAndDelegation() throws Exception {
		LedgerStudy stopFirst = lastDayStudy("s27-race-delegate-a");
		LedgerStudy delegateFirst = lastDayStudy("s27-race-delegate-b");

		assertThat(inOrder(stopFirst, () -> stopStatus(stopFirst), () -> delegate(stopFirst))).containsExactly(200, 409);
		assertThat(inOrder(delegateFirst, () -> delegate(delegateFirst), () -> stopStatus(delegateFirst)))
			.containsExactly(200, 409);

		assertThat(stopOf(stopFirst)).isEqualTo(STOPS);
		assertThat(notifications.ownerOf(stopFirst.studyId())).isEqualTo(stopFirst.ownerId());
		assertThat(stopOf(delegateFirst)).isEqualTo(STAYS);
		assertThat(notifications.ownerOf(delegateFirst.studyId())).isEqualTo(delegateFirst.memberId());
	}

	@Test
	@DisplayName("S27: 그만하기가 먼저여도 겹친 닫기 예약이 그 탈퇴를 비우고, 닫기 예약이 먼저면 그만하기가 409다")
	void stopAndClosing() throws Exception {
		LedgerStudy stopFirst = lastDayStudy("s27-race-closing-a");
		LedgerStudy closeFirst = lastDayStudy("s27-race-closing-b");

		assertThat(inOrder(stopFirst, () -> stopStatus(stopFirst), () -> schedule(stopFirst))).containsExactly(200, 200);
		assertThat(inOrder(closeFirst, () -> schedule(closeFirst), () -> stopStatus(closeFirst))).containsExactly(200, 409);

		assertThat(stopOf(stopFirst)).isEqualTo(STAYS);
		assertThat(stopOf(closeFirst)).isEqualTo(STAYS);
	}

	@Test
	@DisplayName("S27: 그만하기가 먼저여도 겹친 내보내기는 바로 내보내고, 내보내기가 먼저면 그만하기가 404다")
	void stopAndRemoval() throws Exception {
		LedgerStudy stopFirst = lastDayStudy("s27-race-remove-a");
		LedgerStudy removeFirst = lastDayStudy("s27-race-remove-b");
		Stop removedNow = new Stop(clock.instant(), null, true);

		assertThat(inOrder(stopFirst, () -> stopStatus(stopFirst), () -> remove(stopFirst))).containsExactly(200, 204);
		assertThat(inOrder(removeFirst, () -> remove(removeFirst), () -> stopStatus(removeFirst))).containsExactly(204, 404);

		assertThat(stopOf(stopFirst)).isEqualTo(removedNow);
		assertThat(stopOf(removeFirst)).isEqualTo(removedNow);
	}

	@Test
	@DisplayName("S27: 그만하기와 계정 삭제가 겹치면 어느 쪽이 먼저든 삭제한 시각에 탈퇴한 것이고, 교착하지 않는다 (결정 011)")
	void stopAndAccountDeletion() throws Exception {
		LedgerStudy stopFirst = lastDayStudy("s27-race-delete-a");
		LedgerStudy deleteFirst = lastDayStudy("s27-race-delete-b");
		Stop leftNow = new Stop(clock.instant(), null, false);

		assertThat(inOrder(stopFirst, () -> stopStatus(stopFirst), () -> deleteAccount(stopFirst))).containsExactly(200, 200);
		assertThat(inOrder(deleteFirst, () -> deleteAccount(deleteFirst), () -> stopStatus(deleteFirst)))
			.containsExactly(200, 404);

		assertThat(stopOf(stopFirst)).isEqualTo(leftNow);
		assertThat(stopOf(deleteFirst)).isEqualTo(leftNow);
	}

	@Test
	@DisplayName("S27: 겹쳐 답하면 나중 답이 남는다")
	void lastAnswerWins() throws Exception {
		LedgerStudy stopLast = lastDayStudy("s27-race-stop-last");
		LedgerStudy continueLast = lastDayStudy("s27-race-continue-last");

		assertThat(inOrder(stopLast, () -> status(answer(stopLast, stopLast.memberId(), "CONTINUE")),
				() -> stopStatus(stopLast)))
			.containsExactly(200, 200);
		assertThat(inOrder(continueLast, () -> stopStatus(continueLast),
				() -> status(answer(continueLast, continueLast.memberId(), "CONTINUE"))))
			.containsExactly(200, 200);

		assertThat(stopOf(stopLast)).isEqualTo(STOPS);
		assertThat(stopOf(continueLast)).isEqualTo(STAYS);
	}

	@Test
	@DisplayName("S27: 잠금을 기다리는 사이 마지막 날이 끝나면 답할 수 없다. 이미 그만한 멤버는 그때 나갔으니 404다 (R13)")
	void deadlinePassesWhileWaiting() throws Exception {
		LedgerStudy undecided = lastDayStudy("s27-race-late-undecided");
		LedgerStudy stopped = stoppedStudy("s27-race-late-stopped");

		assertConflict(afterTheDeadline(undecided, () -> answer(undecided, undecided.memberId(), "STOP")),
				"CONTINUATION_CLOSED");
		assertThat(status(afterTheDeadline(stopped, () -> answer(stopped, stopped.memberId(), "CONTINUE")))).isEqualTo(404);

		assertThat(stopOf(undecided)).isEqualTo(STAYS);
		assertThat(stopOf(stopped)).isEqualTo(STOPS);
	}

	/** 스터디 행을 잡은 채 요청이 기다리게 하고, 마지막 날이 끝난 시각으로 옮긴 뒤 놓아 준다. */
	private MvcTestResult afterTheDeadline(LedgerStudy study, Callable<MvcTestResult> request) throws Exception {
		Instant before = clock.instant();
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<MvcTestResult> running = new TransactionTemplate(transactionManager).execute(status -> {
				lock(study);
				Future<MvcTestResult> run = executor.submit(request);
				awaitWaiters(1);
				clock.setInstant(LEAVES_AT);
				return run;
			});
			return running.get(30, TimeUnit.SECONDS);
		}
		finally {
			clock.setInstant(before);
		}
	}

	/** 스터디 행을 잡은 채 {@code first}, {@code second} 순서로 기다리게 하고 놓아 준다. 응답 상태를 그 순서로 돌려준다. */
	private List<Integer> inOrder(LedgerStudy study, Callable<Integer> first, Callable<Integer> second) throws Exception {
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			List<Future<Integer>> running = new TransactionTemplate(transactionManager).execute(status -> {
				lock(study);
				Future<Integer> firstRun = executor.submit(first);
				awaitWaiters(1);
				Future<Integer> secondRun = executor.submit(second);
				awaitWaiters(2);
				return List.of(firstRun, secondRun);
			});
			return List.of(running.get(0).get(30, TimeUnit.SECONDS), running.get(1).get(30, TimeUnit.SECONDS));
		}
	}

	private void lock(LedgerStudy study) {
		jdbc.sql("select id from studybot.studies where id = :id for no key update")
			.param("id", study.studyId())
			.query(Long.class)
			.single();
	}

	private void awaitWaiters(int count) {
		await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("studies") == count);
	}

	private int stopStatus(LedgerStudy study) {
		return status(answer(study, study.memberId(), "STOP"));
	}

	private int delegate(LedgerStudy study) {
		return status(api.patchJson(study.ownerId(), "/api/studies/{id}", "{\"ownerUserId\": " + study.memberId() + "}",
				study.studyId()));
	}

	private int schedule(LedgerStudy study) {
		return status(api.postJson(study.ownerId(), "/api/studies/{id}/closing", "{}", study.studyId()));
	}

	private int remove(LedgerStudy study) {
		return status(api.delete(study.ownerId(), "/api/studies/{id}/members/{userId}", study.studyId(), study.memberId()));
	}

	private int deleteAccount(LedgerStudy study) {
		return status(api.delete(study.memberId(), "/api/me"));
	}

	private static int status(MvcTestResult result) {
		return result.getResponse().getStatus();
	}

	private Stop stopOf(LedgerStudy study) {
		return jdbc.sql("select left_at, last_day, removed from studybot.memberships where id = :id")
			.param("id", study.membershipId())
			.query((rs, rowNum) -> new Stop(rs.getTimestamp("left_at") == null ? null : rs.getTimestamp("left_at").toInstant(),
					rs.getObject("last_day", LocalDate.class), rs.getBoolean("removed")))
			.single();
	}

	private record Stop(@Nullable Instant leftAt, @Nullable LocalDate lastDay, boolean removed) {
	}

}
