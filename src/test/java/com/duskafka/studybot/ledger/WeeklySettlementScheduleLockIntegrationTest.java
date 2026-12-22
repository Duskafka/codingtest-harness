package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.ledger.settlement.WeeklySettlementSchedule;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 주간 정산 스케줄이 두 인스턴스에서 동시에 떠도 한 번만 돈다 (S21 수용 기준, ShedLock JDBC). 판정 배치의 같은 테스트처럼 같은 진입점을 두
 * 스레드에서 부르고, 스터디 행을 잡아 첫 실행을 멈춰 둔다. 잠금 없이 겹친 실행은 {@link WeeklySettlementIntegrationTest}가 본다.
 *
 * <p>다른 테스트가 남긴 스터디(2026년)는 아직 시작하지 않아 할 일이 없도록 2025년 날짜로 본다. 2025-03-09는 일요일이다.
 */
@IntegrationTest
class WeeklySettlementScheduleLockIntegrationTest {

	private static final LocalDate MAR_1 = LocalDate.of(2025, 3, 1);

	private static final LocalDate SUNDAY = LocalDate.of(2025, 3, 9);

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private WeeklySettlementSchedule schedule;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private SettlementRows settlements;

	@BeforeEach
	void setUp() {
		settlements = new SettlementRows(jdbc);
		deleteLock();
	}

	@AfterEach
	void tearDown() {
		deleteLock();
	}

	@Test
	@DisplayName("S21: 주간 정산이 도는 동안 다른 인스턴스의 실행은 바로 끝나고 스냅샷은 하나다")
	void secondRunIsSkippedWhileFirstHoldsTheLock() throws Exception {
		long studyId = settlementDueStudy();
		clock.setInstant(seoul(SUNDAY.plusDays(1), 9, 0));

		CountDownLatch held = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(3);
		try {
			Future<?> holder = executor.submit(() -> new TransactionTemplate(transactionManager)
				.executeWithoutResult(status -> holdStudyRow(studyId, held, release)));
			assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
			Future<?> first = executor.submit(schedule::runScheduled);
			await().atMost(Duration.ofSeconds(30)).until(() -> waitersOnStudies() >= 1);

			executor.submit(schedule::runScheduled).get(10, TimeUnit.SECONDS);

			assertThat(first).as("첫 실행은 아직 스터디 행을 기다린다").isNotDone();
			assertThat(settlements.ofStudy(studyId)).isEmpty();
			release.countDown();
			holder.get(10, TimeUnit.SECONDS);
			first.get(30, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}
		assertThat(settlements.ofStudy(studyId)).as("첫 실행만 만들었다")
			.singleElement()
			.satisfies(row -> assertThat(row.periodEnd()).isEqualTo(SUNDAY));
	}

	/** 일요일까지 판정이 끝나 월요일 09:00에 정산할 스터디. */
	private long settlementDueStudy() {
		StudyDayRows rows = new StudyDayRows(jdbc);
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, MAR_1, 1, LocalTime.MIDNIGHT, 30, "");
		new LedgerRows(jdbc).setPenalty(studyId, "FINE", 1000);
		rows.addSeason(studyId, 1, MAR_1, LocalDate.of(2025, 3, 28));
		settlements.setLastJudgedDay(studyId, SUNDAY);
		return studyId;
	}

	private void holdStudyRow(long studyId, CountDownLatch held, CountDownLatch release) {
		jdbc.sql("select id from studybot.studies where id = :id for update")
			.param("id", studyId)
			.query(Long.class)
			.single();
		held.countDown();
		try {
			if (!release.await(60, TimeUnit.SECONDS)) {
				throw new IllegalStateException("테스트가 60초 안에 놓아 주지 않았어요");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("놓아 주기를 기다리다 인터럽트됐어요", ex);
		}
	}

	private long waitersOnStudies() {
		return jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and pid <> pg_backend_pid()
					and wait_event_type = 'Lock' and query ilike '%studies%'
				""").query(Long.class).single();
	}

	private void deleteLock() {
		jdbc.sql("delete from studybot.shedlock").update();
	}

}
