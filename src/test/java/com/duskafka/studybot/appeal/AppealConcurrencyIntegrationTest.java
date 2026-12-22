package com.duskafka.studybot.appeal;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.appeal.expiry.AppealExpiryBatch;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.LockWaiters;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/** 이의 결정의 동시성 (T22, testing.md 8.1 '동시성', 5.12 '동시 결정', 결정 제안서 017 '잠금 순서'). */
class AppealConcurrencyIntegrationTest extends AppealTestSupport {

	@Autowired
	private AppealExpiryBatch expiry;

	private ExecutorService executor;

	@BeforeEach
	void startExecutor() {
		executor = Executors.newFixedThreadPool(4);
	}

	@AfterEach
	void stopExecutor() {
		executor.shutdownNow();
	}

	@RepeatedTest(3)
	@DisplayName("T22: 같은 판정 정정을 동시에 두 번 인정하면 정정(멤버 일 결과와 원장)은 한 번이고 진 쪽은 409다")
	void t22JudgmentAppealIsCorrectedOnce() throws Exception {
		LedgerStudy study = study("s22-t22", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		int versionBefore = day(study.studyId(), study.memberId()).version();

		List<MvcTestResult> results = together(() -> decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"),
				() -> decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(statuses(results)).containsExactlyInAnyOrder(200, 409);
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		assertThat(day(study.studyId(), study.memberId()).version()).as("결과는 한 번만 바뀐다").isEqualTo(versionBefore + 1);
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
		assertBalanceEqualsEntries(study, study.memberId());
	}

	@RepeatedTest(3)
	@DisplayName("T22: 같은 수동 인증 반대에 인정과 기각이 동시에 오면 하나만 반영되고 진 쪽은 409다")
	void t22AcceptAndRejectTogether() throws Exception {
		LedgerStudy study = study("s22-t22-obj", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		List<MvcTestResult> results = together(() -> decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"),
				() -> decide(study.ownerId(), study.studyId(), appealId, "REJECTED"));

		assertThat(statuses(results)).containsExactlyInAnyOrder(200, 409);
		boolean accepted = appeal(appealId).status().equals("ACCEPTED");
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo(accepted ? "FAIL" : "SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).hasSize(accepted ? 1 : 0);
	}

	@Test
	@DisplayName("S22: 결정이 기다리는 사이 다른 정정이 멤버 일을 바꾸면 version이 달라 409 APPEAL_DAY_CHANGED고, 다시 누르면 된다 (5.12)")
	void anotherCorrectionInBetweenIsAConflict() throws Exception {
		LedgerStudy study = study("s22-version", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		CountDownLatch changed = new CountDownLatch(1);
		CountDownLatch commit = new CountDownLatch(1);
		Future<?> other = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			jdbc.sql("update studybot.member_days set version = version + 1 where id = :id")
				.param("id", day(study.studyId(), study.memberId()).id())
				.update();
			changed.countDown();
			awaitLatch(commit);
		}));
		assertThat(changed.await(10, TimeUnit.SECONDS)).isTrue();

		Future<MvcTestResult> decision = executor
			.submit(() -> decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));
		await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("member_days") > 0);
		commit.countDown();
		other.get(10, TimeUnit.SECONDS);

		assertConflict(decision.get(20, TimeUnit.SECONDS), "APPEAL_DAY_CHANGED");
		assertThat(appeal(appealId).status()).isEqualTo("OPEN");
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("FAIL");
		assertThat(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED")).hasStatus(HttpStatus.OK);
	}

	@RepeatedTest(5)
	@DisplayName("S22: 결정과 대상 멤버의 계정 삭제가 겹쳐도 교착하지 않는다. 먼저 끝난 쪽대로 인정되거나 닫힌다")
	void decisionAndAccountDeletionDoNotDeadlock() throws Exception {
		LedgerStudy study = study("s22-delete-race", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		List<MvcTestResult> results = together(() -> decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"),
				() -> api.delete(study.memberId(), "/api/me"));

		assertThat(results.getLast()).hasStatus(HttpStatus.OK);
		assertThat(results.getFirst().getResponse().getStatus()).isIn(200, 409);
		boolean accepted = results.getFirst().getResponse().getStatus() == 200;
		assertThat(appeal(appealId).status()).isEqualTo(accepted ? "ACCEPTED" : "EXPIRED");
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo(accepted ? "FAIL" : "SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).hasSize(accepted ? 1 : 0);
	}

	@RepeatedTest(5)
	@DisplayName("S22: 신청자와 대상 멤버가 동시에 계정을 삭제해도 교착하지 않고 이의는 EXPIRED로 닫힌다")
	void applicantAndTargetDeleteTheirAccountsTogether() throws Exception {
		LedgerStudy study = study("s22-both-delete", "FINE");
		long objector = addMember(study, "s22-both-delete-o");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		long appealId = filedId(object(objector, study.studyId(), reportId));

		List<MvcTestResult> results = together(() -> api.delete(study.memberId(), "/api/me"),
				() -> api.delete(objector, "/api/me"));

		assertThat(statuses(results)).containsExactly(200, 200);
		assertThat(appeal(appealId).status()).isEqualTo("EXPIRED");
		assertThat(appeal(appealId).reason()).isNull();
		assertThat(appeal(appealId).selfReportId()).isNull();
	}

	@Test
	@DisplayName("S22: 서로의 수동 인증에 반대했던 두 사람이 스터디를 나간 뒤 동시에 계정을 삭제해도, 끝난 이의 때문에 교착하지 않는다")
	void mutualObjectorsDeleteTheirAccountsTogether() throws Exception {
		LedgerStudy study = study("s22-mutual", "FINE");
		long other = addMember(study, "s22-mutual-o");
		long byMember = filedId(object(study.memberId(), study.studyId(), selfReport(study.studyId(), other, "1000")));
		long byOther = filedId(object(other, study.studyId(), selfReport(study.studyId(), study.memberId(), "1001")));
		for (long appealId : List.of(byMember, byOther)) {
			assertThat(decide(study.ownerId(), study.studyId(), appealId, "REJECTED")).hasStatus(HttpStatus.OK);
		}
		// 지금 멤버면 계정 삭제가 스터디 행에서 한 줄로 서서, 둘 다 나간 경우만 이의 행에서 만난다
		for (long userId : List.of(study.memberId(), other)) {
			assertThat(api.delete(userId, "/api/studies/{id}/members/me", study.studyId())).hasStatus2xxSuccessful();
		}
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		Future<?> holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			jdbc.sql("select id from studybot.appeals where study_id = :id for update")
				.param("id", study.studyId())
				.query(Long.class)
				.list();
			locked.countDown();
			awaitLatch(release);
		}));
		assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

		Future<MvcTestResult> first = executor.submit(() -> api.delete(study.memberId(), "/api/me"));
		Future<MvcTestResult> second = executor.submit(() -> api.delete(other, "/api/me"));
		await().atMost(Duration.ofSeconds(10)).until(() -> new LockWaiters(jdbc).on("studybot.appeals") == 2);
		release.countDown();
		holder.get(10, TimeUnit.SECONDS);

		assertThat(statuses(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS))))
			.containsExactly(200, 200);
		for (long appealId : List.of(byMember, byOther)) {
			assertThat(appeal(appealId).status()).isEqualTo("REJECTED");
			assertThat(appeal(appealId).reason()).isNull();
			assertThat(appeal(appealId).selfReportId()).isNull();
		}
	}

	@RepeatedTest(3)
	@DisplayName("S22: 자동 기각과 신청자의 계정 삭제가 겹쳐도 교착하지 않고 이의는 EXPIRED 하나로 끝난다")
	void expiryAndAccountDeletionDoNotDeadlock() throws Exception {
		LedgerStudy study = study("s22-expire-race", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		clock.setInstant(JUDGED_AT.plus(Duration.ofDays(7)));

		List<Object> results = together(() -> expiry.run(), () -> api.delete(study.memberId(), "/api/me"));

		assertThat((MvcTestResult) results.getLast()).hasStatus(HttpStatus.OK);
		assertThat(appeal(appealId).status()).isEqualTo("EXPIRED");
		assertThat(appeal(appealId).reason()).isNull();
	}

	@RepeatedTest(3)
	@DisplayName("S22: 판정 정정 인정과 늦게 처리한 풀이의 자동 정정이 겹쳐도 REVERSAL은 하나다")
	void decisionAndLateSolveReverseOnce() throws Exception {
		LedgerStudy study = study("s22-late-race", "FINE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));

		List<Object> results = together(() -> decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"),
				() -> push(study.memberId(), "1000", seoul(DAY, 23, 50)));

		assertThat(((MvcTestResult) results.getFirst()).getResponse().getStatus()).isIn(200, 409);
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
		assertBalanceEqualsEntries(study, study.memberId());
	}

	/** 두 일을 같은 때에 시작하고 결과를 준 순서로 돌려준다. CSRF 토큰은 앞서 받은 것을 함께 쓴다. */
	@SafeVarargs
	private <T> List<T> together(Callable<? extends T>... tasks) throws Exception {
		CyclicBarrier start = new CyclicBarrier(tasks.length);
		List<Future<? extends T>> futures = new ArrayList<>();
		for (Callable<? extends T> task : tasks) {
			futures.add(executor.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				return task.call();
			}));
		}
		List<T> results = new ArrayList<>();
		for (Future<? extends T> future : futures) {
			results.add(future.get(30, TimeUnit.SECONDS));
		}
		return results;
	}

	private static List<Integer> statuses(List<MvcTestResult> results) {
		return results.stream().map(result -> result.getResponse().getStatus()).toList();
	}

	private static void awaitLatch(CountDownLatch latch) {
		try {
			if (!latch.await(20, TimeUnit.SECONDS)) {
				throw new IllegalStateException("기다리다 시간이 지났어요");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}
