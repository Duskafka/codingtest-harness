package com.duskafka.studybot.github;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.PushPayloads.Commit;
import com.duskafka.studybot.github.inbox.InboxProcessor.ReprocessOutcome;
import com.duskafka.studybot.github.persistence.WebhookInboxStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * push의 원본을 얼마나 남기는지 (S18 후속, R16). 무시한 push의 원본은 처리를 마치면서 비우고, 연결한 레포의 push는 사람마다 하루 1MB까지만 원본을 남긴다.
 * 어느 쪽이든 수신함 행과 풀이 기록은 그대로다.
 */
@ExtendWith(OutputCaptureExtension.class)
class WebhookPayloadStorageIntegrationTest extends WebhookTestSupport {

	/** 하루의 시작. 하루는 UTC 날짜로 센다. */
	private static final Instant DAY_START = Instant.parse("2026-11-20T00:00:00Z");

	private static final String BOJ_MESSAGE = "[Silver I] Title: 미로 탐색, Time: 76 ms, Memory: 14532 KB -BaekjoonHub";

	private GithubConnectionRows rows;

	private Linked linked;

	@BeforeEach
	void setUpLinkedRepository() {
		pushHandler.passThrough();
		clock.setInstant(DAY_START.plus(Duration.ofHours(3)));
		rows = new GithubConnectionRows(jdbc);
		linked = newLinked("storage");
	}

	// --- 무시한 push ---

	@Test
	@DisplayName("S18 후속: 무시한 push(고르지 않은 레포, 기본 브랜치가 아님, 브랜치 삭제)는 원본을 바로 비우고 행은 남긴다. 까닭과 레포 ID는 로그에 남긴다")
	void ignoredPushKeepsNoPayload(CapturedOutput output) {
		List<Commit> commits = List.of(solving(2178));
		long notLinked = GithubConnectionRows.newRepoId();

		assertIgnored(PushPayloads.push(notLinked, PushPayloads.MAIN, commits), notLinked, "활성 연결이 없음", output);
		assertIgnored(PushPayloads.push(linked.repoId(), "refs/heads/other", commits), linked.repoId(), "기본 브랜치가 아님",
				output);
		assertIgnored(PushPayloads.branchDeleted(linked.repoId(), PushPayloads.MAIN), linked.repoId(), "ref를 지움", output);
	}

	private void assertIgnored(byte[] body, long repoId, String reason, CapturedOutput output) {
		InboxRow row = send(body);
		assertThat(row.status()).isEqualTo("IGNORED");
		assertThat(row.payload()).isNull();
		assertThat(row.attempts()).isEqualTo(1);
		assertThat(row.processedAt()).isEqualTo(clock.instant());
		assertThat(output).contains("push를 무시했어요: inbox=" + row.id() + ", repo=" + repoId + ", reason=" + reason);
	}

	@Test
	@DisplayName("S18 후속: 원본을 비운 전달이 다시 와도 이미 받은 것으로 알아본다 (200, 행은 하나)")
	void ignoredDeliveryIsStillRecognizedAsDuplicate() {
		String delivery = newDeliveryId();
		byte[] body = PushPayloads.push(GithubConnectionRows.newRepoId(), PushPayloads.MAIN, List.of(solving(2178)));
		assertThat(sendSigned("push", delivery, body)).hasStatus(202);

		assertThat(sendSigned("push", delivery, body)).hasStatus(200);

		assertThat(onlyInboxRow(delivery).payload()).isNull();
	}

	@Test
	@DisplayName("S18 후속: 실패한 push는 다시 처리해야 하니 원본을 남긴다. 관리자가 다시 처리해 무시로 끝나면 그때 비운다")
	void failedPushKeepsPayloadUntilItIsIgnored() {
		String delivery = newDeliveryId();
		pushHandler.willDo(event -> {
			throw new IllegalStateException("일부러 실패");
		});
		sendSigned("push", delivery,
				PushPayloads.push(GithubConnectionRows.newRepoId(), PushPayloads.MAIN, List.of(solving(2178))));
		InboxRow failed = onlyInboxRow(delivery);
		assertThat(failed.status()).isEqualTo("FAILED");
		assertThat(failed.payload()).isNotNull();

		pushHandler.passThrough();
		ReprocessOutcome outcome = inboxProcessor.reprocess(failed.id());

		assertThat(outcome.status()).isEqualTo(WebhookInboxStatus.IGNORED);
		assertThat(outcome.attempts()).isEqualTo(2);
		assertThat(onlyInboxRow(delivery).status()).isEqualTo("IGNORED");
		assertThat(onlyInboxRow(delivery).payload()).isNull();
	}

	// --- 연결한 레포의 하루 한도 ---

	@Test
	@DisplayName("S18 후속: 연결한 레포의 push는 사람마다 하루 1MB까지 원본을 남긴다. 넘는 push도 풀이는 그대로 기록하고 원본만 비운다")
	void linkedPushKeepsPayloadUpToDailyLimit() {
		InboxRow first = send(push(linked, 600_000, solving(1001)));
		InboxRow over = send(push(linked, 600_000, solving(1002)));
		InboxRow small = send(push(linked, 0, solving(1003)));

		assertThat(List.of(first, over, small)).extracting(InboxRow::status).containsOnly("PROCESSED");
		assertThat(first.payload()).isNotNull();
		assertThat(over.payload()).isNull();
		assertThat(small.payload()).as("넘긴 것은 세지 않아 남은 만큼은 더 남긴다").isNotNull();
		assertThat(problemsOf(linked.user())).containsExactly("1001", "1002", "1003");
	}

	@Test
	@DisplayName("S18 후속: 한도를 넘어 원본을 비운 뒤 처리가 실패하면 비운 것도 되돌아와서 다시 처리할 수 있다")
	void clearedPayloadComesBackWhenProcessingFails() {
		assertThat(send(push(linked, 900_000, solving(1001))).payload()).isNotNull();
		String delivery = newDeliveryId();
		pushHandler.willDo(event -> {
			pushHandler.delegate(event);
			throw new IllegalStateException("처리한 뒤 일부러 실패");
		});
		sendSigned("push", delivery, push(linked, 900_000, solving(1002)));
		InboxRow failed = onlyInboxRow(delivery);
		assertThat(failed.status()).isEqualTo("FAILED");
		assertThat(failed.payload()).isNotNull();
		assertThat(problemsOf(linked.user())).containsExactly("1001");

		pushHandler.passThrough();
		assertThat(inboxProcessor.reprocess(failed.id()).status()).isEqualTo(WebhookInboxStatus.PROCESSED);

		assertThat(problemsOf(linked.user())).containsExactly("1001", "1002");
		assertThat(onlyInboxRow(delivery).payload()).isNull();
	}

	@Test
	@DisplayName("S18 후속: 하루 한도는 사람마다 따로 세고, 날(UTC)이 바뀌면 다시 센다. 레포를 바꿔 연결해도 이어서 센다")
	void dailyLimitIsPerUserAndDay() {
		assertThat(send(push(linked, 900_000, solving(1001))).payload()).isNotNull();
		assertThat(send(push(newLinked("storage-other"), 900_000, solving(1001))).payload()).as("다른 사람").isNotNull();

		jdbc.sql("update studybot.linked_repositories set status = 'INACTIVE' where id = :id").param("id", linked.linkId()).update();
		Linked relinked = link(linked.user());
		assertThat(send(push(relinked, 900_000, solving(1002))).payload()).as("레포를 바꾼 뒤").isNull();

		clock.setInstant(DAY_START.plus(Duration.ofHours(23)));
		assertThat(send(push(relinked, 900_000, solving(1002))).payload()).as("한국 날짜로는 다음 날이지만 UTC로는 같은 날").isNull();
		clock.setInstant(DAY_START.plus(Duration.ofDays(1)));
		assertThat(send(push(relinked, 900_000, solving(1003))).payload()).as("다음 날").isNotNull();
	}

	// --- 도우미 ---

	private InboxRow send(byte[] body) {
		String delivery = newDeliveryId();
		assertThat(sendSigned("push", delivery, body)).hasStatus(202);
		return onlyInboxRow(delivery);
	}

	private Linked newLinked(String login) {
		return link(rows.newUser(login, clock.instant()));
	}

	private Linked link(TestUser user) {
		long installationId = rows.insertLinkedInstallation(user, clock.instant());
		long repoId = GithubConnectionRows.newRepoId();
		long linkId = rows.insertLink(user, installationId, repoId, user.login() + "/repo-" + repoId, "ACTIVE", clock.instant());
		return new Linked(user, repoId, linkId);
	}

	/** 백준 문제 하나를 푼 커밋. */
	private static Commit solving(int problemNo) {
		return Commit.adding(BOJ_MESSAGE, "백준/Silver/" + problemNo + ". 미로 탐색/미로 탐색.java");
	}

	/** 풀이 커밋과, 원본의 크기를 맞추려고 채운 커밋을 함께 올린 push. */
	private static byte[] push(Linked linked, int fillerBytes, Commit solve) {
		StringBuilder filler = new StringBuilder(fillerBytes);
		RandomGenerator random = RandomGenerator.getDefault();
		for (int i = 0; i < fillerBytes; i++) {
			filler.append((char) random.nextInt('0', 'z' + 1));
		}
		return PushPayloads.push(linked.repoId(), PushPayloads.MAIN,
				List.of(new Commit(PushPayloads.newSha(), filler.toString().replace('\\', '-'), List.of(), List.of()), solve));
	}

	private List<String> problemsOf(TestUser user) {
		return jdbc.sql("select problem_no from studybot.solve_records where user_id = :userId order by id")
			.param("userId", user.id())
			.query(String.class)
			.list();
	}

	private record Linked(TestUser user, long repoId, long linkId) {
	}

}
