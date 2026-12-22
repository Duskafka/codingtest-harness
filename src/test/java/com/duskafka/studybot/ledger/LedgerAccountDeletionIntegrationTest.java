package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** T30의 원장 부분: 계정을 삭제해도 원장은 익명으로 남는다 (S20 수용 기준, 5.16 '남기는 것', R14, 9.8). */
@IntegrationTest
class LedgerAccountDeletionIntegrationTest {

	private static final Instant NOW = seoul(LocalDate.of(2026, 11, 20), 12, 0);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch batch;

	@Test
	@DisplayName("T30: 계정을 삭제해도 그 사용자의 원장 줄은 그대로 남고 이름만 익명이 되며, 다른 멤버의 줄과 잔액은 그대로다")
	void t30LedgerSurvivesAccountDeletion() {
		clock.setInstant(NOW);
		LedgerRows ledger = new LedgerRows(jdbc);
		TestApi api = new TestApi(mvc, jdbc);
		LedgerStudy study = ledger.study("s20-t30", "FINE", 1000);
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", LocalDate.of(2026, 11, 18))
			.param("id", study.studyId())
			.update();
		batch.judgeStudy(study.studyId());
		for (long userId : List.of(study.ownerId(), study.memberId())) {
			MvcTestResult paid = api.postJsonWithHeader(study.ownerId(), "Idempotency-Key", UUID.randomUUID().toString(),
					"/api/studies/{id}/ledger/entries", "{\"userId\": " + userId + ", \"seasonId\": " + study.seasonId()
							+ ", \"entryType\": \"PAYMENT\", \"amount\": 400}",
					study.studyId());
			assertThat(paid).hasStatus(HttpStatus.CREATED);
		}
		List<Entry> before = ledger.entries(study.studyId());
		assertThat(before).hasSize(4);
		JsonNode ownerBefore = balance(api, study, study.ownerId());

		assertThat(api.delete(study.memberId(), "/api/me")).hasStatus(HttpStatus.OK);

		assertThat(ledger.entries(study.studyId())).as("원장 줄은 하나도 바뀌지 않는다").isEqualTo(before);
		assertThat(balance(api, study, study.ownerId())).as("다른 멤버의 잔액").isEqualTo(ownerBefore);
		JsonNode deleted = balance(api, study, study.memberId());
		assertThat(deleted.get("login").asString()).isEqualTo("탈퇴한 사용자");
		assertThat(deleted.get("avatarUrl").isNull()).isTrue();
		assertThat(deleted.get("active").asBoolean()).isFalse();
		assertThat(deleted.get("amountOwed").asLong()).isEqualTo(600);
	}

	private static JsonNode balance(TestApi api, LedgerStudy study, long userId) {
		MvcTestResult result = api.get(study.ownerId(), "/api/studies/{id}/ledger", study.studyId());
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result)
			.get("balances")
			.valueStream()
			.filter(row -> row.get("userId").asLong() == userId)
			.findFirst()
			.orElseThrow();
	}

}
