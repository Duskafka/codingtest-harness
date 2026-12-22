package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 같은 {@code Idempotency-Key}의 납부를 동시에 보내도 줄은 하나다 (S20 수용 기준, 5.11, R10). */
@IntegrationTest
class LedgerConcurrencyIntegrationTest {

	private static final int REQUESTS = 4;

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@RepeatedTest(3)
	@DisplayName("S20: 같은 키로 동시에 기록하면 하나만 201이고 나머지는 200으로 같은 줄을 돌려준다. 원장 줄은 하나다")
	void sameKeyAtTheSameTimeRecordsOnce() throws Exception {
		clock.setInstant(seoul(LocalDate.of(2026, 11, 20), 12, 0));
		LedgerRows ledger = new LedgerRows(jdbc);
		LedgerStudy study = ledger.study("s20-race", "FINE", 1000);
		String key = UUID.randomUUID().toString();
		String body = "{\"userId\": " + study.memberId() + ", \"seasonId\": " + study.seasonId()
				+ ", \"entryType\": \"PAYMENT\", \"amount\": 5000}";
		CyclicBarrier start = new CyclicBarrier(REQUESTS);
		ExecutorService executor = Executors.newFixedThreadPool(REQUESTS);
		List<MvcTestResult> results = new ArrayList<>();
		try {
			List<Future<MvcTestResult>> futures = new ArrayList<>();
			for (int i = 0; i < REQUESTS; i++) {
				TestApi api = new TestApi(mvc, jdbc);
				// CSRF 토큰을 미리 받아 두어, 동시에 시작하는 것이 기록 요청이 되게 한다.
				api.postJson(study.ownerId(), "/api/studies/{id}/ledger/entries", "{}", study.studyId());
				futures.add(executor.submit(() -> {
					start.await(10, TimeUnit.SECONDS);
					return api.postJsonWithHeader(study.ownerId(), "Idempotency-Key", key,
							"/api/studies/{id}/ledger/entries", body, study.studyId());
				}));
			}
			for (Future<MvcTestResult> future : futures) {
				results.add(future.get(20, TimeUnit.SECONDS));
			}
		}
		finally {
			executor.shutdownNow();
		}

		assertThat(results).extracting(result -> result.getResponse().getStatus())
			.containsExactlyInAnyOrder(HttpStatus.CREATED.value(), HttpStatus.OK.value(), HttpStatus.OK.value(),
					HttpStatus.OK.value());
		assertThat(ledger.entries(study.studyId())).hasSize(1);
		long entryId = ledger.entries(study.studyId()).getFirst().id();
		assertThat(results).allSatisfy(result -> assertThat(TestApi.json(result).get("id").asLong()).isEqualTo(entryId));
	}

}
