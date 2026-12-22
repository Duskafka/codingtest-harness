package com.duskafka.studybot.appeal;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.progress.SolveToAssign;
import com.duskafka.studybot.progress.StudyDayAssignment;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * S22 이의 테스트의 공통 도우미. 기본 스터디: 서울, 기준 시각 00:00, 유예 30분, 목표 1문제, 1기 11-01~11-28, 방장과 멤버 한 명
 * ({@link LedgerRows#study}). 살펴볼 날은 11-01이고, 판정은 실제 배치로 11-02 00:40에 한다.
 */
@IntegrationTest
abstract class AppealTestSupport {

	/** 살펴볼 스터디 일. */
	static final LocalDate DAY = NOV_1;

	/** 살펴볼 날을 판정하는 시각 (판정 배치가 남기는 {@code judged_at}). */
	static final Instant JUDGED_AT = seoul(DAY.plusDays(1), 0, 40);

	static final int FINE = 1300;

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

	protected LedgerRows ledger;

	protected NotificationRows notifications;

	protected TestApi api;

	@BeforeEach
	void setUpHelpers() {
		rows = new StudyDayRows(jdbc);
		ledger = new LedgerRows(jdbc);
		notifications = new NotificationRows(jdbc);
		api = new TestApi(mvc, jdbc);
		clock.setInstant(seoul(DAY, 10, 0));
	}

	/** 방장과 멤버 한 명이 있는 스터디. {@code studies.owner_id}도 그 방장이다. */
	protected LedgerStudy study(String prefix, String penaltyType) {
		LedgerStudy study = ledger.study(prefix, penaltyType, FINE);
		notifications.setOwner(study.studyId(), study.ownerId());
		return study;
	}

	/** 스터디에 멤버를 한 명 더 넣는다. */
	protected long addMember(LedgerStudy study, String login) {
		long userId = rows.newUser(login);
		rows.join(study.studyId(), userId, NOV_1);
		return userId;
	}

	protected void setGoal(LedgerStudy study, int dailyGoal) {
		jdbc.sql("update studybot.study_rules set daily_goal = :goal where study_id = :id")
			.param("goal", dailyGoal)
			.param("id", study.studyId())
			.update();
	}

	/** 살펴볼 날을 실제 배치로 판정한다. 시계는 {@link #JUDGED_AT}에 멈춘다. */
	protected void judge(LedgerStudy study) {
		clock.setInstant(JUDGED_AT);
		batch.judgeStudy(study.studyId());
	}

	/** 지금 시각에 수동 인증을 낸다. 증거 링크와 메모가 있다. */
	protected long selfReport(long studyId, long userId, String problemNo) {
		MvcTestResult result = api.postJson(userId, "/api/studies/{id}/self-reports", """
				{"studyDay": "%s", "platform": "BOJ", "problemNo": "%s", "evidenceUrl": "https://example.com/proof/%s",
				 "memo": "메모 %s"}
				""".formatted(DAY, problemNo, problemNo, problemNo), studyId);
		assertThat(result).as("수동 인증").hasStatus(HttpStatus.CREATED);
		return TestApi.json(result).get("id").asLong();
	}

	/** push로 받은 풀이를 배정한다. 받은 시각은 준 값이고 처리는 지금이다. */
	protected long push(long userId, String problemNo, Instant receivedAt) {
		long solveId = rows.githubSolve(userId, "BOJ", problemNo, "제목 " + problemNo, receivedAt);
		new TransactionTemplate(transactionManager).executeWithoutResult(
				status -> assignment.assign(new SolveToAssign(solveId, userId, "BOJ", problemNo, receivedAt)));
		return solveId;
	}

	protected MvcTestResult file(long userId, long studyId, String body) {
		return api.postJson(userId, "/api/studies/{id}/appeals", body, studyId);
	}

	/** 내 판정의 정정을 신청한다. */
	protected MvcTestResult fileJudgment(long userId, long studyId, LocalDate day) {
		return file(userId, studyId, """
				{"type": "JUDGMENT", "studyDay": "%s", "reason": "23:59에 push했어요",
				 "evidenceUrl": "https://example.com/commit"}
				""".formatted(day));
	}

	/** 다른 멤버의 수동 인증에 반대한다. */
	protected MvcTestResult object(long userId, long studyId, long selfReportId) {
		return file(userId, studyId, """
				{"type": "SELF_REPORT_OBJECTION", "selfReportId": %d, "reason": "증거와 문제 번호가 달라요"}
				""".formatted(selfReportId));
	}

	protected MvcTestResult decide(long userId, long studyId, long appealId, String decision) {
		return api.postJson(userId, "/api/studies/{id}/appeals/{aid}/decision", "{\"decision\": \"" + decision + "\"}",
				studyId, appealId);
	}

	protected MvcTestResult list(long userId, long studyId) {
		return api.get(userId, "/api/studies/{id}/appeals", studyId);
	}

	protected MvcTestResult detail(long userId, long studyId, long appealId) {
		return api.get(userId, "/api/studies/{id}/appeals/{aid}", studyId, appealId);
	}

	/** 그날 내 판정의 정정을 신청할 수 있는 기한 (신청할 수 없으면 null). */
	protected @Nullable String fileBy(long userId, long studyId, LocalDate day) {
		JsonNode fileBy = ok(api.get(userId, "/api/studies/{id}/appeals/filing-period?studyDay={day}", studyId, day))
			.get("fileBy");
		return fileBy.isNull() ? null : fileBy.asString();
	}

	/** 201로 끝난 신청의 ID. */
	protected static long filedId(MvcTestResult result) {
		assertThat(result).as("이의 신청").hasStatus(HttpStatus.CREATED);
		return TestApi.json(result).get("id").asLong();
	}

	protected static void assertConflict(MvcTestResult result, String code) {
		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).path("code").asString("(없음)")).isEqualTo(code);
	}

	protected static JsonNode ok(MvcTestResult result) {
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result);
	}

	/** 살펴볼 날의 멤버 일. */
	protected Day day(long studyId, long userId) {
		return jdbc.sql("""
				select id, solved_count, result, result_source, judged_at, version from studybot.member_days
				where study_id = :studyId and user_id = :userId and study_day = :day
				""")
			.param("studyId", studyId)
			.param("userId", userId)
			.param("day", DAY)
			.query((rs, rowNum) -> {
				OffsetDateTime judgedAt = rs.getObject("judged_at", OffsetDateTime.class);
				return new Day(rs.getLong("id"), rs.getInt("solved_count"), rs.getString("result"),
						rs.getString("result_source"), judgedAt == null ? null : judgedAt.toInstant(), rs.getInt("version"));
			})
			.single();
	}

	/** 이의 한 행. */
	protected AppealRow appeal(long appealId) {
		return jdbc.sql("""
				select type, status, requested_by, target_user_id, self_report_id, reason, evidence_url, owner_related,
					decided_by, decided_at from studybot.appeals where id = :id
				""").param("id", appealId).query((rs, rowNum) -> {
			OffsetDateTime decidedAt = rs.getObject("decided_at", OffsetDateTime.class);
			return new AppealRow(rs.getString("type"), rs.getString("status"), rs.getLong("requested_by"),
					rs.getLong("target_user_id"), rs.getObject("self_report_id", Long.class), rs.getString("reason"),
					rs.getString("evidence_url"), rs.getObject("owner_related", Boolean.class),
					rs.getObject("decided_by", Long.class), decidedAt == null ? null : decidedAt.toInstant());
		}).single();
	}

	protected String selfReportStatus(long reportId) {
		return jdbc.sql("select status from studybot.self_reports where id = :id")
			.param("id", reportId)
			.query(String.class)
			.single();
	}

	/** 원장 API의 미납액이 이 사람의 원장 줄을 따로 더한 값과 같은지 본다 (R12, 벌금 방식). */
	protected void assertBalanceEqualsEntries(LedgerStudy study, long userId) {
		long expected = ledger.entries(study.studyId(), userId)
			.stream()
			.mapToLong(entry -> entry.type().equals("CHARGE") ? entry.amount() : -entry.amount())
			.sum();
		JsonNode balance = ok(api.get(study.ownerId(), "/api/studies/{id}/ledger", study.studyId())).get("balances")
			.valueStream()
			.filter(row -> row.get("userId").asLong() == userId)
			.findFirst()
			.orElseThrow();
		assertThat(balance.get("amountOwed").asLong()).as("미납액 = 원장 합").isEqualTo(expected);
	}

	/** 멤버 일 한 행의 판정 값. */
	record Day(long id, int solvedCount, @Nullable String result, @Nullable String source, @Nullable Instant judgedAt,
			int version) {
	}

	/** 이의 한 행의 값. */
	record AppealRow(String type, String status, long requestedBy, long targetUserId, @Nullable Long selfReportId,
			@Nullable String reason, @Nullable String evidenceUrl, @Nullable Boolean ownerRelated, @Nullable Long decidedBy,
			@Nullable Instant decidedAt) {
	}

}
