package com.duskafka.studybot.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S15 후속: 방장 위임과 계정 삭제의 잠금 순서 (CodeRabbit PR #39 리뷰 5). 계정 삭제는 사용자 행을 잠근 뒤 스터디 행을 잠근다. 위임은 스터디
 * 행을 잠근 뒤 {@code studies.owner_id}를 새 방장으로 바꾸고, 그 FK 확인이 새 방장의 사용자 행을 {@code FOR KEY SHARE}로 잡는다. 순서가
 * 반대라 둘이 겹치면 교착이 나서 한쪽이 500으로 끝났다. 위임이 스터디 행보다 먼저 새 방장의 사용자 행을 확인하게 해 순서를 맞춘다.
 *
 * <p>위임 기록({@code study_owner_changes}, S05 후속)은 옛 방장의 사용자 행도 가리킨다. 그래서 위임은 두 사람의 사용자 행을 모두 스터디 행보다 먼저 확인한다.
 *
 * <p>순서를 재현하려고 테스트가 스터디 행을 먼저 잠근다. 위임이 그 잠금을 먼저 기다리고, 이어 계정 삭제가 들어온 뒤 잠금을 푼다.
 */
@IntegrationTest
class AccountDeletionDelegationRaceIntegrationTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private com.duskafka.studybot.MutableClock clock;

	@Test
	@DisplayName("S15 후속: 위임과 새 방장의 계정 삭제가 겹쳐도 교착 없이 끝난다 (위임 200, 삭제는 방장이 돼서 409)")
	void delegationAndDeletionOfNewOwnerDoNotDeadlock() throws Exception {
		StudyDayRows rows = new StudyDayRows(jdbc);
		TestApi api = new TestApi(mvc, jdbc);
		long owner = rows.newUser("race-delegate-owner");
		long target = rows.newUser("race-delegate-target");
		long studyId = TestApi.json(api.postJson(owner, "/api/studies", "{\"name\": \"위임 경합\", \"mode\": \"GROUP\"}"))
			.get("id")
			.asLong();
		String token = TestApi.json(api.postJson(owner, "/api/studies/{id}/invitations", "{}", studyId))
			.get("token")
			.asString();
		assertThat(api.postJson(target, "/api/invitations/{token}/accept", "{}", token)).hasStatus(HttpStatus.OK);
		Overlap overlap = delegateWhileDeleting(api, studyId, owner, target, target);

		assertThat(overlap.delegation()).as("위임").hasStatus(HttpStatus.OK);
		assertThat(overlap.deletion()).as("새 방장의 계정 삭제").hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(overlap.deletion()).get("code").asString()).isEqualTo("OWNS_STUDY");
		assertThat(jdbc.sql("select owner_id from studybot.studies where id = :id")
			.param("id", studyId)
			.query(Long.class)
			.single()).isEqualTo(target);
	}

	@Test
	@DisplayName("S05 후속: 위임과 옛 방장의 계정 삭제가 겹쳐도 교착 없이 끝난다 (위임 기록이 옛 방장의 사용자 행도 가리킴. 위임 200, 삭제 200)")
	void delegationAndDeletionOfOldOwnerDoNotDeadlock() throws Exception {
		StudyDayRows rows = new StudyDayRows(jdbc);
		TestApi api = new TestApi(mvc, jdbc);
		long owner = rows.newUser("race-old-owner");
		long target = rows.newUser("race-old-target");
		long studyId = TestApi.json(api.postJson(owner, "/api/studies", "{\"name\": \"위임 경합\", \"mode\": \"GROUP\"}"))
			.get("id")
			.asLong();
		String token = TestApi.json(api.postJson(owner, "/api/studies/{id}/invitations", "{}", studyId))
			.get("token")
			.asString();
		assertThat(api.postJson(target, "/api/invitations/{token}/accept", "{}", token)).hasStatus(HttpStatus.OK);

		Overlap overlap = delegateWhileDeleting(api, studyId, owner, target, owner);

		assertThat(overlap.delegation()).as("위임").hasStatus(HttpStatus.OK);
		assertThat(overlap.deletion()).as("옛 방장의 계정 삭제").hasStatus(HttpStatus.OK);
		assertThat(jdbc.sql("select owner_id from studybot.studies where id = :id")
			.param("id", studyId)
			.query(Long.class)
			.single()).isEqualTo(target);
		assertThat(jdbc.sql("select from_user_id from studybot.study_owner_changes where study_id = :id")
			.param("id", studyId)
			.query(Long.class)
			.list()).containsExactly(owner);
	}

	@Test
	@DisplayName("T19·S15 후속: 탈퇴한 사용자에게는 위임하지 못한다 (멤버가 아닐 때와 같은 400, 남의 스터디는 권한 확인이 먼저라 404)")
	void cannotDelegateToDeletedUser() {
		StudyDayRows rows = new StudyDayRows(jdbc);
		TestApi api = new TestApi(mvc, jdbc);
		long owner = rows.newUser("delegate-deleted-owner");
		long target = rows.newUser("delegate-deleted-target");
		long stranger = rows.newUser("delegate-deleted-stranger");
		long studyId = TestApi.json(api.postJson(owner, "/api/studies", "{\"name\": \"위임 탈퇴\", \"mode\": \"GROUP\"}"))
			.get("id")
			.asLong();
		String token = TestApi.json(api.postJson(owner, "/api/studies/{id}/invitations", "{}", studyId))
			.get("token")
			.asString();
		assertThat(api.postJson(target, "/api/invitations/{token}/accept", "{}", token)).hasStatus(HttpStatus.OK);
		// 위임 요청이 읽는 시점에는 아직 멤버인 채 사용자 행만 탈퇴로 바뀐 상태 (삭제 커밋 직후 멤버십을 읽기 전과 같은 결과)
		jdbc.sql("update studybot.users set github_id = null, github_login = '탈퇴한 사용자', deleted_at = :now where id = :id")
			.param("now", java.sql.Timestamp.from(clock.instant()))
			.param("id", target)
			.update();

		assertThat(api.patchJson(stranger, "/api/studies/{id}", "{\"ownerUserId\": " + target + "}", studyId))
			.as("남의 스터디는 권한 확인이 먼저 (T19)")
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.patchJson(owner, "/api/studies/{id}", "{\"ownerUserId\": " + target + "}", studyId))
			.hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(jdbc.sql("select owner_id from studybot.studies where id = :id")
			.param("id", studyId)
			.query(Long.class)
			.single()).isEqualTo(owner);
	}

	/** 위임이 스터디 행을 기다리는 동안 {@code deleted}의 계정 삭제를 보내고, 둘이 모두 기다리면 스터디 행을 풀어 준다. */
	private Overlap delegateWhileDeleting(TestApi api, long studyId, long owner, long target, long deleted) throws Exception {
		TransactionTemplate blocker = new TransactionTemplate(transactionManager);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(3);
		MvcTestResult delegation;
		MvcTestResult deletion;
		try {
			Future<?> studyLock = executor.submit(() -> blocker.executeWithoutResult(status -> {
				jdbc.sql("select id from studybot.studies where id = :id for update")
					.param("id", studyId)
					.query(Long.class)
					.single();
				locked.countDown();
				awaitQuietly(release);
			}));
			assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
			long waitingBefore = waitingOnLock();
			Future<MvcTestResult> delegating = executor
				.submit(() -> api.patchJson(owner, "/api/studies/{id}", "{\"ownerUserId\": " + target + "}", studyId));
			await().atMost(Duration.ofSeconds(10)).until(() -> waitingOnLock() > waitingBefore);
			Future<MvcTestResult> deleting = executor.submit(() -> api.delete(deleted, "/api/me"));
			await().atMost(Duration.ofSeconds(10)).until(() -> waitingOnLock() > waitingBefore + 1);
			release.countDown();
			studyLock.get(20, TimeUnit.SECONDS);
			delegation = delegating.get(20, TimeUnit.SECONDS);
			deletion = deleting.get(20, TimeUnit.SECONDS);
		}
		finally {
			release.countDown();
			executor.shutdownNow();
		}
		return new Overlap(delegation, deletion);
	}

	private record Overlap(MvcTestResult delegation, MvcTestResult deletion) {
	}

	/** 행 잠금을 기다리는 연결 수. */
	private long waitingOnLock() {
		return jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and wait_event_type = 'Lock'
				""").query(Long.class).single();
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			if (!latch.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("잠금을 풀라는 신호가 오지 않았다");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}
