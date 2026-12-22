package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.JudgmentRows.Judged;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * P1 기간의 실패를 원장으로 옮기는 백필 (S20 만들 것 3, 5.11, data-model '마이그레이션 원칙'): {@code POST /admin/ledger/backfill}.
 *
 * <p>P1처럼 판정은 있고 원장 줄은 없는 상태를 만들려고, 벌금 방식을 잠시 NONE으로 두고 실제 판정 배치를 돌린 뒤 되돌린다. 백필은 모든 스터디를
 * 보니 응답의 수는 '적어도'로만 확인하고, 자세한 것은 이 테스트의 스터디로 본다 (테스트끼리 DB를 공유한다).
 */
@IntegrationTest
class LedgerBackfillIntegrationTest {

	private static final LocalDate NOV_18 = LocalDate.of(2026, 11, 18);

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final Instant BACKFILL_AT = seoul(NOV_20.plusDays(5), 12, 0);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch batch;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private JudgmentRows judgments;

	private LedgerRows ledger;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		judgments = new JudgmentRows(jdbc);
		ledger = new LedgerRows(jdbc);
		api = new TestApi(mvc, jdbc);
	}

	@Test
	@DisplayName("T23: 원장 백필을 두 번 실행해도 중복 기록이 없다. P1의 실패만 그날 규칙의 금액으로 옮긴다")
	void t23BackfillTwiceAddsEachFailureOnce() {
		LedgerStudy study = ledger.study("s20-t23", "FINE", 1100);
		rows.putMemberDay(study.studyId(), study.ownerId(), NOV_19, 1, null, null);
		judgeAsP1(study, "FINE", 1100);
		assertThat(ledger.entries(study.studyId())).as("P1에는 원장이 없다").isEmpty();

		JsonNode first = backfill();

		Judged nov19 = judgments.judged(study.studyId(), study.memberId(), NOV_19).orElseThrow();
		Judged nov20 = judgments.judged(study.studyId(), study.memberId(), NOV_20).orElseThrow();
		assertThat(ledger.entries(study.studyId(), study.memberId()))
			.extracting(Entry::type, Entry::amount, Entry::seasonId, Entry::memberDayId, Entry::key, Entry::createdBy)
			.containsExactly(tuple("CHARGE", 1100, study.seasonId(), nov19.id(), "JUDGE:" + nov19.id(), null),
					tuple("CHARGE", 1100, study.seasonId(), nov20.id(), "JUDGE:" + nov20.id(), null));
		assertThat(ledger.entries(study.studyId(), study.ownerId())).as("성공한 11-19는 옮기지 않는다")
			.extracting(Entry::memberDayId)
			.containsExactly(judgments.judged(study.studyId(), study.ownerId(), NOV_20).orElseThrow().id());
		assertThat(first.get("charged").asInt()).isGreaterThanOrEqualTo(3);
		assertThat(first.get("failed").asInt()).isZero();
		List<Entry> before = ledger.entries(study.studyId());

		JsonNode second = backfill();

		assertThat(second.get("charged").asInt()).as("모두 옮긴 뒤").isZero();
		assertThat(second.get("failed").asInt()).isZero();
		assertThat(ledger.entries(study.studyId())).isEqualTo(before);
	}

	@Test
	@DisplayName("S20: 백필은 판정이 이미 남긴 CHARGE와 겹치지 않고, 벌금 방식이 NONE인 날의 실패는 옮기지 않는다")
	void backfillSkipsChargedAndPenaltyFreeDays() {
		LedgerStudy charged = ledger.study("s20-backfill-charged", "FINE", 1000);
		judgments.setLastJudgedDay(charged.studyId(), NOV_19);
		clock.setInstant(seoul(NOV_20.plusDays(1), 0, 40));
		batch.judgeStudy(charged.studyId());
		LedgerStudy none = ledger.study("s20-backfill-none", "NONE", 1000);
		judgeAsP1(none, "NONE", 1000);
		List<Entry> before = ledger.entries(charged.studyId());
		assertThat(before).hasSize(2);

		backfill();

		assertThat(ledger.entries(charged.studyId())).isEqualTo(before);
		assertThat(judgments.result(none.studyId(), none.memberId(), NOV_20)).isEqualTo("FAIL");
		assertThat(ledger.entries(none.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S20: 백필이 실패를 읽은 뒤 잠금을 기다리는 사이 그날이 성공으로 정정되면 CHARGE를 남기지 않는다")
	void dayCorrectedWhileBackfillWaitsIsNotCharged() throws Exception {
		LedgerStudy study = ledger.study("s20-backfill-race", "FINE", 1000);
		judgeAsP1(study, "FINE", 1000);
		long corrected = judgments.judged(study.studyId(), study.memberId(), NOV_20).orElseThrow().id();
		long admin = AdminUsers.adminUserId(jdbc);
		clock.setInstant(BACKFILL_AT);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<?> correction = executor
				.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
					jdbc.sql("""
							update studybot.member_days set result = 'SUCCESS', result_source = 'LATE_SOLVE',
								version = version + 1
							where id = :id
							""").param("id", corrected).update();
					locked.countDown();
					awaitQuietly(release);
				}));
			assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
			long waitingBefore = waitingOnLock();
			Future<MvcTestResult> backfill = executor
				.submit(() -> api.postJson(admin, "/admin/ledger/backfill", "{}"));
			await().atMost(Duration.ofSeconds(20))
				.alias("백필이 정정 중인 멤버 일의 잠금을 기다린다")
				.until(() -> waitingOnLock() > waitingBefore);
			release.countDown();
			correction.get(20, TimeUnit.SECONDS);
			assertThat(backfill.get(30, TimeUnit.SECONDS)).hasStatus(HttpStatus.OK);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}

		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::memberDayId)
			.as("정정된 11-20은 빠지고 11-19만")
			.containsExactly(judgments.judged(study.studyId(), study.memberId(), NOV_19).orElseThrow().id());
	}

	@Test
	@DisplayName("S20: 백필은 관리자만 돌릴 수 있다")
	void onlyAdminsCanBackfill() {
		LedgerStudy study = ledger.study("s20-backfill-auth", "FINE", 1000);

		assertThat(api.postJson(study.ownerId(), "/admin/ledger/backfill", "{}")).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(api.postJsonAnonymous("/admin/ledger/backfill", "{}")).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	/** 11-19와 11-20을 원장이 없던 P1처럼 판정하고, 판정에 쓴 규칙의 벌금 방식을 {@code penaltyType}으로 둔다. */
	private void judgeAsP1(LedgerStudy study, String penaltyType, int fineAmount) {
		ledger.setPenalty(study.studyId(), "NONE", fineAmount);
		judgments.setLastJudgedDay(study.studyId(), NOV_18);
		clock.setInstant(seoul(NOV_20.plusDays(1), 0, 40));
		batch.judgeStudy(study.studyId());
		assertThat(judgments.lastJudgedDay(study.studyId())).isEqualTo(NOV_20);
		ledger.setPenalty(study.studyId(), penaltyType, fineAmount);
	}

	private JsonNode backfill() {
		clock.setInstant(BACKFILL_AT);
		MvcTestResult result = api.postJson(AdminUsers.adminUserId(jdbc), "/admin/ledger/backfill", "{}");
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result);
	}

	/** 행 잠금을 기다리는 연결 수 (pg_stat_activity). */
	private long waitingOnLock() {
		return jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and wait_event_type = 'Lock'
				""").query(Long.class).single();
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			if (!latch.await(40, TimeUnit.SECONDS)) {
				throw new IllegalStateException("잠금을 풀라는 신호가 오지 않았다");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}
