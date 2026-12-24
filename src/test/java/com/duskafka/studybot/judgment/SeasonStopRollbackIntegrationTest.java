package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.LockWaiters;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S27 이전 버전으로 롤백할 때와 다시 올릴 때 돌리는 SQL ({@code deploy/README.md} '수동 롤백').
 *
 * <p>SQL은 DB의 지금 시각을 봐서 시계를 멈출 수 없다. 그래서 아직 오지 않은 탈퇴는 기수를 100년 뒤로 옮겨 만든다.
 */
class SeasonStopRollbackIntegrationTest extends SeasonStopTestSupport {

	private static final Stop STAYS = new Stop(null, null);

	private static final int YEARS_AHEAD = 100;

	@Test
	@DisplayName("S27: 되돌리기 전 SQL은 아직 오지 않은 탈퇴만 비우고, 다시 올린 뒤 SQL은 응답대로 되살린다. 이미 탈퇴한 멤버와 이어가기로 답한 멤버는 그대로다")
	void pendingStopsSurviveARollback() {
		LedgerStudy pending = futureStoppedStudy("s27-rollback-pending");
		LedgerStudy gone = stoppedStudy("s27-rollback-gone");
		LedgerStudy continuing = lastDayStudy("s27-rollback-continue");
		answer(continuing, continuing.memberId(), "CONTINUE");
		moveToFuture(continuing);
		Stop pendingBefore = stopOf(pending);
		Stop goneBefore = stopOf(gone);
		assertThat(pendingBefore.leftAt()).as("준비").isNotNull();
		assertThat(goneBefore.leftAt()).as("준비").isEqualTo(LEAVES_AT);

		run("season-stop-before-rollback.sql");
		run("season-stop-before-rollback.sql");

		assertThat(stopOf(pending)).as("옛 버전은 left_at이 비어야 멤버로 본다").isEqualTo(STAYS);
		assertThat(stopOf(gone)).isEqualTo(goneBefore);

		run("season-stop-after-rollback.sql");
		run("season-stop-after-rollback.sql");

		assertThat(stopOf(pending)).as("앱이 정한 시각과 같다").isEqualTo(pendingBefore);
		assertThat(stopOf(gone)).isEqualTo(goneBefore);
		assertThat(stopOf(continuing)).isEqualTo(STAYS);
	}

	@Test
	@DisplayName("S27: 하루 기준 시각이 자정이 아니어도, 되살린 탈퇴 시각은 마지막 날의 규칙으로 센 그날의 끝이다 (R2)")
	void restoresTheBoundaryOfTheLastDay() {
		LedgerStudy study = lastDayStudy("s27-rollback-boundary");
		jdbc.sql("update studybot.study_rules set day_boundary = time '05:00' where study_id = :id")
			.param("id", study.studyId())
			.update();
		stop(study, study.memberId());
		moveToFuture(study);
		Stop before = stopOf(study);

		run("season-stop-before-rollback.sql");
		run("season-stop-after-rollback.sql");

		assertThat(before.leftAt()).isNotNull();
		assertThat(stopOf(study)).isEqualTo(before);
	}

	@ParameterizedTest(name = "뉴욕의 {0} {1}: {2}")
	@CsvSource({ "2127-03-08, 02:30, 2127-03-09T07:00:00Z", "2127-11-01, 01:30, 2127-11-02T05:30:00Z" })
	@DisplayName("S27: 마지막 날이 끝나는 기준 시각이 서머타임으로 없거나 두 번 있어도, 되살린 탈퇴 시각은 앱이 정한 시각과 같다 (3.3, CodeRabbit 리뷰)")
	void restoresTheBoundaryOnClockChanges(LocalDate lastDay, LocalTime dayBoundary, Instant endsAt) {
		ZoneId newYork = ZoneId.of("America/New_York");
		LedgerStudy study = lastDayStudy("s27-rollback-dst");
		jdbc.sql("update studybot.studies set timezone = :zone where id = :id")
			.param("zone", newYork.getId())
			.param("id", study.studyId())
			.update();
		jdbc.sql("update studybot.study_rules set day_boundary = :boundary where study_id = :id")
			.param("boundary", dayBoundary)
			.param("id", study.studyId())
			.update();
		moveSeasonTo(study, lastDay);
		clock.setInstant(lastDay.atTime(10, 0).atZone(newYork).toInstant());
		stop(study, study.memberId());
		assertThat(stopOf(study)).as("앱이 정한 시각").isEqualTo(new Stop(endsAt, lastDay));

		run("season-stop-before-rollback.sql");
		run("season-stop-after-rollback.sql");

		assertThat(stopOf(study)).isEqualTo(new Stop(endsAt, lastDay));
	}

	@ParameterizedTest(name = "SQL이 먼저: {0}")
	@ValueSource(booleans = { false, true })
	@DisplayName("S27: 되살리는 SQL과 겹쳐 멤버가 이어가기로 바꾸면, 어느 쪽이 먼저든 이어간다 (결정 006, CodeRabbit 리뷰)")
	void answerChangedWhileRestoring(boolean sqlFirst) throws Exception {
		LedgerStudy study = clearedStudy("s27-restore-answer");

		overlapWithRestoring(sqlFirst, () -> assertThat(answer(study, study.memberId(), "CONTINUE")).hasStatus(HttpStatus.OK));

		assertThat(stopOf(study)).isEqualTo(STAYS);
	}

	@ParameterizedTest(name = "SQL이 먼저: {0}")
	@ValueSource(booleans = { false, true })
	@DisplayName("S27: 되살리는 SQL과 겹쳐 방장이 닫기를 예약하면, 어느 쪽이 먼저든 닫히는 스터디에 탈퇴 예약이 남지 않는다 (R14, 결정 020)")
	void closingReservedWhileRestoring(boolean sqlFirst) throws Exception {
		LedgerStudy study = clearedStudy("s27-restore-closing");

		overlapWithRestoring(sqlFirst, () -> close(study));

		assertThat(stopOf(study)).isEqualTo(STAYS);
	}

	@Test
	@DisplayName("S27: 되돌린 동안 닫기를 예약했거나, 방장이 됐거나, 나갔거나, 기수의 마지막 날이 끝났으면 되살리지 않는다")
	void doesNotRestoreWhatChangedDuringTheRollback() {
		LedgerStudy closing = futureStoppedStudy("s27-rollback-closing");
		LedgerStudy delegated = futureStoppedStudy("s27-rollback-owner");
		LedgerStudy left = futureStoppedStudy("s27-rollback-left");
		LedgerStudy over = futureStoppedStudy("s27-rollback-over");
		run("season-stop-before-rollback.sql");
		jdbc.sql("update studybot.studies set closing_day = current_date where id = :id")
			.param("id", closing.studyId())
			.update();
		jdbc.sql("update studybot.memberships set role = 'MEMBER' where study_id = :id").param("id", delegated.studyId()).update();
		jdbc.sql("update studybot.memberships set role = 'OWNER' where id = :id").param("id", delegated.membershipId()).update();
		jdbc.sql("update studybot.memberships set left_at = now() where id = :id").param("id", left.membershipId()).update();
		Stop leftBefore = stopOf(left);
		moveSeasonTo(over, NOV_28.minusYears(10));

		run("season-stop-after-rollback.sql");

		assertThat(stopOf(closing)).isEqualTo(STAYS);
		assertThat(stopOf(delegated)).isEqualTo(STAYS);
		assertThat(stopOf(left)).isEqualTo(leftBefore);
		assertThat(stopOf(over)).as("다음 기수로 이어갔다. 사람이 본다").isEqualTo(STAYS);
	}

	private LedgerStudy futureStoppedStudy(String prefix) {
		LedgerStudy study = stoppedStudy(prefix);
		moveToFuture(study);
		return study;
	}

	/** 되돌리기 전 SQL이 탈퇴를 비운 스터디. 마지막 날이 100년 뒤이고, 앱의 시계도 그날이라 답을 바꿀 수 있다. */
	private LedgerStudy clearedStudy(String prefix) {
		LedgerStudy study = futureStoppedStudy(prefix);
		run("season-stop-before-rollback.sql");
		assertThat(stopOf(study)).as("준비").isEqualTo(STAYS);
		clock.setInstant(seoul(NOV_28.plusYears(YEARS_AHEAD), 10, 0));
		return study;
	}

	/**
	 * 하나를 커밋하기 전에 다른 하나를 시작한다. 뒤엣것이 끝나거나 잠금을 기다리면 앞엣것을 커밋한다. 어느 쿼리가 기다리는지는 가리지 않는다. SQL 파일은 앞의
	 * 주석이 길어 {@code pg_stat_activity}가 자른 글(1,024바이트)에 본문이 없다.
	 */
	private void overlapWithRestoring(boolean sqlFirst, Runnable request) throws Exception {
		Runnable restoring = () -> run("season-stop-after-rollback.sql");
		Runnable first = sqlFirst ? restoring : request;
		Runnable second = sqlFirst ? request : restoring;
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<?> later = new TransactionTemplate(transactionManager).execute(status -> {
				first.run();
				Future<?> running = executor.submit(second);
				await().atMost(Duration.ofSeconds(10))
					.until(() -> running.isDone() || new LockWaiters(jdbc).on("") == 1);
				return running;
			});
			later.get(30, TimeUnit.SECONDS);
		}
	}

	private void moveSeasonTo(LedgerStudy study, LocalDate lastDay) {
		jdbc.sql("update studybot.seasons set start_day = :start, end_day = :end where id = :id")
			.param("start", lastDay.minusDays(27))
			.param("end", lastDay)
			.param("id", study.seasonId())
			.update();
	}

	/** 기수와 예약한 탈퇴를 100년 뒤로 옮긴다. */
	private void moveToFuture(LedgerStudy study) {
		jdbc.sql("""
				update studybot.seasons set start_day = (start_day + interval '100 years')::date,
					end_day = (end_day + interval '100 years')::date
				where study_id = :id
				""").param("id", study.studyId()).update();
		jdbc.sql("""
				update studybot.memberships set left_at = left_at + interval '100 years',
					last_day = (last_day + interval '100 years')::date
				where study_id = :id and last_day is not null
				""").param("id", study.studyId()).update();
	}

	private Stop stopOf(LedgerStudy study) {
		return jdbc.sql("select left_at, last_day from studybot.memberships where id = :id")
			.param("id", study.membershipId())
			.query((rs, rowNum) -> new Stop(rs.getTimestamp("left_at") == null ? null : rs.getTimestamp("left_at").toInstant(),
					rs.getObject("last_day", LocalDate.class)))
			.single();
	}

	private void run(String file) {
		try {
			jdbc.sql(Files.readString(Path.of("deploy", "db", file))).update();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private record Stop(@Nullable Instant leftAt, @Nullable LocalDate lastDay) {
	}

}
