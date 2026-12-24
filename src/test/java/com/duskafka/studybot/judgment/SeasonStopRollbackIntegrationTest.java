package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * S27 이전 버전으로 롤백할 때와 다시 올릴 때 돌리는 SQL ({@code deploy/README.md} '수동 롤백').
 *
 * <p>SQL은 DB의 지금 시각을 봐서 시계를 멈출 수 없다. 그래서 아직 오지 않은 탈퇴는 기수를 100년 뒤로 옮겨 만든다.
 */
class SeasonStopRollbackIntegrationTest extends SeasonStopTestSupport {

	@Test
	@DisplayName("S27: 되돌리기 전 SQL은 아직 오지 않은 탈퇴만 비우고, 다시 올린 뒤 SQL은 응답대로 되살린다. 이미 탈퇴한 멤버와 이어가기로 답한 멤버는 그대로다")
	void pendingStopsSurviveARollback() throws IOException {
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

		assertThat(stopOf(pending)).as("옛 버전은 left_at이 비어야 멤버로 본다").isEqualTo(new Stop(null, null));
		assertThat(stopOf(gone)).isEqualTo(goneBefore);

		run("season-stop-after-rollback.sql");
		run("season-stop-after-rollback.sql");

		assertThat(stopOf(pending)).as("앱이 정한 시각과 같다").isEqualTo(pendingBefore);
		assertThat(stopOf(gone)).isEqualTo(goneBefore);
		assertThat(stopOf(continuing)).isEqualTo(new Stop(null, null));
	}

	@Test
	@DisplayName("S27: 하루 기준 시각이 자정이 아니어도, 되살린 탈퇴 시각은 마지막 날의 규칙으로 센 그날의 끝이다 (R2)")
	void restoresTheBoundaryOfTheLastDay() throws IOException {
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

	@Test
	@DisplayName("S27: 되돌린 동안 닫기를 예약했거나, 방장이 됐거나, 나갔거나, 기수의 마지막 날이 끝났으면 되살리지 않는다")
	void doesNotRestoreWhatChangedDuringTheRollback() throws IOException {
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
		jdbc.sql("update studybot.seasons set start_day = :start, end_day = :end where id = :id")
			.param("start", NOV_28.minusYears(10))
			.param("end", NOV_28.minusYears(10).plusDays(27))
			.param("id", over.seasonId())
			.update();

		run("season-stop-after-rollback.sql");

		assertThat(stopOf(closing)).isEqualTo(new Stop(null, null));
		assertThat(stopOf(delegated)).isEqualTo(new Stop(null, null));
		assertThat(stopOf(left)).isEqualTo(leftBefore);
		assertThat(stopOf(over)).as("다음 기수로 이어갔다. 사람이 본다").isEqualTo(new Stop(null, null));
	}

	private LedgerStudy futureStoppedStudy(String prefix) {
		LedgerStudy study = stoppedStudy(prefix);
		moveToFuture(study);
		return study;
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

	private void run(String file) throws IOException {
		jdbc.sql(Files.readString(Path.of("deploy", "db", file))).update();
	}

	private record Stop(@Nullable Instant leftAt, @Nullable LocalDate lastDay) {
	}

}
