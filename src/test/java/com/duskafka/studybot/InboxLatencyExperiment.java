package com.duskafka.studybot;

import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.github.GithubConnectionRows;
import com.duskafka.studybot.github.GithubConnectionRows.TestUser;
import com.duskafka.studybot.github.WebhookSigner;
import com.duskafka.studybot.github.WebhookTestConfiguration;
import com.duskafka.studybot.github.WebhookTestConfiguration.RecordingPushHandler;
import com.duskafka.studybot.progress.StudyDayRows;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * S18 측정 (만들 것 7, ADR-005, architecture 6장 ①). P1(받은 요청 안에서 처리)과 P2(수신은 저장만 하고 워커가 처리·재시도)의 응답 시간,
 * 처리 지연, 끝난 뒤 실패 건수를 같은 부하와 같은 일시 실패 주입으로 잰다. 결과와 해석은 {@code docs/experiments/S18-inbox-worker.md}에
 * 있다.
 *
 * <p>기본 빌드({@code test})에서 빠지고 {@code ./gradlew experiment -PexperimentLabel=p2}로 돈다. 같은 파일을 master(P1)의 작업
 * 트리에도 복사해 그대로 돌린다. 그래서 두 코드에 다 있는 것만 쓴다: 실제 HTTP 수신, 수신함 테이블, 테스트 push 처리기 감싸기
 * ({@link RecordingPushHandler}). P2 전용 속성(워커 스케줄, 백오프 기준 1초)은 P1에서는 쓰이지 않는다.
 *
 * <ul>
 * <li>시계는 앱의 실제 시계다 ({@link IntegrationTest}의 테스트 시계를 쓰지 않음). 워커가 실제 시간으로 돌고 다음 시도 시각을 본다.</li>
 * <li>부하: 멤버 {@value #USERS}명(각자 연결 레포와 스터디 하나)의 push {@value #PUSHES}건을 동시 {@value #CONCURRENCY}개로 보낸다. push마다
 * 새 문제 하나를 더하는 커밋 하나다. 앞서 {@value #WARMUP}건을 같은 방식으로 보내 데우고 결과에서 뺀다.</li>
 * <li>일시 실패: {@value #FAIL_EVERY}건마다 한 건은 처리기의 첫 시도가 예외를 던진다. 두 번째 시도부터는 실제 처리기가 처리한다.</li>
 * </ul>
 */
@Tag("experiment")
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = { "studybot.github.inbox.cron=* * * * * *", "studybot.github.inbox.metrics-cron=-",
				"studybot.github.inbox.backoff-base=1s" })
@Import({ TestcontainersConfiguration.class, GithubAppTestConfiguration.class, WebPushTestConfiguration.class,
		DiscordTestConfiguration.class, WebhookTestConfiguration.class })
class InboxLatencyExperiment {

	static final int USERS = 50;

	static final int PUSHES = 500;

	static final int WARMUP = 50;

	static final int CONCURRENCY = 8;

	static final int FAIL_EVERY = 10;

	static final Duration DRAIN_TIMEOUT = Duration.ofMinutes(5);

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@LocalServerPort
	private int port;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private Clock clock;

	@Autowired
	private RecordingPushHandler pushHandler;

	private final Set<String> failFirst = ConcurrentHashMap.newKeySet();

	private final Set<String> failedOnce = ConcurrentHashMap.newKeySet();

	@Test
	void measure() throws Exception {
		String label = System.getProperty("studybot.experiment.label", "run");
		List<Member> members = members();
		this.pushHandler.willDo(event -> {
			if (this.failFirst.contains(event.deliveryId()) && this.failedOnce.add(event.deliveryId())) {
				throw new IllegalStateException("실험: 첫 시도 일시 실패");
			}
			return this.pushHandler.delegate(event);
		});
		HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();

		send(client, members, WARMUP, 0);
		drain(0);

		long baseline = this.jdbc.sql("select coalesce(max(id), 0) from studybot.webhook_inbox")
			.query(Long.class)
			.single();
		long solvesBefore = countSolves();
		long started = System.nanoTime();
		List<Long> responseNanos = send(client, members, PUSHES, WARMUP);
		long sent = System.nanoTime();
		drain(baseline);
		long drained = System.nanoTime();

		List<Row> rows = this.jdbc.sql("""
				select status, attempts, received_at, processed_at from studybot.webhook_inbox where id > :baseline
				""")
			.param("baseline", baseline)
			.query((rs, n) -> new Row(rs.getString("status"), rs.getInt("attempts"),
					rs.getObject("received_at", OffsetDateTime.class),
					rs.getObject("processed_at", OffsetDateTime.class)))
			.list();
		assertThat(rows).hasSize(PUSHES);
		String report = report(label, responseNanos, rows, countSolves() - solvesBefore, sent - started,
				drained - started);
		System.out.println(report);
		Path out = Path.of("build", "experiments", "inbox-latency-" + label + ".md");
		Files.createDirectories(out.getParent());
		Files.writeString(out, report, StandardCharsets.UTF_8);
	}

	/** 멤버마다 사용자, 연결 레포, 스터디(서울, 00:00, 유예 30분, 목표 1문제, 지금을 담은 기수) 하나. */
	private List<Member> members() {
		GithubConnectionRows connections = new GithubConnectionRows(this.jdbc);
		StudyDayRows studyDays = new StudyDayRows(this.jdbc);
		LocalDate today = LocalDate.now(this.clock.withZone(StudyDayRows.SEOUL));
		List<Member> members = new ArrayList<>();
		for (int i = 0; i < USERS; i++) {
			TestUser user = connections.newUser("exp" + i, this.clock.instant().minus(Duration.ofDays(60)));
			long installationId = connections.insertLinkedInstallation(user, this.clock.instant());
			long repoId = GithubConnectionRows.newRepoId();
			connections.insertLink(user, installationId, repoId, user.login() + "/algorithm", "ACTIVE",
					this.clock.instant());
			long studyId = studyDays.newStudy(StudyDayRows.SEOUL);
			studyDays.addRule(studyId, today.minusDays(30), 1, LocalTime.MIDNIGHT, 30, "");
			studyDays.addSeason(studyId, 1, today.minusDays(30), today.plusDays(30));
			studyDays.join(studyId, user.id(), today.minusDays(30));
			members.add(new Member(user.id(), repoId));
		}
		return members;
	}

	/** push {@code count}건을 동시 {@value #CONCURRENCY}개로 보내고 응답 시간을 돌려준다. 202가 아니면 실패한다. */
	private List<Long> send(HttpClient client, List<Member> members, int count, int offset) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY);
		try {
			List<Future<Long>> futures = new ArrayList<>();
			for (int i = 0; i < count; i++) {
				int seq = offset + i;
				Member member = members.get(seq % members.size());
				String delivery = UUID.randomUUID().toString();
				if (seq % FAIL_EVERY == FAIL_EVERY - 1) {
					this.failFirst.add(delivery);
				}
				byte[] body = push(member.repoId(), 10000 + seq);
				futures.add(pool.submit(() -> post(client, delivery, body)));
			}
			List<Long> nanos = new ArrayList<>();
			for (Future<Long> future : futures) {
				nanos.add(future.get());
			}
			return nanos;
		}
		finally {
			pool.shutdown();
		}
	}

	private long post(HttpClient client, String delivery, byte[] body) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + "/webhooks/github"))
			.header("Content-Type", "application/json")
			.header("X-GitHub-Event", "push")
			.header("X-GitHub-Delivery", delivery)
			.header("X-Hub-Signature-256", WebhookSigner.sign(body))
			.POST(HttpRequest.BodyPublishers.ofByteArray(body))
			.build();
		long start = System.nanoTime();
		HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
		long elapsed = System.nanoTime() - start;
		assertThat(response.statusCode()).as("delivery %s", delivery).isEqualTo(202);
		return elapsed;
	}

	/** 아직 처리할 차례가 남은 행(대기, 다음 시도 시각이 있는 FAILED)이 없어질 때까지 기다린다. P1은 응답 때 이미 끝나 있다. */
	private void drain(long baseline) throws InterruptedException {
		long deadline = System.nanoTime() + DRAIN_TIMEOUT.toNanos();
		while (true) {
			long pending = this.jdbc.sql("""
					select count(*) from studybot.webhook_inbox
					where id > :baseline and (status = 'RECEIVED' or (status = 'FAILED' and next_attempt_at is not null))
					""").param("baseline", baseline).query(Long.class).single();
			if (pending == 0) {
				return;
			}
			if (System.nanoTime() > deadline) {
				throw new IllegalStateException("처리할 행이 남았어요: " + pending);
			}
			Thread.sleep(100);
		}
	}

	private long countSolves() {
		return this.jdbc.sql("select count(*) from studybot.study_day_solves").query(Long.class).single();
	}

	/** 커밋 하나로 백준 문제 하나를 더한 push 본문. 테스트 샘플 {@code push.json}을 바탕으로 한다. */
	private static byte[] push(long repoId, int problemNo) throws IOException {
		ObjectNode root;
		try (InputStream in = Objects.requireNonNull(
				InboxLatencyExperiment.class.getResourceAsStream("/github-payloads/push.json"), "push.json")) {
			root = (ObjectNode) JSON.readTree(in.readAllBytes());
		}
		ObjectNode commit = ((ObjectNode) root.get("commits").get(0)).deepCopy();
		String sha = newSha();
		commit.put("id", sha);
		commit.put("tree_id", newSha());
		commit.put("message", "[Bronze V] Title: 실험, Time: 0 ms, Memory: 14164 KB -BaekjoonHub");
		ArrayNode added = JSON.createArrayNode();
		added.add("백준/Bronze/" + problemNo + ". 실험/실험.java");
		commit.set("added", added);
		commit.set("modified", JSON.createArrayNode());
		commit.set("removed", JSON.createArrayNode());
		ArrayNode commits = JSON.createArrayNode();
		commits.add(commit);
		root.put("ref", "refs/heads/main");
		root.put("deleted", false);
		root.put("created", false);
		root.put("before", newSha());
		root.put("after", sha);
		((ObjectNode) root.get("repository")).put("id", repoId);
		root.set("commits", commits);
		root.set("head_commit", commit.deepCopy());
		return JSON.writeValueAsBytes(root);
	}

	private static String newSha() {
		byte[] bytes = new byte[20];
		ThreadLocalRandom.current().nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}

	private static String report(String label, List<Long> responseNanos, List<Row> rows, long solves, long sendNanos,
			long drainNanos) {
		List<Double> response = responseNanos.stream().map(nanos -> nanos / 1_000_000.0).sorted().toList();
		List<Double> delay = rows.stream()
			.filter(row -> row.processedAt() != null)
			.map(row -> Duration.between(row.receivedAt(), Objects.requireNonNull(row.processedAt())).toNanos()
					/ 1_000_000.0)
			.sorted()
			.toList();
		Map<String, Long> byStatus = new TreeMap<>();
		Map<Integer, Long> byAttempts = new TreeMap<>();
		for (Row row : rows) {
			byStatus.merge(row.status(), 1L, Long::sum);
			byAttempts.merge(row.attempts(), 1L, Long::sum);
		}
		StringBuilder out = new StringBuilder();
		out.append("## inbox latency experiment: ").append(label).append('\n');
		out.append(String.format("- 조건: push %d건, 동시 %d, 멤버 %d명, 첫 시도 실패 %d건마다 1건 (데우기 %d건 제외)%n", PUSHES,
				CONCURRENCY, USERS, FAIL_EVERY, WARMUP));
		out.append(String.format("- 응답 시간(ms): p50 %.1f, p95 %.1f, p99 %.1f, 최대 %.1f%n", pct(response, 50),
				pct(response, 95), pct(response, 99), response.getLast()));
		out.append(String.format("- 처리 지연(processed_at − received_at, ms, 처리된 %d건): p50 %.1f, p95 %.1f, 최대 %.1f%n",
				delay.size(), pct(delay, 50), pct(delay, 95), delay.isEmpty() ? 0 : delay.getLast()));
		out.append(String.format("- 보내기 %.1f초, 보내기 시작부터 처리할 행이 없어질 때까지 %.1f초%n", sendNanos / 1e9, drainNanos / 1e9));
		out.append("- 끝난 뒤 상태별 행 수: ").append(byStatus).append('\n');
		out.append("- 시도 횟수별 행 수: ").append(byAttempts).append('\n');
		out.append("- 센 풀이(study_day_solves) 늘어난 수: ").append(solves).append('\n');
		return out.toString();
	}

	/** 가장 가까운 순위 방식의 백분위수. */
	private static double pct(List<Double> sorted, int percentile) {
		if (sorted.isEmpty()) {
			return 0;
		}
		int rank = (int) Math.ceil(percentile / 100.0 * sorted.size());
		return sorted.get(Math.max(rank, 1) - 1);
	}

	private record Member(long userId, long repoId) {

	}

	private record Row(String status, int attempts, OffsetDateTime receivedAt, @Nullable OffsetDateTime processedAt) {

	}

}
