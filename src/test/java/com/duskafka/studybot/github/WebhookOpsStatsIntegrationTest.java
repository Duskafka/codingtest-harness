package com.duskafka.studybot.github;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.common.ops.DailyStat;
import com.duskafka.studybot.common.ops.DailyStats;
import com.duskafka.studybot.common.ops.OpsAlertKind;
import com.duskafka.studybot.common.ops.OpsAlertRows;
import com.duskafka.studybot.common.ops.OpsAlertRows.OpsAlertRow;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import com.duskafka.studybot.verification.ops.IdentificationFailureCheck;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * S24 만들 것 1·3: push를 처리하면서 재는 값(처리 지연, 메운 수, 처음 기록할 때의 식별 결과)과 식별 실패율 급증 알림. 사람이 정함 (2026-12-23 S24 세션
 * "처음 기록한 순간", "10건 이상, 50%", "하루 한 번"). 다른 테스트가 쓰지 않는 2020년 날짜를 쓴다.
 */
class WebhookOpsStatsIntegrationTest extends WebhookTestSupport {

	private static final LocalDate DAY = LocalDate.of(2020, 9, 15);

	private static final Commit IDENTIFIED = Commit.adding("[Bronze V] Title: A+B, Time: 0 ms, Memory: 14164 KB -BaekjoonHub",
			"백준/Bronze/1000. A＋B/A＋B.java");

	@Autowired
	private DailyStats stats;

	@Autowired
	private IdentificationFailureCheck failureCheck;

	private GithubConnectionRows connections;

	private OpsAlertRows alerts;

	@BeforeEach
	void setUp() {
		pushHandler.passThrough();
		connections = new GithubConnectionRows(jdbc);
		alerts = new OpsAlertRows(jdbc);
		clean();
		clock.setInstant(seoul(DAY, 12, 0));
	}

	@AfterEach
	void tearDown() {
		clean();
	}

	@Test
	@DisplayName("S24: 워커가 처리한 웹훅의 지연을 하루 합계로 남긴다")
	void recordsProcessingDelay() {
		String delivery = newDeliveryId();
		sendSignedWithoutProcessing("push", delivery, payload("push.json"));
		clock.advance(Duration.ofMillis(1_200));

		inboxProcessor.process(onlyInboxRow(delivery).id());
		stats.flush();

		assertThat(stats.totals(DailyStat.WEBHOOK_DELAY, DAY, DAY)).satisfies(delay -> {
			assertThat(delay.count()).isEqualTo(1);
			assertThat(delay.total()).isEqualTo(1_200);
		});
	}

	@Test
	@DisplayName("S24: 누락 복구로 다시 온 전달을 처리하면 메운 수에 넣는다")
	void recordsRecoveredDeliveries() {
		String delivery = newDeliveryId();
		Instant now = clock.instant();
		jdbc.sql("""
				insert into studybot.webhook_redeliveries
					(delivery_guid, event_type, github_delivery_id, original_delivered_at, status, request_count,
					first_requested_at, last_requested_at, created_at, updated_at)
				values (:guid, 'push', 1, :deliveredAt, 'REQUESTED', 1, :now, :now, :now, :now)
				""")
			.param("guid", delivery)
			.param("deliveredAt", Timestamp.from(now.minusSeconds(600)))
			.param("now", Timestamp.from(now))
			.update();

		assertThat(sendSigned("push", delivery, payload("push.json"))).hasStatus(202);
		stats.flush();

		assertThat(stats.totals(DailyStat.WEBHOOK_RECOVERED, DAY, DAY).count()).isEqualTo(1);
	}

	@Test
	@DisplayName("S24: push에서 처음 기록할 때 식별한 수와 확인 대기로 남긴 수를 센다. 같은 커밋이 다시 와도 또 세지 않는다")
	void countsIdentificationAtFirstRecord() {
		Pusher pusher = newPusher("s24-identify");
		Commit unidentified = Commit.adding("문제 풀이", "misc/solution1.java");
		byte[] body = PushPayloads.push(pusher.repoId(), PushPayloads.MAIN, List.of(IDENTIFIED, unidentified));

		sendSigned("push", newDeliveryId(), body);
		sendSigned("push", newDeliveryId(), body);
		stats.flush();

		assertThat(stats.totals(DailyStat.SOLVES_CONFIRMED_AT_FIRST, DAY, DAY).count()).isEqualTo(1);
		assertThat(stats.totals(DailyStat.SOLVES_PENDING_AT_FIRST, DAY, DAY).count()).isEqualTo(1);
	}

	@Test
	@DisplayName("S24: 그날 push 풀이 10건 가운데 절반이 확인 대기면 알린다. 9건이면 아니고, 하루 한 번이다")
	void identificationFailureSpikeRaisesOnceADay() {
		Pusher pusher = newPusher("s24-identify-spike");
		push(pusher, 0, 9);
		stats.flush();
		failureCheck.run();
		assertThat(alerts.of(OpsAlertKind.IDENTIFICATION_FAILURES)).isEmpty();

		push(pusher, 9, 1);
		stats.flush();
		failureCheck.run();
		failureCheck.run();

		assertThat(alerts.of(OpsAlertKind.IDENTIFICATION_FAILURES)).singleElement().satisfies(alert -> {
			assertThat(alert.dedupeKey()).isEqualTo("IDENTIFICATION_FAILURES:2020-09-15");
			assertThat(alert.message()).contains("10건 중 10건").doesNotContain("s24-identify-spike");
		});

		clock.setInstant(seoul(DAY.plusDays(1), 0, 3));
		failureCheck.run();
		assertThat(alerts.of(OpsAlertKind.IDENTIFICATION_FAILURES)).as("어제 것을 다시 알리지 않는다").hasSize(1)
			.extracting(OpsAlertRow::status)
			.containsExactly("PENDING");
	}

	private void push(Pusher pusher, int from, int count) {
		List<Commit> commits = new ArrayList<>();
		for (int i = from; i < from + count; i++) {
			commits.add(Commit.adding("문제 풀이 " + i, "misc/solution" + i + ".java"));
		}
		assertThat(sendSigned("push", newDeliveryId(), PushPayloads.push(pusher.repoId(), PushPayloads.MAIN, commits)))
			.hasStatus(202);
	}

	private Pusher newPusher(String login) {
		TestUser user = connections.newUser(login, clock.instant());
		long repoId = GithubConnectionRows.newRepoId();
		connections.insertLink(user, connections.insertLinkedInstallation(user, clock.instant()), repoId,
				user.login() + "/algorithm", "ACTIVE", clock.instant());
		return new Pusher(user.id(), repoId);
	}

	private void clean() {
		stats.flush();
		jdbc.sql("delete from studybot.ops_daily_stats where day between '2020-09-01' and '2020-09-30'").update();
		alerts.clear();
	}

	private record Pusher(long userId, long repoId) {
	}

}
