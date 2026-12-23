package com.duskafka.studybot.progress;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.DailyStats.Totals;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import jakarta.persistence.EntityManagerFactory;
import java.time.LocalDate;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** S24 만들 것 1: 오늘 현황 API의 처리 시간과 쿼리 수를 요청마다 잰다 (metrics.md 10.2, 6장 ⑤). */
@IntegrationTest
class TodayApiMeasurementIntegrationTest {

	private static final LocalDate DAY = LocalDate.of(2026, 11, 13);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyStats stats;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	private TestApi api;

	private Statistics statistics;

	private long member;

	private long studyId;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		StudyDayRows rows = new StudyDayRows(jdbc);
		member = rows.newUser("s24-today");
		TestStudy study = rows.standardStudy(member);
		studyId = study.studyId();
		clock.setInstant(seoul(DAY, 12, 0));
		statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
	}

	@AfterEach
	void disableStatistics() {
		statistics.setStatisticsEnabled(false);
		statistics.clear();
	}

	@Test
	@DisplayName("S24: 오늘 현황을 부를 때마다 시간과 SQL 수를 한 번씩 잰다. SQL 수는 Hibernate가 준비한 문장 수와 같다")
	void measuresEachRequest() {
		Totals timeBefore = totals(DailyStat.TODAY_API);
		Totals queriesBefore = totals(DailyStat.TODAY_API_QUERIES);
		statistics.clear();
		statistics.setStatisticsEnabled(true);

		assertThat(api.get(member, "/api/studies/{studyId}/today", studyId)).hasStatus(HttpStatus.OK);
		assertThat(api.get(member, "/api/studies/{studyId}/today", studyId)).hasStatus(HttpStatus.OK);

		long statements = statistics.getPrepareStatementCount();
		assertThat(statements).isPositive();
		assertThat(totals(DailyStat.TODAY_API).count() - timeBefore.count()).isEqualTo(2);
		assertThat(totals(DailyStat.TODAY_API_QUERIES).count() - queriesBefore.count()).isEqualTo(2);
		assertThat(totals(DailyStat.TODAY_API_QUERIES).total() - queriesBefore.total()).isEqualTo(statements);
	}

	@Test
	@DisplayName("S24: 실패한 요청과 다른 API는 재지 않는다")
	void ignoresFailuresAndOtherApis() {
		Totals before = totals(DailyStat.TODAY_API);

		assertThat(api.get(member, "/api/studies/{studyId}/today", 999_999_999L)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.getAnonymous("/api/studies/{studyId}/today", studyId)).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(api.get(member, "/api/studies/{studyId}/days/{day}", studyId, DAY)).hasStatus(HttpStatus.OK);

		assertThat(totals(DailyStat.TODAY_API).count()).isEqualTo(before.count());
	}

	private Totals totals(DailyStat stat) {
		stats.flush();
		return stats.totals(stat, DAY, DAY);
	}

}
