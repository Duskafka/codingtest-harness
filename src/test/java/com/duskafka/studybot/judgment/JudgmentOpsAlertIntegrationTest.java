package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.OpsAlertKind;
import com.duskafka.studybot.common.ops.OpsAlertRows;
import com.duskafka.studybot.common.ops.OpsAlertRows.OpsAlertRow;
import com.duskafka.studybot.judgment.ops.JudgmentDelayCheck;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * S24 만들 것 3 '판정 배치가 지연되거나 오류가 있음' (사람이 정함 2026-12-23 "오류 즉시, 지연 30분", "하루 한 번").
 *
 * <p>스터디는 {@link StudyDayRows#standardStudy}: 서울, 기준 시각 00:00, 유예 30분, 1기 11-01~11-28. 11-20의 판정 시각은 11-21 00:40, 지연
 * 알림은 01:10부터다.
 */
@IntegrationTest
class JudgmentOpsAlertIntegrationTest {

	private static final LocalDate NOV_18 = LocalDate.of(2026, 11, 18);

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final LocalDate NOV_22 = LocalDate.of(2026, 11, 22);

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch batch;

	@Autowired
	private JudgmentDelayCheck delayCheck;

	@Autowired
	private DailyStats stats;

	private StudyDayRows rows;

	private JudgmentRows judgments;

	private OpsAlertRows alerts;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		judgments = new JudgmentRows(jdbc);
		alerts = new OpsAlertRows(jdbc);
		alerts.clear();
	}

	@AfterEach
	void tearDown() {
		alerts.clear();
	}

	// --- 오류 ---

	@Test
	@DisplayName("S24: 판정에 오류가 나면 바로 알린다. 5분 뒤 또 실패해도 같은 날(서울)에는 한 번이고, 날이 바뀌면 다시 알린다")
	void judgingErrorRaisesOnceADay() {
		long user = rows.newUser("s24-judge-error");
		TestStudy study = rows.standardStudy(user);
		judgments.setLastJudgedDay(study.studyId(), NOV_19);

		withBrokenJudging(user, () -> {
			clock.setInstant(seoul(NOV_21, 0, 40));
			batch.judgeStudy(study.studyId());
			clock.setInstant(seoul(NOV_21, 0, 45));
			batch.judgeStudy(study.studyId());
			assertThat(of(OpsAlertKind.JUDGMENT_FAILED, study)).singleElement()
				.satisfies(alert -> assertThat(alert.message()).contains("스터디 " + study.studyId(), "2026-11-20")
					.doesNotContain("일부러 낸 오류")
					.doesNotContain("s24-judge-error"));
			clock.setInstant(seoul(NOV_22, 0, 5));
			batch.judgeStudy(study.studyId());
		});

		assertThat(of(OpsAlertKind.JUDGMENT_FAILED, study)).hasSize(2);
	}

	@Test
	@DisplayName("S24: 기수 준비나 판정할 날 조회가 실패해도 알린다")
	void preparationErrorRaises() {
		long missingStudy = 9_000_000_000L;
		clock.setInstant(seoul(NOV_21, 0, 40));

		JudgmentSummary summary = batch.judgeStudy(missingStudy);

		assertThat(summary.errors()).isEqualTo(1);
		assertThat(alerts.of(OpsAlertKind.JUDGMENT_FAILED)).singleElement()
			.satisfies(alert -> assertThat(alert.message()).contains("스터디 " + missingStudy));
	}

	@Test
	@DisplayName("S24: 알림을 남기지 못해도 판정 배치는 계속한다 (한 스터디의 오류가 다른 판정을 막지 않음, 5.10)")
	void alertFailureDoesNotStopJudging() {
		long broken = rows.newUser("s24-alert-broken-x");
		long other = rows.newUser("s24-alert-broken-o");
		TestStudy study = rows.standardStudy(broken);
		rows.join(study.studyId(), other, StudyDayRows.NOV_1);
		judgments.setLastJudgedDay(study.studyId(), NOV_19);
		clock.setInstant(seoul(NOV_21, 0, 40));
		jdbc.sql("alter table studybot.ops_alerts rename to ops_alerts_away").update();
		try {
			withBrokenJudging(broken, () -> {
				JudgmentSummary summary = batch.judgeStudy(study.studyId());
				assertThat(summary.errors()).isEqualTo(1);
			});
		}
		finally {
			jdbc.sql("alter table studybot.ops_alerts_away rename to ops_alerts").update();
		}

		assertThat(judgments.result(study.studyId(), other, NOV_20)).isEqualTo("FAIL");
	}

	@Test
	@DisplayName("S24: 스터디 목록을 읽지 못해 배치 전체가 실패해도 알린다. 이어져도 하루 한 번이다")
	void runFailureRaisesOnceADay() {
		clock.setInstant(seoul(NOV_21, 0, 40));
		jdbc.sql("alter table studybot.studies rename to studies_away").update();
		try {
			assertThatThrownBy(batch::run).isInstanceOf(DataAccessException.class);
			clock.setInstant(seoul(NOV_21, 0, 45));
			assertThatThrownBy(batch::run).isInstanceOf(DataAccessException.class);
		}
		finally {
			jdbc.sql("alter table studybot.studies_away rename to studies").update();
		}

		assertThat(alerts.of(OpsAlertKind.JUDGMENT_FAILED)).singleElement()
			.satisfies(alert -> assertThat(alert.message()).contains("배치 전체"));
	}

	// --- 지연 ---

	@Test
	@DisplayName("S24: 판정 시각이 30분 지나도 판정하지 않은 날이 있으면 알린다 (01:09:59에는 아님, 01:10부터). 하루 한 번이다")
	void delayRaisesAfterThirtyMinutes() {
		TestStudy study = rows.standardStudy(rows.newUser("s24-delay"));
		judgments.setLastJudgedDay(study.studyId(), NOV_19);

		clock.setInstant(seoul(NOV_21, 1, 10).minusSeconds(1));
		delayCheck.run();
		assertThat(of(OpsAlertKind.JUDGMENT_DELAYED, study)).isEmpty();

		clock.setInstant(seoul(NOV_21, 1, 10));
		delayCheck.run();
		clock.setInstant(seoul(NOV_21, 23, 59));
		delayCheck.run();
		assertThat(of(OpsAlertKind.JUDGMENT_DELAYED, study)).singleElement()
			.satisfies(alert -> assertThat(alert.message()).contains("스터디 " + study.studyId(), "2026-11-20"));

		clock.setInstant(seoul(NOV_22, 0, 0));
		delayCheck.run();
		assertThat(of(OpsAlertKind.JUDGMENT_DELAYED, study)).hasSize(2);
	}

	@Test
	@DisplayName("S24: 판정을 마친 스터디와 닫힌 스터디는 지연으로 알리지 않는다")
	void judgedOrClosedStudyIsNotDelayed() {
		TestStudy judged = rows.standardStudy(rows.newUser("s24-delay-judged"));
		judgments.setLastJudgedDay(judged.studyId(), NOV_20);
		TestStudy closed = rows.standardStudy(rows.newUser("s24-delay-closed"));
		judgments.setLastJudgedDay(closed.studyId(), NOV_18);
		jdbc.sql("update studybot.studies set status = 'CLOSED' where id = :id").param("id", closed.studyId()).update();

		clock.setInstant(seoul(NOV_21, 12, 0));
		delayCheck.run();

		assertThat(of(OpsAlertKind.JUDGMENT_DELAYED, judged)).isEmpty();
		assertThat(of(OpsAlertKind.JUDGMENT_DELAYED, closed)).isEmpty();
	}

	// --- 지표 재료 ---

	@Test
	@DisplayName("S24: 판정한 날 수와 따라잡은 날 수(한 실행에서 두 번째 날부터)를 하루 합계로 남긴다")
	void countsJudgedAndCaughtUpDays() {
		TestStudy study = rows.standardStudy(rows.newUser("s24-caught-up"));
		judgments.setLastJudgedDay(study.studyId(), NOV_18);
		clock.setInstant(seoul(NOV_22, 0, 40));
		stats.flush();
		long judgedBefore = stats.totals(DailyStat.JUDGED_DAYS, NOV_22, NOV_22).count();
		long caughtUpBefore = stats.totals(DailyStat.CAUGHT_UP_DAYS, NOV_22, NOV_22).count();

		assertThat(batch.judgeStudy(study.studyId()).judgedDays()).isEqualTo(3);
		batch.judgeStudy(study.studyId());
		stats.flush();

		assertThat(stats.totals(DailyStat.JUDGED_DAYS, NOV_22, NOV_22).count() - judgedBefore).isEqualTo(3);
		assertThat(stats.totals(DailyStat.CAUGHT_UP_DAYS, NOV_22, NOV_22).count() - caughtUpBefore).isEqualTo(2);
	}

	@Test
	@DisplayName("S24: 배치 시간은 판정한 날이 있던 실행만 잰다")
	void measuresOnlyRunsThatJudged() {
		TestStudy study = rows.standardStudy(rows.newUser("s24-batch-time"));
		judgments.setLastJudgedDay(study.studyId(), NOV_19);
		clock.setInstant(seoul(NOV_21, 0, 40));
		stats.flush();
		long before = stats.totals(DailyStat.JUDGMENT_RUN, NOV_21, NOV_21).count();

		withOnlyActive(study, () -> {
			assertThat(batch.run().judgedDays()).isEqualTo(1);
			JudgmentSummary idle = batch.run();
			assertThat(idle.judgedDays()).isZero();
			assertThat(idle.errors()).isZero();
		});
		stats.flush();

		assertThat(stats.totals(DailyStat.JUDGMENT_RUN, NOV_21, NOV_21).count() - before).isEqualTo(1);
	}

	// --- 도우미 ---

	/** 공유 DB에 다른 테스트가 남긴 스터디를 잠시 닫아, 배치가 이 스터디만 판정하게 한다. 예약으로 닫힌 스터디는 배치가 보지만 판정할 날이 없다. */
	private void withOnlyActive(TestStudy study, Runnable action) {
		List<Long> others = jdbc.sql("select id from studybot.studies where status = 'ACTIVE' and id <> :id")
			.param("id", study.studyId())
			.query(Long.class)
			.list();
		setStatus(others, "CLOSED");
		try {
			action.run();
		}
		finally {
			setStatus(others, "ACTIVE");
		}
	}

	private void setStatus(List<Long> studyIds, String status) {
		if (!studyIds.isEmpty()) {
			jdbc.sql("update studybot.studies set status = :status where id in (:ids)")
				.param("status", status)
				.param("ids", studyIds)
				.update();
		}
	}

	/** 공유 DB에 다른 테스트가 남긴 스터디의 지연도 함께 알리니 이 스터디 것만 본다. */
	private List<OpsAlertRow> of(OpsAlertKind kind, TestStudy study) {
		return alerts.of(kind)
			.stream()
			.filter(alert -> alert.dedupeKey().startsWith(kind.name() + ":" + study.studyId() + ":"))
			.toList();
	}

	/** 이 사용자의 판정 저장만 실패하게 하고 돌린다 (DailyJudgmentIntegrationTest와 같은 방법). */
	private void withBrokenJudging(long userId, Runnable action) {
		String name = "s24_fail_judgment_" + userId;
		jdbc.sql("""
				create function studybot.%1$s() returns trigger language plpgsql as $f$
				begin
					if new.user_id = %2$d and new.result is not null then
						raise exception 'S24 테스트가 일부러 낸 오류';
					end if;
					return new;
				end $f$
				""".formatted(name, userId)).update();
		jdbc.sql("create trigger %1$s before update on studybot.member_days for each row execute function studybot.%1$s()"
			.formatted(name)).update();
		try {
			action.run();
		}
		finally {
			jdbc.sql("drop trigger %1$s on studybot.member_days".formatted(name)).update();
			jdbc.sql("drop function studybot.%1$s()".formatted(name)).update();
		}
	}

}
