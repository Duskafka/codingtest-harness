package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.JudgmentRows.SeasonRow;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.SettlementRows;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.progress.SolveToAssign;
import com.duskafka.studybot.progress.StudyDayAssignment;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.StudyDaySolveRow;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S23 내보내기·닫기 테스트의 공통 도우미. 기본 스터디: 서울, 기준 시각 00:00, 유예 30분, 목표 1문제, 1기 11-01~11-28, 방장과 멤버 한 명
 * ({@link LedgerRows#study}). 11-19까지 판정했고, 닫히는 날은 11-20(금)이다. 11-20의 판정 시각은 11-21 00:40이다.
 */
@IntegrationTest
abstract class StudyClosingTestSupport {

	static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	static final LocalDate NOV_22 = LocalDate.of(2026, 11, 22);

	static final LocalDate NOV_29 = LocalDate.of(2026, 11, 29);

	static final LocalDate DEC_26 = LocalDate.of(2026, 12, 26);

	/** 닫히는 날 11-20의 판정 시각. */
	static final Instant JUDGE_AT = seoul(NOV_21, 0, 40);

	static final int FINE = 1000;

	@Autowired
	protected MockMvcTester mvc;

	@Autowired
	protected JdbcClient jdbc;

	@Autowired
	protected MutableClock clock;

	@Autowired
	protected DailyJudgmentBatch batch;

	@Autowired
	protected StudyDayAssignment assignment;

	@Autowired
	protected PlatformTransactionManager transactionManager;

	protected StudyDayRows rows;

	protected JudgmentRows judgments;

	protected LedgerRows ledger;

	protected SettlementRows settlements;

	protected NotificationRows notifications;

	protected TestApi api;

	@BeforeEach
	void setUpHelpers() {
		rows = new StudyDayRows(jdbc);
		judgments = new JudgmentRows(jdbc);
		ledger = new LedgerRows(jdbc);
		settlements = new SettlementRows(jdbc);
		notifications = new NotificationRows(jdbc);
		api = new TestApi(mvc, jdbc);
		clock.setInstant(seoul(NOV_20, 10, 0));
	}

	/** 방장과 멤버 한 명이 있고 11-19까지 판정한 스터디. {@code studies.owner_id}도 그 방장이다. */
	protected LedgerStudy study(String prefix, String penaltyType) {
		LedgerStudy study = ledger.study(prefix, penaltyType, FINE);
		notifications.setOwner(study.studyId(), study.ownerId());
		judgments.setLastJudgedDay(study.studyId(), NOV_19);
		return study;
	}

	/** 지금 시각에 방장이 닫기를 예약한다. */
	protected void close(LedgerStudy study) {
		assertThat(api.postJson(study.ownerId(), "/api/studies/{id}/closing", "{}", study.studyId())).as("닫기 예약")
			.hasStatus(HttpStatus.OK);
	}

	/** 11-20에 닫기를 예약하고 11-20을 판정해 닫은 스터디. 시계는 {@link #JUDGE_AT}에 멈춘다. */
	protected LedgerStudy closedStudy(String prefix, String penaltyType) {
		LedgerStudy study = study(prefix, penaltyType);
		close(study);
		judgeAt(study, JUDGE_AT);
		assertThat(status(study.studyId())).as("닫힘").isEqualTo("CLOSED");
		return study;
	}

	protected void judgeAt(LedgerStudy study, Instant at) {
		clock.setInstant(at);
		assertThat(batch.judgeStudy(study.studyId()).errors()).as("판정 배치 오류").isZero();
	}

	/** push로 받은 풀이를 배정한다. 받은 시각은 준 값이고 처리는 지금이다. */
	protected long push(long userId, String problemNo, Instant receivedAt) {
		long solveId = rows.githubSolve(userId, "BOJ", problemNo, "제목 " + problemNo, receivedAt);
		new TransactionTemplate(transactionManager).executeWithoutResult(
				status -> assignment.assign(new SolveToAssign(solveId, userId, "BOJ", problemNo, receivedAt)));
		return solveId;
	}

	/** 그 문제를 센 스터디 일들. */
	protected List<LocalDate> daysOf(long studyId, long userId, String problemNo) {
		return rows.studyDaySolves(studyId, userId)
			.stream()
			.filter(row -> row.problemNo().equals(problemNo))
			.map(StudyDaySolveRow::studyDay)
			.toList();
	}

	protected String status(long studyId) {
		return jdbc.sql("select status from studybot.studies where id = :id")
			.param("id", studyId)
			.query(String.class)
			.single();
	}

	protected @Nullable LocalDate closingDay(long studyId) {
		return jdbc.sql("select closing_day from studybot.studies where id = :id")
			.param("id", studyId)
			.query((rs, rowNum) -> rs.getObject("closing_day", LocalDate.class))
			.list()
			.getFirst();
	}

	protected SeasonRow season(long studyId, int seq) {
		return judgments.seasons(studyId).stream().filter(row -> row.seq() == seq).findFirst().orElseThrow();
	}

	protected static void assertConflict(MvcTestResult result, String code) {
		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).path("code").asString("(없음)")).isEqualTo(code);
	}

}
