package com.duskafka.studybot.common.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.common.ops.DailyStats.Totals;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S24: 앱이 잰 값을 하루(서울 날짜) 합계로 DB에 더한다 (사람이 정함 2026-12-23 "하루 합계를 DB에"). 다른 테스트가 쓰지 않는 2019년 날짜를 쓴다.
 */
@IntegrationTest
class DailyStatsIntegrationTest {

	/** 서울로 2019-03-05 09:00. */
	private static final Instant NOW = Instant.parse("2019-03-05T00:00:00Z");

	private static final LocalDate TODAY = LocalDate.of(2019, 3, 5);

	@Autowired
	private DailyStats stats;

	@Autowired
	private MutableClock clock;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@BeforeEach
	void setUp() {
		// 다른 테스트가 메모리에 남긴 값을 먼저 비운다
		stats.flush();
		deleteOwnRows();
		clock.setInstant(NOW);
	}

	/** 앱이 재기 시작한 날(가장 이른 날)을 보는 다른 테스트가 이 행을 보지 않게 한다. */
	@AfterEach
	void deleteOwnRows() {
		jdbc.sql("delete from studybot.ops_daily_stats where day between '2019-01-01' and '2019-12-31'").update();
	}

	@Test
	@DisplayName("S24: 메모리에 모은 수는 내보낼 때 DB의 하루 합계에 더해진다. 두 번 내보내도 겹쳐 세지 않는다")
	void addsUpAcrossFlushes() {
		stats.count(DailyStat.JUDGED_DAYS, 2);
		assertThat(stats.totals(DailyStat.JUDGED_DAYS, TODAY, TODAY).count()).isZero();

		stats.flush();
		stats.flush();
		stats.count(DailyStat.JUDGED_DAYS, 3);
		stats.flush();

		assertThat(stats.totals(DailyStat.JUDGED_DAYS, TODAY, TODAY).count()).isEqualTo(5);
	}

	@Test
	@DisplayName("S24: 0건은 남기지 않는다")
	void ignoresZero() {
		stats.count(DailyStat.JUDGED_DAYS, 0);
		stats.flush();

		assertThat(stats.totals(DailyStat.JUDGED_DAYS, TODAY, TODAY)).isEqualTo(Totals.NONE);
	}

	@Test
	@DisplayName("S24: 하루는 서울 날짜로 나눈다 (24시 직전과 직후)")
	void splitsBySeoulDay() {
		clock.setInstant(Instant.parse("2019-03-05T14:59:59Z"));
		stats.count(DailyStat.WEBHOOK_RECOVERED, 1);
		clock.setInstant(Instant.parse("2019-03-05T15:00:00Z"));
		stats.count(DailyStat.WEBHOOK_RECOVERED, 10);
		stats.flush();

		assertThat(stats.totals(DailyStat.WEBHOOK_RECOVERED, TODAY, TODAY).count()).isEqualTo(1);
		assertThat(stats.totals(DailyStat.WEBHOOK_RECOVERED, TODAY.plusDays(1), TODAY.plusDays(1)).count()).isEqualTo(10);
		assertThat(stats.totals(DailyStat.WEBHOOK_RECOVERED, TODAY, TODAY.plusDays(1)).count()).isEqualTo(11);
	}

	@Test
	@DisplayName("S24: p95는 시간 구간의 위 끝으로 어림하고 가장 큰 값을 넘지 않는다")
	void percentileFromBuckets() {
		for (int i = 0; i < 95; i++) {
			stats.time(DailyStat.WEBHOOK_DELAY, Duration.ofMillis(120));
		}
		for (int i = 0; i < 5; i++) {
			stats.time(DailyStat.WEBHOOK_DELAY, Duration.ofMillis(4_200));
		}
		stats.flush();

		Totals totals = stats.totals(DailyStat.WEBHOOK_DELAY, TODAY, TODAY);
		assertThat(totals.count()).isEqualTo(100);
		assertThat(totals.total()).isEqualTo(95 * 120 + 5 * 4_200);
		assertThat(totals.max()).isEqualTo(4_200);
		assertThat(totals.p95()).isEqualTo(150);

		stats.time(DailyStat.WEBHOOK_DELAY, Duration.ofMillis(4_200));
		stats.flush();
		assertThat(stats.totals(DailyStat.WEBHOOK_DELAY, TODAY, TODAY).p95()).isEqualTo(4_200);
	}

	@Test
	@DisplayName("S24: 가장 긴 구간(1시간)보다 오래 걸린 값은 잰 가장 큰 값으로 보여 준다. 음수는 0으로 센다")
	void extremes() {
		stats.time(DailyStat.JUDGMENT_RUN, Duration.ofHours(5));
		stats.time(DailyStat.TODAY_API, Duration.ofMillis(-3));
		stats.flush();

		assertThat(stats.totals(DailyStat.JUDGMENT_RUN, TODAY, TODAY).p95()).isEqualTo(Duration.ofHours(5).toMillis());
		assertThat(stats.totals(DailyStat.TODAY_API, TODAY, TODAY).max()).isZero();
	}

	@Test
	@DisplayName("S24: 트랜잭션 안에서 센 수는 커밋된 것만 남는다")
	void countsAfterCommit() {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.executeWithoutResult(status -> stats.countAfterCommit(DailyStat.SOLVES_CONFIRMED_AT_FIRST, 1));
		assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
			stats.countAfterCommit(DailyStat.SOLVES_CONFIRMED_AT_FIRST, 100);
			throw new IllegalStateException("되돌림");
		})).isInstanceOf(IllegalStateException.class);
		stats.countAfterCommit(DailyStat.SOLVES_CONFIRMED_AT_FIRST, 1);
		stats.flush();

		assertThat(stats.totals(DailyStat.SOLVES_CONFIRMED_AT_FIRST, TODAY, TODAY).count()).isEqualTo(2);
	}

}
