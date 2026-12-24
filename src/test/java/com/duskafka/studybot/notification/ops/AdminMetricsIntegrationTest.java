package com.duskafka.studybot.notification.ops;

import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.OpsMetricKey;
import com.duskafka.studybot.github.GithubConnectionRows;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.notification.DiscordStub;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.progress.StudyDayRows;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * S24 만들 것 1: 주간 지표와 전환 깔때기의 계산 (metrics.md 10.1·10.2, product 2.5). 손으로 만든 데이터의 기대값을 관리자 API의 응답으로 본다.
 *
 * <p>한 주는 서울 월요일~일요일이다 (사람이 정함 2026-12-23 "한 주씩 고르기"). 공유 DB에 다른 테스트가 남긴 데이터(2025년 뒤)와 섞이지 않게 테스트마다
 * 2020년의 다른 주를 쓴다. 깔때기는 그 주 끝까지 누적이라 더 앞선 2013년을 쓴다. 연결을 끊은 사람의 테스트는 2014년이고,
 * 앞서 쌓인 수에 영향받지 않게 전후의 차이로 센다.
 */
@IntegrationTest
class AdminMetricsIntegrationTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	private TestApi api;

	private StudyDayRows rows;

	private NotificationRows notifications;

	private long admin;

	@BeforeEach
	void setUp() {
		api = new TestApi(mvc, jdbc);
		rows = new StudyDayRows(jdbc);
		notifications = new NotificationRows(jdbc);
		admin = AdminUsers.adminUserId(jdbc);
	}

	// --- 주 고르기 ---

	@Test
	@DisplayName("S24: 주를 정하지 않으면 끝난 마지막 주를 준다. 응답에 그 주의 월요일과 일요일이 있다")
	void defaultsToTheLastCompletedWeek() {
		clock.setInstant(seoul(LocalDate.of(2020, 1, 13), 0, 0));

		MvcTestResult result = api.get(admin, "/admin/metrics");

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("weekStart").asString()).isEqualTo("2020-01-06");
		assertThat(body.get("weekEnd").asString()).isEqualTo("2020-01-12");
		assertThat(body.get("complete").asBoolean()).isTrue();
	}

	@Test
	@DisplayName("S24: 이번 주도 볼 수 있고 아직 끝나지 않았다고 알린다. 다음 주와 월요일이 아닌 날은 400이다")
	void validatesTheWeek() {
		clock.setInstant(seoul(LocalDate.of(2020, 1, 15), 12, 0));

		assertThat(metrics(LocalDate.of(2020, 1, 13)).get("complete").asBoolean()).isFalse();
		for (String week : List.of("2020-01-20", "2020-01-14", "nonsense")) {
			assertThat(api.get(admin, "/admin/metrics?week=" + week)).as(week).hasStatus(HttpStatus.BAD_REQUEST);
		}
	}

	@Test
	@DisplayName("S24: 데이터가 없는 주에도 모든 지표가 정한 순서로 있고, 분모가 0인 비율은 값이 없다")
	void emptyWeekHasEveryMetricWithoutValue() {
		LocalDate week = LocalDate.of(2020, 2, 3);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));

		JsonNode body = metrics(week);

		assertThat(body.get("metrics").valueStream().map(metric -> metric.get("key").asString()).toList())
			.containsExactlyElementsOf(Arrays.stream(OpsMetricKey.values()).map(Enum::name).toList());
		assertMetric(body, OpsMetricKey.ACTIVE_STUDIES, 0.0, null, null);
		assertMetric(body, OpsMetricKey.AUTO_SOLVE_RATIO, null, 0L, 0L);
		assertMetric(body, OpsMetricKey.DAILY_SUCCESS_RATIO, null, 0L, 0L);
		assertMetric(body, OpsMetricKey.NOTIFICATION_SUCCESS_RATIO, null, 0L, 0L);
	}

	// --- 풀이 (10.1) ---

	@Test
	@DisplayName("S24: 주간 활성 사용자, 자동·수동 인증 비율. 월요일 0시와 일요일 24시(서울)로 나누고, 복구 풀이는 자동 인증이고, 취소된 풀이는 뺀다")
	void solveMetrics() {
		LocalDate week = LocalDate.of(2020, 2, 10);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));
		Instant start = seoul(week, 0, 0);
		Instant end = seoul(week.plusWeeks(1), 0, 0);
		long auto = rows.newUser("s24-auto");
		long recovered = rows.newUser("s24-recovered");
		long self = rows.newUser("s24-self");
		long pendingOnly = rows.newUser("s24-pending");
		long ignoredOnly = rows.newUser("s24-ignored");
		long outside = rows.newUser("s24-outside");
		rows.githubSolve(auto, "BOJ", "1000", "A+B", start);
		rows.githubSolve(auto, "BOJ", "1001", "A-B", end.minusSeconds(1));
		setSource(rows.githubSolve(recovered, "BOJ", "1002", "터렛", start.plusSeconds(60)), "RECOVERY");
		rows.solve(self, "BOJ", "1003", start.plusSeconds(60));
		rows.pendingSolve(pendingOnly, start.plusSeconds(60), "misc/a.java");
		setStatus(rows.solve(ignoredOnly, "BOJ", "1004", start.plusSeconds(60)), "IGNORED");
		rows.githubSolve(outside, "BOJ", "1005", "전", start.minusSeconds(1));
		rows.solve(outside, "BOJ", "1006", end);

		JsonNode body = metrics(week);

		assertMetric(body, OpsMetricKey.WEEKLY_ACTIVE_USERS, 4.0, null, null);
		assertMetric(body, OpsMetricKey.AUTO_SOLVE_RATIO, 0.75, 3L, 4L);
		assertMetric(body, OpsMetricKey.SELF_REPORT_RATIO, 0.25, 1L, 4L);
	}

	// --- 판정 (10.1) ---

	@Test
	@DisplayName("S24: 활성 스터디(그룹만), 일일 성공률(면제·미판정 제외), 판정 정정률. 그 주의 스터디 일로 센다")
	void judgmentMetrics() {
		LocalDate week = LocalDate.of(2020, 2, 17);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));
		long user = rows.newUser("s24-judged");
		long other = rows.newUser("s24-judged-2");
		long group = rows.newStudy(SEOUL);
		long solo = rows.newStudy(SEOUL);
		notifications.setStudyMode(solo, "SOLO");
		long unjudged = rows.newStudy(SEOUL);
		judged(group, user, week, "SUCCESS", "BATCH");
		judged(group, other, week, "SUCCESS", "LATE_SOLVE");
		judged(group, user, week.plusDays(6), "FAIL", "BATCH");
		judged(group, other, week.plusDays(6), "EXEMPT_REST", "BATCH");
		judged(solo, user, week, "SUCCESS", "APPEAL");
		rows.putMemberDay(unjudged, user, week, 1, null, null);
		judged(group, user, week.minusDays(1), "FAIL", "BATCH");
		judged(group, user, week.plusDays(7), "FAIL", "BATCH");

		JsonNode body = metrics(week);

		assertMetric(body, OpsMetricKey.ACTIVE_STUDIES, 1.0, null, null);
		assertMetric(body, OpsMetricKey.DAILY_SUCCESS_RATIO, 0.75, 3L, 4L);
		assertMetric(body, OpsMetricKey.JUDGMENT_CORRECTION_RATIO, 0.4, 2L, 5L);
	}

	// --- 기수 완주율 (10.1) ---

	@Test
	@DisplayName("S24: 그 주에 끝난 기수의 시작 멤버 가운데 마지막 날 끝까지 남은 비율. 나갔다가 돌아온 사람은 남은 것이고, 취소된 기수는 뺀다")
	void seasonCompletion() {
		LocalDate week = LocalDate.of(2020, 2, 24);
		clock.setInstant(seoul(week.plusWeeks(2), 9, 0));
		LocalDate start = LocalDate.of(2020, 2, 3);
		LocalDate end = week.plusDays(6);
		long study = rows.newStudy(SEOUL);
		// 하루가 새벽 2시에 시작한다. 기수의 마지막 날은 다음 날 02:00까지다
		rows.addRule(study, start, 1, LocalTime.of(2, 0), 30, "");
		rows.addSeason(study, 1, start, end);
		Instant early = seoul(start.minusDays(3), 9, 0);
		rows.join(study, rows.newUser("s24-stay"), early, start);
		rows.leave(rows.join(study, rows.newUser("s24-left"), early, start), seoul(start.plusDays(5), 9, 0));
		rows.leave(rows.join(study, rows.newUser("s24-left-last-day"), early, start), seoul(end.plusDays(1), 1, 59));
		rows.leave(rows.join(study, rows.newUser("s24-left-after"), early, start), seoul(end.plusDays(1), 2, 0));
		long returned = rows.newUser("s24-returned");
		rows.leave(rows.join(study, returned, early, start), seoul(start.plusDays(2), 9, 0));
		rows.join(study, returned, seoul(start.plusDays(4), 9, 0), start.plusDays(5));
		rows.join(study, rows.newUser("s24-joined-later"), seoul(start.plusDays(1), 2, 0), start.plusDays(2));
		long cancelled = rows.newStudy(SEOUL);
		rows.addRule(cancelled, start, 1, LocalTime.MIDNIGHT, 30, "");
		setSeasonStatus(rows.addSeason(cancelled, 1, start, end), "CANCELLED");
		rows.join(cancelled, rows.newUser("s24-cancelled"), early, start);
		long nextWeek = rows.newStudy(SEOUL);
		rows.addRule(nextWeek, start, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(nextWeek, 1, start, end.plusDays(1));
		rows.join(nextWeek, rows.newUser("s24-next-week"), early, start);

		assertMetric(metrics(week), OpsMetricKey.SEASON_COMPLETION, 0.6, 3L, 5L);
	}

	@Test
	@DisplayName("S27: 다음 기수 이어가기율은 그 주에 끝난 기수를 완주한 사람 가운데 그만하지 않은 비율이다. 묻지 않는 방장·혼자 쓰기·다음 기수가 없는 기수는 뺀다")
	void seasonContinuation() {
		LocalDate week = LocalDate.of(2020, 5, 4);
		clock.setInstant(seoul(week.plusWeeks(2), 9, 0));
		LocalDate start = LocalDate.of(2020, 4, 13);
		LocalDate end = week.plusDays(6);
		Instant boundary = seoul(end.plusDays(1), 0, 0);
		Instant early = seoul(start.minusDays(3), 9, 0);
		long study = seasonStudy(start, end);
		// 방장도 첫날부터 끝까지 있었다. 완주자라서 빼지 않으면 3/4이 된다
		jdbc.sql("update studybot.memberships set role = 'OWNER' where id = :id")
			.param("id", rows.join(study, rows.newUser("s27-owner"), early, start))
			.update();
		rows.join(study, rows.newUser("s27-continued"), early, start);
		stoppedAt(rows.join(study, rows.newUser("s27-stopped"), early, start), end, boundary);
		// 이어간 뒤 다음 기수에 나간 사람은 이어간 것이다
		rows.leave(rows.join(study, rows.newUser("s27-left-next-season"), early, start), boundary.plusSeconds(3600));
		// 완주하지 않은 사람: 도중에 나갔거나 기수 중간에 들어왔다
		rows.leave(rows.join(study, rows.newUser("s27-left"), early, start), seoul(end, 9, 0));
		stoppedAt(rows.join(study, rows.newUser("s27-joined-later"), seoul(start.plusDays(3), 9, 0), start.plusDays(4)),
				end, boundary);
		// 닫기를 예약해 이번 기수가 마지막인 스터디, 혼자 쓰기, 다음 주에 끝나는 기수
		long closing = seasonStudy(start, end);
		rows.join(closing, rows.newUser("s27-closing"), early, start);
		jdbc.sql("update studybot.studies set closing_day = :day where id = :id")
			.param("day", end)
			.param("id", closing)
			.update();
		long solo = seasonStudy(start, end);
		rows.join(solo, rows.newUser("s27-solo"), early, start);
		notifications.setStudyMode(solo, "SOLO");
		long nextWeek = seasonStudy(start, end.plusDays(1));
		rows.join(nextWeek, rows.newUser("s27-next-week"), early, start);

		assertMetric(metrics(week), OpsMetricKey.SEASON_CONTINUATION, 2.0 / 3, 2L, 3L);
	}

	private long seasonStudy(LocalDate start, LocalDate end) {
		long studyId = rows.newStudy(SEOUL);
		rows.addRule(studyId, start, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(studyId, 1, start, end);
		return studyId;
	}

	/** 이어가기에서 그만한 멤버십 (결정 제안서 020). */
	private void stoppedAt(long membershipId, LocalDate lastDay, Instant leftAt) {
		jdbc.sql("update studybot.memberships set last_day = :lastDay, left_at = :leftAt where id = :id")
			.param("lastDay", lastDay)
			.param("leftAt", Timestamp.from(leftAt))
			.param("id", membershipId)
			.update();
	}

	// --- 알림 (10.1, 10.2) ---

	@Test
	@DisplayName("S24: 알림 전환율은 마감 전 알림을 받은 멤버 일 가운데 그날 성공한 비율이다 (10.1 쿼리 예시)")
	void reminderConversion() {
		LocalDate week = LocalDate.of(2020, 3, 2);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));
		long study = rows.newStudy(SEOUL);
		long converted = rows.newUser("s24-converted");
		long failed = rows.newUser("s24-not-converted");
		long notSent = rows.newUser("s24-not-sent");
		judged(study, converted, week, "SUCCESS", "BATCH");
		judged(study, failed, week, "FAIL", "BATCH");
		judged(study, notSent, week, "SUCCESS", "BATCH");
		judged(study, converted, week.plusDays(6), "SUCCESS", "BATCH");
		judged(study, converted, week.plusDays(7), "SUCCESS", "BATCH");
		Instant at = seoul(week, 22, 0);
		notification("REMINDER", study, converted, week, at, "SENT", null);
		notification("REMINDER", study, failed, week, at, "SENT", null);
		notification("REMINDER", study, notSent, week, at, "FAILED", "HTTP_400");
		notification("REMINDER", study, failed, week.plusDays(1), at, "SENT", null);
		notification("REMINDER", study, converted, week.plusDays(6), at, "SENT", null);
		notification("REMINDER", study, converted, week.plusDays(7), at, "SENT", null);
		notification("SHARE_PROMPT", study, failed, week, at, "SENT", null);

		assertMetric(metrics(week), OpsMetricKey.REMINDER_CONVERSION, 2.0 / 3, 2L, 3L);
	}

	@Test
	@DisplayName("S28: 하루에 두 번 알린 멤버 일도 전환율에는 한 번만 세고, 두 번째 알림만 받은 멤버 일도 센다")
	void reminderConversionCountsAMemberDayOnce() {
		LocalDate week = LocalDate.of(2020, 6, 1);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));
		long study = rows.newStudy(SEOUL);
		long both = rows.newUser("s28-both-reminders");
		long secondOnly = rows.newUser("s28-second-only");
		long firstOnly = rows.newUser("s28-first-only");
		judged(study, both, week, "SUCCESS", "BATCH");
		judged(study, secondOnly, week, "FAIL", "BATCH");
		judged(study, firstOnly, week, "FAIL", "BATCH");
		Instant first = seoul(week, 22, 0);
		Instant second = seoul(week, 23, 0);
		notification("REMINDER", study, both, week, first, "SENT", null);
		notification("REMINDER", study, both, week, second, "SENT", null);
		notification("REMINDER", study, secondOnly, week, first, "FAILED", "HTTP_400");
		notification("REMINDER", study, secondOnly, week, second, "SENT", null);
		notification("REMINDER", study, firstOnly, week, first, "SENT", null);
		notification("REMINDER", study, firstOnly, week, second, "SKIPPED", null);

		assertMetric(metrics(week), OpsMetricKey.REMINDER_CONVERSION, 1.0 / 3, 1L, 3L);
	}

	@Test
	@DisplayName("S24: 발송 성공률은 그 주에 만든 알림의 SENT ÷ (SENT + FAILED)이고, 구독이 없어 실패한 수를 따로 준다. 공유율은 분모만 준다")
	void notificationDelivery() {
		LocalDate week = LocalDate.of(2020, 3, 9);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));
		long study = rows.newStudy(SEOUL);
		long owner = rows.newUser("s24-owner");
		Instant start = seoul(week, 0, 0);
		notification("SHARE_PROMPT", study, owner, week, start, "SENT", null);
		notification("SHARE_PROMPT", study, owner, week.plusDays(1), start, "SENT", null);
		notification("RULE_CHANGED", study, owner, null, seoul(week.plusWeeks(1), 0, 0).minusSeconds(1), "SENT", null);
		notification("RULE_CHANGED", study, owner, null, start, "FAILED", "NO_SUBSCRIPTION");
		notification("SHARE_PROMPT", study, owner, week.plusDays(2), start, "FAILED", "HTTP_400");
		notification("RULE_CHANGED", study, owner, null, start, "SKIPPED", null);
		notification("RULE_CHANGED", study, owner, null, start, "EXPIRED", null);
		notification("RULE_CHANGED", study, owner, null, start.minusSeconds(1), "FAILED", "HTTP_400");
		notification("RULE_CHANGED", study, owner, null, seoul(week.plusWeeks(1), 0, 0), "FAILED", "HTTP_400");

		JsonNode body = metrics(week);

		assertMetric(body, OpsMetricKey.NOTIFICATION_SUCCESS_RATIO, 0.6, 3L, 5L);
		assertMetric(body, OpsMetricKey.NOTIFICATION_NO_SUBSCRIPTION, 1.0, null, null);
		assertMetric(body, OpsMetricKey.OWNER_SHARE_RATIO, null, null, 2L);
	}

	@Test
	@DisplayName("S24: 알림 기록이 90일이 지나 지워지기 시작한 주는 알림 지표를 잴 수 없다고 한다 (0이라고 하지 않음)")
	void notificationMetricsAreUnavailableAfterRetention() {
		LocalDate week = LocalDate.of(2020, 4, 20);
		clock.setInstant(seoul(week, 0, 0).plus(Duration.ofDays(90)).minusSeconds(1));
		assertMetric(metrics(week), OpsMetricKey.NOTIFICATION_SUCCESS_RATIO, null, 0L, 0L);

		clock.advance(Duration.ofSeconds(1));
		JsonNode body = metrics(week);

		for (OpsMetricKey key : List.of(OpsMetricKey.REMINDER_CONVERSION, OpsMetricKey.OWNER_SHARE_RATIO,
				OpsMetricKey.NOTIFICATION_SUCCESS_RATIO, OpsMetricKey.NOTIFICATION_NO_SUBSCRIPTION)) {
			assertMetric(body, key, null, null, null);
		}
	}

	// --- 앱이 잰 값과 수신함 (10.2) ---

	@Test
	@DisplayName("S24: 하루 합계로 남긴 값의 주간 지표: 웹훅 지연 p95, 메운 수, 식별 실패율, 판정 배치, 구독 정리, 오늘 현황 API")
	void measuredMetrics() {
		LocalDate week = LocalDate.of(2020, 3, 23);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));
		stat(DailyStat.WEBHOOK_DELAY, week, 500, 96, 40_000, 480);
		stat(DailyStat.WEBHOOK_DELAY, week.plusDays(6), 5_000, 4, 16_000, 4_100);
		stat(DailyStat.WEBHOOK_DELAY, week.plusDays(7), 3_600_000, 1_000, 1, 1);
		stat(DailyStat.WEBHOOK_RECOVERED, week, 0, 2, 0, 0);
		stat(DailyStat.WEBHOOK_RECOVERED, week.plusDays(1), 0, 1, 0, 0);
		stat(DailyStat.SOLVES_CONFIRMED_AT_FIRST, week, 0, 18, 0, 0);
		stat(DailyStat.SOLVES_PENDING_AT_FIRST, week, 0, 2, 0, 0);
		stat(DailyStat.JUDGMENT_RUN, week, 1_000, 6, 4_200, 910);
		stat(DailyStat.JUDGMENT_RUN, week.plusDays(1), 10_000, 1, 8_300, 8_300);
		stat(DailyStat.JUDGED_DAYS, week, 0, 7, 0, 0);
		stat(DailyStat.CAUGHT_UP_DAYS, week, 0, 2, 0, 0);
		stat(DailyStat.SUBSCRIPTIONS_REMOVED, week, 0, 1, 0, 0);
		stat(DailyStat.TODAY_API, week, 50, 200, 6_000, 48);
		stat(DailyStat.TODAY_API_QUERIES, week, 0, 200, 1_800, 11);

		JsonNode body = metrics(week);

		assertMetric(body, OpsMetricKey.WEBHOOK_DELAY_P95, 500.0, null, 100L);
		assertMetric(body, OpsMetricKey.WEBHOOK_RECOVERED, 3.0, null, null);
		assertMetric(body, OpsMetricKey.IDENTIFICATION_FAILURE_RATIO, 0.1, 2L, 20L);
		assertMetric(body, OpsMetricKey.JUDGMENT_RUN_MAX, 8_300.0, null, 7L);
		assertMetric(body, OpsMetricKey.JUDGED_DAYS, 7.0, null, null);
		assertMetric(body, OpsMetricKey.CAUGHT_UP_DAYS, 2.0, null, null);
		assertMetric(body, OpsMetricKey.SUBSCRIPTIONS_REMOVED, 1.0, null, null);
		assertMetric(body, OpsMetricKey.TODAY_API_P95, 48.0, null, 200L);
		assertMetric(body, OpsMetricKey.TODAY_API_QUERIES_MAX, 11.0, null, 200L);
	}

	@ParameterizedTest
	@ValueSource(strings = { "WEBHOOK_DELAY_P95", "WEBHOOK_RECOVERED", "IDENTIFICATION_FAILURE_RATIO", "JUDGMENT_RUN_MAX",
			"JUDGED_DAYS", "CAUGHT_UP_DAYS", "SUBSCRIPTIONS_REMOVED", "TODAY_API_P95", "TODAY_API_QUERIES_MAX" })
	@DisplayName("S24: 앱이 재기 시작하기 전의 주는 잴 수 없다고 한다 (0이라고 하지 않음)")
	void measuredMetricsAreUnavailableBeforeRecordingStarted(OpsMetricKey key) {
		clock.setInstant(Instant.parse("2012-06-01T00:00:00Z"));

		assertMetric(metrics(LocalDate.of(2012, 1, 2)), key, null, null, null);
	}

	@Test
	@DisplayName("S24: 수신함 실패·DEAD 건수는 그 주에 받은 웹훅의 지금 상태다")
	void inboxFailures() {
		LocalDate week = LocalDate.of(2020, 3, 30);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));
		inbox("FAILED", seoul(week, 0, 0));
		inbox("DEAD", seoul(week, 0, 0));
		inbox("DEAD", seoul(week.plusWeeks(1), 0, 0).minusSeconds(1));
		inbox("DEAD", seoul(week.plusWeeks(1), 0, 0));
		inbox("DEAD", seoul(week, 0, 0).minusSeconds(1));
		inbox("PROCESSED", seoul(week, 1, 0));
		try {
			JsonNode body = metrics(week);

			assertMetric(body, OpsMetricKey.INBOX_FAILED, 1.0, null, null);
			assertMetric(body, OpsMetricKey.INBOX_DEAD, 2.0, null, null);
		}
		finally {
			jdbc.sql("delete from studybot.webhook_inbox where delivery_id like 's24-metrics-%'").update();
		}
	}

	// --- 전환 깔때기 (product 2.5) ---

	@Test
	@DisplayName("S24: 깔때기는 그 주 끝까지 누적이고, 단계마다 앞 단계에 든 사람 안에서만 센다. 탈퇴한 계정과 가입 7일이 안 된 사람(7일 유지)은 뺀다")
	void funnel() {
		LocalDate week = LocalDate.of(2013, 6, 3);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));
		GithubConnectionRows github = new GithubConnectionRows(jdbc);
		long study = rows.newStudy(SEOUL);
		long invitation = invitation(study);
		opens(invitation, LocalDate.of(2013, 5, 20), 4);
		opens(invitation, week.plusDays(6), 2);
		opens(invitation, week.plusDays(7), 100);
		// 초대 열기를 세기 전부터 쓰던 사람. 가입하고 정확히 7일 뒤에 풀었다
		TestUser first = github.newUser("s24-funnel-first", seoul(LocalDate.of(2013, 5, 1), 9, 0));
		Instant firstJoined = seoul(LocalDate.of(2013, 5, 2), 9, 0);
		rows.join(study, first.id(), firstJoined, LocalDate.of(2013, 5, 3));
		link(github, first, firstJoined);
		subscribe(first, firstJoined);
		rows.githubSolve(first.id(), "BOJ", "1000", "A+B", firstJoined.plusSeconds(60));
		rows.solve(first.id(), "BOJ", "1001", firstJoined.plus(Duration.ofDays(7)));
		// 연결했지만 수동 인증만 했고 7일이 되기 전에 멈췄다
		TestUser stopped = github.newUser("s24-funnel-stopped", seoul(LocalDate.of(2013, 5, 20), 0, 0));
		Instant stoppedJoined = seoul(LocalDate.of(2013, 5, 22), 9, 0);
		rows.join(study, stopped.id(), stoppedJoined, LocalDate.of(2013, 5, 23));
		link(github, stopped, stoppedJoined);
		rows.solve(stopped.id(), "BOJ", "1002", stoppedJoined.plus(Duration.ofDays(7)).minusSeconds(1));
		rows.solve(stopped.id(), "BOJ", "1003", seoul(week.plusWeeks(1), 0, 0));
		// 그 주에 가입해 7일이 지나지 않았다
		TestUser recent = github.newUser("s24-funnel-recent", seoul(week.plusDays(5), 9, 0));
		rows.join(study, recent.id(), seoul(week.plusDays(5), 10, 0), week.plusDays(6));
		subscribe(recent, seoul(week.plusDays(5), 11, 0));
		// 가입하지 않고 연결과 알림만 했다
		TestUser notJoined = github.newUser("s24-funnel-not-joined", seoul(week.plusWeeks(1), 0, 0).minusSeconds(1));
		link(github, notJoined, seoul(week.plusWeeks(1), 0, 0).minusSeconds(1));
		subscribe(notJoined, seoul(week.plusWeeks(1), 0, 0).minusSeconds(1));
		// 다음 주에 들어온 사람과 탈퇴한 사람
		TestUser nextWeek = github.newUser("s24-funnel-next-week", seoul(week.plusWeeks(1), 0, 0));
		rows.join(study, nextWeek.id(), seoul(week.plusWeeks(1), 0, 0), week.plusWeeks(1));
		TestUser deleted = github.newUser("s24-funnel-deleted", seoul(LocalDate.of(2013, 5, 21), 9, 0));
		rows.join(study, deleted.id(), stoppedJoined, LocalDate.of(2013, 5, 23));
		jdbc.sql("update studybot.users set deleted_at = :now where id = :id")
			.param("now", Timestamp.from(clock.instant()))
			.param("id", deleted.id())
			.update();

		JsonNode funnel = metrics(week).get("funnel");

		assertThat(funnel.get("invitationOpensSince").asString()).isEqualTo("2013-05-20");
		assertThat(funnel.get("steps").valueStream()
			.map(step -> "%s %d/%s %s".formatted(step.get("step").asString(), step.get("count").asLong(),
					step.get("base").isNull() ? "-" : step.get("base").asString(),
					step.get("ratio").isNull() ? "-" : "%.3f".formatted(step.get("ratio").asDouble())))
			.toList()).containsExactly("INVITATION_OPENED 6/- -", "LOGGED_IN 3/6 0.500", "JOINED 3/4 0.750",
					"REPO_LINKED 2/3 0.667", "FIRST_AUTO_SOLVE 1/2 0.500", "PUSH_ALLOWED 2/3 0.667", "RETAINED_7_DAYS 1/2 0.500");
	}

	@Test
	@DisplayName("S24: 레포 연결을 끊은 사람도 GitHub 연결 단계에 계속 센다")
	void funnelKeepsUnlinkedUsers() {
		LocalDate week = LocalDate.of(2014, 6, 2);
		clock.setInstant(seoul(week.plusWeeks(1), 9, 0));
		long linkedBefore = linkedCount(week);
		GithubConnectionRows github = new GithubConnectionRows(jdbc);
		TestUser user = github.newUser("s24-funnel-unlinked", seoul(week, 9, 0));
		rows.join(rows.newStudy(SEOUL), user.id(), seoul(week, 10, 0), week.plusDays(1));
		link(github, user, seoul(week, 11, 0));
		assertThat(linkedCount(week) - linkedBefore).isEqualTo(1);

		jdbc.sql("update studybot.linked_repositories set status = 'INACTIVE' where user_id = :user")
			.param("user", user.id())
			.update();

		assertThat(linkedCount(week) - linkedBefore).isEqualTo(1);
	}

	@Test
	@DisplayName("S24: 초대 열기를 세기 전의 주는 로그인 단계의 비율이 없다. 열기는 0번이다")
	void funnelBeforeOpensWereRecorded() {
		clock.setInstant(Instant.parse("2012-06-01T00:00:00Z"));

		JsonNode funnel = metrics(LocalDate.of(2012, 1, 2)).get("funnel");

		assertThat(funnel.get("invitationOpensSince").isNull()).isTrue();
		assertThat(funnel.get("steps").get(1).get("ratio").isNull()).isTrue();
	}

	// --- 응답 ---

	@Test
	@DisplayName("S24: 응답에 보내지 못한 운영 알림 수가 있고, 운영 채널 웹훅 주소는 없다 (9.6)")
	void showsUnsentAlerts() {
		clock.setInstant(seoul(LocalDate.of(2020, 4, 13), 9, 0));
		LocalDate week = LocalDate.of(2020, 4, 6);
		long before = metrics(week).get("unsentAlerts").asLong();
		String key = "S24:" + UUID.randomUUID();
		jdbc.sql("""
				insert into studybot.ops_alerts (kind, dedupe_key, message, status, next_attempt_at, sent_at, created_at)
				values ('INBOX_DEAD', :key || ':1', 'm', 'PENDING', now(), null, now()),
					('INBOX_DEAD', :key || ':2', 'm', 'FAILED', now(), null, now()),
					('INBOX_DEAD', :key || ':3', 'm', 'SENT', now(), now(), now())
				""").param("key", key).update();
		try {
			JsonNode body = metrics(week);
			assertThat(body.get("unsentAlerts").asLong() - before).isEqualTo(2);
			assertThat(body.toString()).doesNotContain(DiscordStub.opsWebhook().token()).doesNotContain("/webhooks/");
		}
		finally {
			jdbc.sql("delete from studybot.ops_alerts where dedupe_key like :key || ':%'").param("key", key).update();
		}
	}

	// --- 도우미 ---

	private JsonNode metrics(LocalDate week) {
		MvcTestResult result = api.get(admin, "/admin/metrics?week=" + week);
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result);
	}

	private static void assertMetric(JsonNode body, OpsMetricKey key, @Nullable Double value, @Nullable Long numerator,
			@Nullable Long denominator) {
		JsonNode metric = body.get("metrics")
			.valueStream()
			.filter(node -> node.get("key").asString().equals(key.name()))
			.findFirst()
			.orElseThrow(() -> new AssertionError("지표가 없어요: " + key));
		assertThat(metric.get("value").isNull() ? null : metric.get("value").asDouble()).as(key + " 값").isEqualTo(value);
		assertThat(metric.get("numerator").isNull() ? null : metric.get("numerator").asLong()).as(key + " 분자")
			.isEqualTo(numerator);
		assertThat(metric.get("denominator").isNull() ? null : metric.get("denominator").asLong()).as(key + " 분모")
			.isEqualTo(denominator);
	}

	private long linkedCount(LocalDate week) {
		return metrics(week).get("funnel")
			.get("steps")
			.valueStream()
			.filter(step -> step.get("step").asString().equals("REPO_LINKED"))
			.findFirst()
			.orElseThrow()
			.get("count")
			.asLong();
	}

	private void setSource(long solveId, String source) {
		jdbc.sql("update studybot.solve_records set source = :source where id = :id")
			.param("source", source)
			.param("id", solveId)
			.update();
	}

	private void setStatus(long solveId, String status) {
		jdbc.sql("update studybot.solve_records set status = :status where id = :id")
			.param("status", status)
			.param("id", solveId)
			.update();
	}

	private void setSeasonStatus(long seasonId, String status) {
		jdbc.sql("update studybot.seasons set status = :status where id = :id")
			.param("status", status)
			.param("id", seasonId)
			.update();
	}

	private void judged(long studyId, long userId, LocalDate day, String result, String source) {
		rows.markJudged(studyId, userId, day, result);
		jdbc.sql("""
				update studybot.member_days set result_source = :source
				where study_id = :studyId and user_id = :userId and study_day = :day
				""").param("source", source).param("studyId", studyId).param("userId", userId).param("day", day).update();
	}

	private void notification(String type, long studyId, long userId, @Nullable LocalDate day, Instant createdAt,
			String status, @Nullable String error) {
		long id = notifications.insertPending(type, studyId, userId, day, "{}", createdAt, createdAt.plusSeconds(3600));
		jdbc.sql("update studybot.notifications set status = :status, last_error = :error, sent_at = :sentAt where id = :id")
			.param("status", status)
			.param("error", error)
			.param("sentAt", "SENT".equals(status) ? Timestamp.from(createdAt) : null)
			.param("id", id)
			.update();
	}

	private void stat(DailyStat stat, LocalDate day, long bucket, long count, long total, long max) {
		jdbc.sql("""
				insert into studybot.ops_daily_stats (day, metric, bucket, count, total, max_value)
				values (:day, :metric, :bucket, :count, :total, :max)
				""")
			.param("day", day)
			.param("metric", stat.name())
			.param("bucket", bucket)
			.param("count", count)
			.param("total", total)
			.param("max", max)
			.update();
	}

	private void inbox(String status, Instant receivedAt) {
		jdbc.sql("""
				insert into studybot.webhook_inbox (source, delivery_id, event_type, received_at, status, attempts,
					next_attempt_at, processed_at)
				values ('GITHUB', :deliveryId, 'push', :receivedAt, :status, 1, :nextAttemptAt, :processedAt)
				""")
			.param("deliveryId", "s24-metrics-" + UUID.randomUUID())
			.param("receivedAt", Timestamp.from(receivedAt))
			.param("status", status)
			.param("nextAttemptAt", "FAILED".equals(status) ? Timestamp.from(receivedAt) : null)
			.param("processedAt", "PROCESSED".equals(status) ? Timestamp.from(receivedAt) : null)
			.update();
	}

	private long invitation(long studyId) {
		return jdbc.sql("""
				insert into studybot.invitations (study_id, token_hash, expires_at, max_uses, created_by, created_at)
				select id, sha256(cast(:seed as bytea)), now(), 1, owner_id, now() from studybot.studies where id = :studyId
				returning id
				""")
			.param("seed", UUID.randomUUID().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))
			.param("studyId", studyId)
			.query(Long.class)
			.single();
	}

	private void opens(long invitationId, LocalDate day, long opens) {
		jdbc.sql("insert into studybot.invitation_opens (invitation_id, day, opens) values (:id, :day, :opens)")
			.param("id", invitationId)
			.param("day", day)
			.param("opens", opens)
			.update();
	}

	private static void link(GithubConnectionRows github, TestUser user, Instant at) {
		github.insertLink(user, github.insertLinkedInstallation(user, at), GithubConnectionRows.newRepoId(),
				user.login() + "/algorithm", "ACTIVE", at);
	}

	private void subscribe(TestUser user, Instant at) {
		jdbc.sql("""
				insert into studybot.push_subscriptions (user_id, endpoint, p256dh, auth, created_at)
				values (:userId, :endpoint, 'p256dh', 'auth', :at)
				""")
			.param("userId", user.id())
			.param("endpoint", "https://push.example.invalid/" + UUID.randomUUID())
			.param("at", Timestamp.from(at))
			.update();
	}

}
