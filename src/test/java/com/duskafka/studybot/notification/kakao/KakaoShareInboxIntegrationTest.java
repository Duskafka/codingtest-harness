package com.duskafka.studybot.notification.kakao;

import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.common.inbox.InboxIntake;
import com.duskafka.studybot.common.inbox.InboxIntake.Receipt;
import com.duskafka.studybot.common.inbox.WebhookSource;
import com.duskafka.studybot.github.inbox.InboxOutcome;
import com.duskafka.studybot.github.inbox.InboxProcessor;
import com.duskafka.studybot.github.persistence.WebhookInboxStatus;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * S29: 수신함에 있는 카카오톡 공유 결과를 워커가 '공유한 날'로 남긴다 (만들 것 1·3, 결정 제안서 022 '처리', T2). 웹훅 주소는
 * KakaoShareWebhookIntegrationTest가 본다. 여기서는 확인을 마친 것을 {@link InboxIntake}로 바로 넣고, 워커 스케줄 대신
 * {@link InboxProcessor}를 직접 부른다.
 */
@IntegrationTest
class KakaoShareInboxIntegrationTest {

	private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private InboxIntake inbox;

	@Autowired
	private InboxProcessor processor;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private long studyId;

	@BeforeEach
	void setUp() {
		clock.setInstant(seoul(DAY, 21, 0));
		studyId = new StudyDayRows(jdbc).newStudy(SEOUL);
	}

	@Test
	@DisplayName("S29: 수신함에 남기는 것은 부르는 쪽 트랜잭션과 따로 커밋한다. 부르는 쪽이 롤백해도 받은 웹훅은 남는다")
	void receivedWebhooksSurviveTheCallersRollback() {
		long inboxId = Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
			status.setRollbackOnly();
			return store(studyId, DAY);
		}));

		assertThat(processor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED);
		assertThat(sharedDays()).containsExactly(DAY);
	}

	@Test
	@DisplayName("S29: 워커가 처리하면 그 스터디와 날이 공유한 날로 남고 수신함 행은 PROCESSED가 된다")
	void processingRecordsTheSharedDay() {
		long inboxId = store(studyId, DAY);
		assertThat(sharedDays()).isEmpty();

		assertThat(processor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED);

		assertThat(sharedDays()).containsExactly(DAY);
		assertThat(statusOf(inboxId)).isEqualTo("PROCESSED");
	}

	@Test
	@DisplayName("T2: 같은 스터디와 날의 공유 결과가 다른 전달 ID로 또 와도 공유한 날은 하루다. 다른 날은 따로 센다")
	void t2SameDayIsCountedOnce() {
		LocalDate nextDay = DAY.plusDays(1);
		List.of(store(studyId, DAY), store(studyId, DAY), store(studyId, nextDay))
			.forEach(inboxId -> assertThat(processor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED));

		assertThat(sharedDays()).containsExactly(DAY, nextDay);
	}

	@Test
	@DisplayName("T2: 같은 날의 공유 결과 여럿을 동시에 처리해도 모두 PROCESSED이고 공유한 날은 하루다")
	void t2ConcurrentResultsAreCountedOnce() throws Exception {
		int workers = 4;
		List<Long> inboxIds = LongStream.range(0, workers).mapToObj(i -> store(studyId, DAY)).toList();
		CyclicBarrier start = new CyclicBarrier(workers);

		List<InboxOutcome> outcomes;
		try (ExecutorService executor = Executors.newFixedThreadPool(workers)) {
			List<Future<InboxOutcome>> running = inboxIds.stream().map(inboxId -> executor.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				return processor.process(inboxId);
			})).toList();
			outcomes = running.stream().map(KakaoShareInboxIntegrationTest::resultOf).toList();
		}

		assertThat(outcomes).hasSize(workers).containsOnly(InboxOutcome.PROCESSED);
		assertThat(sharedDays()).containsExactly(DAY);
	}

	@Test
	@DisplayName("S29: 처리에 실패하면 GitHub 웹훅처럼 FAILED로 남고 30초 뒤 다시 시도한다. DEAD가 된 행은 관리자가 다시 처리할 수 있다")
	void failuresAreRetriedLikeGithubWebhooks() {
		// 있지 않은 스터디라 외래 키가 막는다
		long inboxId = store(Long.MAX_VALUE, DAY);

		assertThat(processor.process(inboxId)).isEqualTo(InboxOutcome.FAILED);
		assertThat(statusOf(inboxId)).isEqualTo("FAILED");
		assertThat(processor.process(inboxId)).as("다음 시도 시각 전").isEqualTo(InboxOutcome.SKIPPED);

		clock.advance(Duration.ofSeconds(30));
		replacePayload(inboxId, studyId);
		assertThat(processor.process(inboxId)).isEqualTo(InboxOutcome.PROCESSED);
		assertThat(sharedDays()).containsExactly(DAY);

		long deadId = store(studyId, DAY.plusDays(1));
		jdbc.sql("update studybot.webhook_inbox set status = 'DEAD', attempts = 6 where id = :id")
			.param("id", deadId)
			.update();
		assertThat(processor.reprocess(deadId).status()).isEqualTo(WebhookInboxStatus.PROCESSED);
		assertThat(sharedDays()).containsExactly(DAY, DAY.plusDays(1));
	}

	/** 확인을 마친 공유 결과 하나를 새 전달 ID로 수신함에 넣고 행 ID를 돌려준다. */
	private long store(long study, LocalDate day) {
		String delivery = "s29-" + UUID.randomUUID();
		assertThat(inbox.receive(WebhookSource.KAKAO, delivery, "kakao-share", payload(study, day)))
			.isEqualTo(Receipt.ACCEPTED);
		return jdbc.sql("select id from studybot.webhook_inbox where source = 'KAKAO' and delivery_id = :delivery")
			.param("delivery", delivery)
			.query(Long.class)
			.single();
	}

	private static String payload(long study, LocalDate day) {
		return "{\"studyId\":%d,\"studyDay\":\"%s\"}".formatted(study, day);
	}

	private void replacePayload(long inboxId, long study) {
		jdbc.sql("update studybot.webhook_inbox set payload = cast(:payload as jsonb) where id = :id")
			.param("payload", payload(study, DAY))
			.param("id", inboxId)
			.update();
	}

	private String statusOf(long inboxId) {
		return jdbc.sql("select status from studybot.webhook_inbox where id = :id")
			.param("id", inboxId)
			.query(String.class)
			.single();
	}

	private List<LocalDate> sharedDays() {
		return jdbc.sql("select study_day from studybot.kakao_share_days where study_id = :studyId order by study_day")
			.param("studyId", studyId)
			.query(LocalDate.class)
			.list();
	}

	private static InboxOutcome resultOf(Future<InboxOutcome> running) {
		try {
			return running.get(30, TimeUnit.SECONDS);
		}
		catch (Exception ex) {
			throw new AssertionError(ex);
		}
	}

}
