package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** S23 이전 버전으로 롤백할 때와 다시 올릴 때 돌리는 SQL ({@code deploy/README.md} '수동 롤백'). */
class StudyClosingRollbackIntegrationTest extends StudyClosingTestSupport {

	@Test
	@DisplayName("S23: S23 이전 버전으로 되돌릴 때는 배포 문서의 SQL이 취소한 기수를 예정으로 바꾸고, 다시 올릴 때는 닫던 스터디를 이어서 닫는다. 다른 스터디는 그대로다")
	void closingSurvivesARollback() throws IOException {
		LedgerStudy open = study("s23-rollback-open", "FINE");
		judgeAt(open, seoul(NOV_20, 10, 0));
		LedgerStudy reserved = study("s23-rollback-reserved", "FINE");
		close(reserved);
		LedgerStudy closed = closedStudy("s23-rollback-closed", "FINE");

		run("closing-before-rollback.sql");

		assertThat(season(reserved.studyId(), 2).status()).isEqualTo("SCHEDULED");
		assertThat(season(closed.studyId(), 2).status()).isEqualTo("SCHEDULED");
		// 옛 버전은 닫히는 날을 몰라서 기수만 정산 중으로 바꾸고 스터디는 닫지 않은 채 날을 지나간다.
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", NOV_22)
			.param("id", reserved.studyId())
			.update();
		jdbc.sql("update studybot.seasons set status = 'SETTLING', settling_started_at = :at where id = :id")
			.param("at", Timestamp.from(JUDGE_AT))
			.param("id", reserved.seasonId())
			.update();

		run("closing-after-rollback.sql");
		run("closing-after-rollback.sql");

		assertThat(status(reserved.studyId())).isEqualTo("CLOSED");
		assertThat(season(reserved.studyId(), 2).status()).isEqualTo("CANCELLED");
		assertThat(status(closed.studyId())).isEqualTo("CLOSED");
		assertThat(season(closed.studyId(), 2).status()).isEqualTo("CANCELLED");
		assertThat(status(open.studyId())).isEqualTo("ACTIVE");
		assertThat(season(open.studyId(), 2).status()).isEqualTo("SCHEDULED");
		for (LedgerStudy study : new LedgerStudy[] { reserved, closed }) {
			judgeAt(study, JUDGE_AT.plus(Duration.ofHours(72)));
			assertThat(season(study.studyId(), 1).status()).as("정산이 이어서 확정된다").isEqualTo("CLOSED");
		}
	}

	@Test
	@DisplayName("S23: 다시 올린 새 버전이 먼저 떠서 SQL을 돌리기 전에 판정 배치가 돌아도, 다음 기수의 시작일 전이면 닫던 스터디는 닫히고 다음 기수는 시작하지 않는다")
	void newVersionMayRunBeforeTheSql() throws IOException {
		LedgerStudy reserved = study("s23-rollback-early", "FINE");
		close(reserved);
		LedgerStudy closed = closedStudy("s23-rollback-early-closed", "FINE");
		run("closing-before-rollback.sql");
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", NOV_22)
			.param("id", reserved.studyId())
			.update();
		jdbc.sql("update studybot.seasons set status = 'SETTLING', settling_started_at = :at where id = :id")
			.param("at", Timestamp.from(JUDGE_AT))
			.param("id", reserved.seasonId())
			.update();

		for (LedgerStudy study : new LedgerStudy[] { reserved, closed }) {
			judgeAt(study, seoul(NOV_22.plusDays(2), 0, 40));
			assertThat(status(study.studyId())).isEqualTo("CLOSED");
			judgeAt(study, seoul(NOV_29, 10, 0));
			assertThat(season(study.studyId(), 1).status()).isEqualTo("CLOSED");
			assertThat(season(study.studyId(), 2).status()).as("시작일이 지나도 시작하지 않는다").isEqualTo("SCHEDULED");
		}
		run("closing-after-rollback.sql");

		assertThat(season(reserved.studyId(), 2).status()).isEqualTo("CANCELLED");
		assertThat(season(closed.studyId(), 2).status()).isEqualTo("CANCELLED");
		assertThat(ledger.entries(reserved.studyId())).as("닫히는 날 뒤에는 벌금이 없다").isEmpty();
	}

	@Test
	@DisplayName("S23 (R14 예외, 5.16): 되돌린 동안 닫히는 날을 판정하기 전에 계정 삭제로 닫힌 스터디는, 다시 올릴 때 예약으로 닫힌 것으로 바뀌지 않는다")
	void accountDeletionDuringTheRollbackIsNotAScheduledClosing() throws IOException {
		LedgerStudy study = study("s23-rollback-deleted", "FINE");
		close(study);
		run("closing-before-rollback.sql");
		// 옛 버전의 계정 삭제는 상태만 바꾸고 닫히는 날은 그대로 둔다.
		jdbc.sql("update studybot.studies set status = 'CLOSED' where id = :id").param("id", study.studyId()).update();

		run("closing-after-rollback.sql");
		run("closing-after-rollback.sql");

		assertThat(status(study.studyId())).isEqualTo("CLOSED");
		assertThat(closingDay(study.studyId())).isNull();
		assertThat(season(study.studyId(), 2).status()).isEqualTo("CANCELLED");
	}

	private void run(String file) throws IOException {
		jdbc.sql(Files.readString(Path.of("deploy", "db", file))).update();
	}

}
