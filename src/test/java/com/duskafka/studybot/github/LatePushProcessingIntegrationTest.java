package com.duskafka.studybot.github;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import com.duskafka.studybot.github.inbox.InboxOutcome;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.progress.StudyDayRows;
import com.duskafka.studybot.progress.StudyDayRows.StudyDaySolveRow;
import com.duskafka.studybot.progress.StudyDayRows.TestStudy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * S18 수용 기준: 워커가 받은 시각보다 늦게 처리한 push (R4 '늦게 처리된 풀이', 5.3 push 처리 순서 6, 사람이 정함 2026-12-17·18 PR #100).
 * 실제 수신 → 판정 배치 → 워커 처리 순서로 돌린다.
 *
 * <p>스터디는 {@link StudyDayRows#standardStudy}: 서울, 기준 시각 00:00, 유예 30분, 목표 1문제, 1기 11-01~11-28. 11-20의 판정 시각은
 * 11-21 00:40이다 (R9).
 */
class LatePushProcessingIntegrationTest extends WebhookTestSupport {

	private static final String BOJ_MESSAGE = "[Bronze V] Title: A+B, Time: 0 ms, Memory: 14164 KB -BaekjoonHub";

	private static final String BOJ_FILE = "백준/Bronze/1000. A＋B/A＋B.java";

	private static final LocalDate NOV_19 = LocalDate.of(2026, 11, 19);

	private static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);

	private static final LocalDate NOV_21 = LocalDate.of(2026, 11, 21);

	private static final Instant JUDGE_AT = seoul(NOV_21, 0, 40);

	@Autowired
	private DailyJudgmentBatch judgmentBatch;

	private GithubConnectionRows connections;

	private StudyDayRows studyDays;

	@BeforeEach
	void setUp() {
		pushHandler.passThrough();
		connections = new GithubConnectionRows(jdbc);
		studyDays = new StudyDayRows(jdbc);
	}

	@Test
	@DisplayName("S18: 유예 끝 직전(00:29)에 받고 유예가 끝난 뒤·전날 판정 전(00:35)에 처리한 풀이는 받은 시각대로 전날로 간다")
	void graceReceiptProcessedBeforeJudgmentGoesToPreviousDay() {
		Pusher pusher = newPusher("s18-late-grace");
		long inboxId = receiveAt(pusher, seoul(NOV_21, 0, 29));

		clock.setInstant(seoul(NOV_21, 0, 35));
		assertThat(inboxProcessor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED);

		assertThat(solveReceivedAt(pusher)).isEqualTo(seoul(NOV_21, 0, 29));
		assertThat(daysOf(pusher)).containsExactly(NOV_20);
		clock.setInstant(JUDGE_AT);
		judgmentBatch.judgeStudy(pusher.study().studyId());
		assertThat(memberDay(pusher, NOV_20).result()).isEqualTo("SUCCESS");
		assertThat(memberDay(pusher, NOV_20).resultSource()).isEqualTo("BATCH");
	}

	@Test
	@DisplayName("S18: 유예 안(00:29)에 받은 풀이를 전날 판정(00:40, 실패) 뒤 00:50에 처리하면 전날로 가고 전날을 다시 판정해 성공이 된다")
	void graceReceiptProcessedAfterFailedJudgmentCorrectsPreviousDay() {
		Pusher pusher = newPusher("s18-late-grace-fail");
		long inboxId = receiveAt(pusher, seoul(NOV_21, 0, 29));
		clock.setInstant(JUDGE_AT);
		judgmentBatch.judgeStudy(pusher.study().studyId());
		MemberDayRow judged = memberDay(pusher, NOV_20);
		assertThat(judged.result()).isEqualTo("FAIL");

		clock.setInstant(seoul(NOV_21, 0, 50));
		assertThat(inboxProcessor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED);

		MemberDayRow corrected = memberDay(pusher, NOV_20);
		assertThat(corrected.result()).isEqualTo("SUCCESS");
		assertThat(corrected.resultSource()).isEqualTo("LATE_SOLVE");
		assertThat(corrected.judgedAt()).as("판정 시각은 그대로").isEqualTo(JUDGE_AT);
		assertThat(corrected.solvedCount()).isEqualTo(1);
		assertThat(corrected.version()).as("이의 결정과 겹치면 409가 되게 버전을 올린다 (5.12): 센 수 다시 세기 +1, 정정 +1")
			.isEqualTo(judged.version() + 2);
		assertThat(daysOf(pusher)).containsExactly(NOV_20);
	}

	@Test
	@DisplayName("S18: 그날 본 구간(23:50)에 받은 풀이를 그날 판정(00:40) 뒤 00:50에 처리하면 그날로 가고 그날을 다시 판정한다")
	void mainSectionReceiptProcessedAfterJudgmentCorrectsThatDay() {
		Pusher pusher = newPusher("s18-late-main");
		long inboxId = receiveAt(pusher, seoul(NOV_20, 23, 50));
		clock.setInstant(JUDGE_AT);
		judgmentBatch.judgeStudy(pusher.study().studyId());
		assertThat(memberDay(pusher, NOV_20).result()).isEqualTo("FAIL");

		clock.setInstant(seoul(NOV_21, 0, 50));
		assertThat(inboxProcessor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED);

		MemberDayRow corrected = memberDay(pusher, NOV_20);
		assertThat(corrected.result()).isEqualTo("SUCCESS");
		assertThat(corrected.resultSource()).isEqualTo("LATE_SOLVE");
		assertThat(corrected.judgedAt()).isEqualTo(JUDGE_AT);
		assertThat(daysOf(pusher)).containsExactly(NOV_20);
		assertThat(solveReceivedAt(pusher)).isEqualTo(seoul(NOV_20, 23, 50));
	}

	// --- 도우미 ---

	private Pusher newPusher(String login) {
		clock.setInstant(seoul(NOV_20, 9, 0));
		TestUser user = connections.newUser(login, clock.instant());
		long installationId = connections.insertLinkedInstallation(user, clock.instant());
		long repoId = GithubConnectionRows.newRepoId();
		connections.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE", clock.instant());
		TestStudy study = studyDays.standardStudy(user.id());
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", NOV_19)
			.param("id", study.studyId())
			.update();
		return new Pusher(user.id(), repoId, study);
	}

	/** 그 시각에 push를 받아 수신함에 남기기만 하고(워커는 아직), 수신함 행 ID를 돌려준다. */
	private long receiveAt(Pusher pusher, Instant receivedAt) {
		clock.setInstant(receivedAt);
		String delivery = newDeliveryId();
		assertThat(sendSignedWithoutProcessing("push", delivery,
				PushPayloads.push(pusher.repoId(), PushPayloads.MAIN, List.of(Commit.adding(BOJ_MESSAGE, BOJ_FILE)))))
			.hasStatus(202);
		return onlyInboxRow(delivery).id();
	}

	private List<LocalDate> daysOf(Pusher pusher) {
		return studyDays.studyDaySolves(pusher.study().studyId(), pusher.userId())
			.stream()
			.map(StudyDaySolveRow::studyDay)
			.toList();
	}

	private Instant solveReceivedAt(Pusher pusher) {
		return jdbc.sql("select received_at from studybot.solve_records where user_id = :userId")
			.param("userId", pusher.userId())
			.query(OffsetDateTime.class)
			.single()
			.toInstant();
	}

	private MemberDayRow memberDay(Pusher pusher, LocalDate day) {
		return jdbc.sql("""
				select result, result_source, judged_at, solved_count, version from studybot.member_days
				where study_id = :studyId and user_id = :userId and study_day = :day
				""")
			.param("studyId", pusher.study().studyId())
			.param("userId", pusher.userId())
			.param("day", day)
			.query((rs, rowNum) -> new MemberDayRow(rs.getString("result"), rs.getString("result_source"),
					rs.getObject("judged_at", OffsetDateTime.class) == null ? null
							: rs.getObject("judged_at", OffsetDateTime.class).toInstant(),
					rs.getInt("solved_count"), rs.getInt("version")))
			.single();
	}

	private record Pusher(long userId, long repoId, TestStudy study) {
	}

	private record MemberDayRow(@Nullable String result, @Nullable String resultSource, @Nullable Instant judgedAt,
			int solvedCount, int version) {
	}

}
