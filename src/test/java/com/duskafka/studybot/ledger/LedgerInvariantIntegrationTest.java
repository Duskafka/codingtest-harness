package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.AdminUsers;
import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.RateLimitedRequests;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.progress.SolveToAssign;
import com.duskafka.studybot.progress.StudyDayAssignment;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * '잔액 = 원장 합' 불변식 (S20 수용 기준, R12, architecture 6장 ③, testing.md 8.1 '원장 잔액').
 *
 * <p>판정(CHARGE), 늦게 처리한 풀이의 정정(REVERSAL), 방장의 기록(납부·보증금·환급, 음수 정정, 같은 키 다시 보내기), 백필을 씨앗 값으로 정한
 * 임의의 순서로 섞는다. 한 걸음마다 API의 잔액이 DB의 원장 줄을 이 테스트가 따로 더한 값과 같은지 본다.
 */
@IntegrationTest
class LedgerInvariantIntegrationTest {

	private static final int STEPS = 40;

	private static final int FINE_AMOUNT = 1300;

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch batch;

	@Autowired
	private StudyDayAssignment assignment;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private StudyDayRows rows;

	private LedgerRows ledger;

	private TestApi api;

	@ParameterizedTest(name = "{0}, 씨앗 {1}")
	@CsvSource({ "FINE, 20", "FINE, 21", "FINE, 22", "DEPOSIT_REFUND, 20", "DEPOSIT_REFUND, 21", "DEPOSIT_REFUND, 22" })
	@DisplayName("S20: 임의의 순서로 기록해도 R12 잔액이 원장 줄의 합과 같다")
	void balanceAlwaysEqualsTheSumOfEntries(String penaltyType, long seed) {
		rows = new StudyDayRows(jdbc);
		ledger = new LedgerRows(jdbc);
		api = new TestApi(mvc, jdbc);
		Random random = new Random(seed);
		LedgerStudy study = ledger.study("s20-invariant", penaltyType, FINE_AMOUNT);
		// 앞의 며칠은 P1처럼 원장 없이 판정해 둔다. 백필이 임의의 때에 옮긴다.
		ledger.setPenalty(study.studyId(), "NONE", FINE_AMOUNT);
		LocalDate judgedUntil = NOV_1.plusDays(4);
		judgeUntil(study, judgedUntil);
		ledger.setPenalty(study.studyId(), penaltyType, FINE_AMOUNT);

		for (int step = 0; step < STEPS; step++) {
			switch (random.nextInt(6)) {
				case 0 -> {
					if (judgedUntil.isBefore(StudyDayRows.NOV_28.minusDays(1))) {
						judgedUntil = judgedUntil.plusDays(1);
						judgeUntil(study, judgedUntil);
					}
				}
				case 1 -> solveLate(study, random, judgedUntil);
				case 2 -> assertThat(api.postJson(AdminUsers.adminUserId(jdbc), "/admin/ledger/backfill", "{}"))
					.hasStatus(HttpStatus.OK);
				default -> recordTwice(study, penaltyType, random);
			}
			assertBalancesMatch(study, penaltyType, step);
		}
		assertThat(api.postJson(AdminUsers.adminUserId(jdbc), "/admin/ledger/backfill", "{}")).hasStatus(HttpStatus.OK);
		assertBalancesMatch(study, penaltyType, STEPS);
		assertThat(ledger.entries(study.studyId())).as("종류가 골고루 섞였다")
			.extracting(Entry::type)
			.contains(penaltyType.equals("FINE") ? new String[] { "CHARGE", "REVERSAL", "PAYMENT" }
					: new String[] { "CHARGE", "REVERSAL", "DEPOSIT", "REFUND" });
		assertChargesMatchFailures(study);
	}

	/** 진행 지점부터 {@code day}까지 실제 배치로 판정한다. */
	private void judgeUntil(LedgerStudy study, LocalDate day) {
		clock.setInstant(seoul(day.plusDays(1), 0, 40));
		batch.judgeStudy(study.studyId());
	}

	/** 이미 판정한 날에 받은 풀이를 지금 처리한다. 그날이 실패였으면 성공으로 정정된다. */
	private void solveLate(LedgerStudy study, Random random, LocalDate judgedUntil) {
		int days = (int) (judgedUntil.toEpochDay() - NOV_1.toEpochDay()) + 1;
		Instant receivedAt = seoul(NOV_1.plusDays(random.nextInt(days)), 12, 0);
		long userId = random.nextBoolean() ? study.memberId() : study.ownerId();
		String problemNo = Integer.toString(1000 + random.nextInt(9000));
		long solveId = rows.solve(userId, "BOJ", problemNo, receivedAt);
		new TransactionTemplate(transactionManager).executeWithoutResult(
				status -> assignment.assign(new SolveToAssign(solveId, userId, "BOJ", problemNo, receivedAt)));
	}

	/** 방장의 기록 하나를 같은 키로 두 번 보낸다. */
	private void recordTwice(LedgerStudy study, String penaltyType, Random random) {
		String kind = penaltyType.equals("FINE") ? "PAYMENT" : random.nextBoolean() ? "DEPOSIT" : "REFUND";
		int amount = random.nextInt(1, 20_000) * (random.nextInt(4) == 0 ? -1 : 1);
		long userId = random.nextBoolean() ? study.memberId() : study.ownerId();
		String key = UUID.randomUUID().toString();
		String body = "{\"userId\": " + userId + ", \"seasonId\": " + study.seasonId() + ", \"entryType\": \"" + kind
				+ "\", \"amount\": " + amount + ", \"memo\": \"임의 기록\"}";
		assertThat(record(study, key, body)).hasStatus(HttpStatus.CREATED);
		assertThat(record(study, key, body)).hasStatus(HttpStatus.OK);
		// 기록은 1분에 20번까지라(S25 후속) 두 번이 돌아올 만큼 시간을 보낸다
		clock.advance(Duration.ofSeconds(2L * RateLimitedRequests.SECONDS_PER_REQUEST));
	}

	private MvcTestResult record(LedgerStudy study, String key, String body) {
		return api.postJsonWithHeader(study.ownerId(), "Idempotency-Key", key, "/api/studies/{id}/ledger/entries", body,
				study.studyId());
	}

	private void assertBalancesMatch(LedgerStudy study, String penaltyType, int step) {
		MvcTestResult result = api.get(study.memberId(), "/api/studies/{id}/ledger", study.studyId());
		assertThat(result).hasStatus(HttpStatus.OK);
		String field = penaltyType.equals("FINE") ? "amountOwed" : "amountRefundable";
		for (long userId : List.of(study.ownerId(), study.memberId())) {
			JsonNode row = TestApi.json(result)
				.get("balances")
				.valueStream()
				.filter(balance -> balance.get("userId").asLong() == userId)
				.findFirst()
				.orElseThrow();
			long expected = ledger.entries(study.studyId(), userId)
				.stream()
				.mapToLong(entry -> signed(penaltyType, entry))
				.sum();
			assertThat(row.get(field).asLong()).as("%d번째 걸음, 사용자 %d", step, userId).isEqualTo(expected);
		}
	}

	/** R12의 부호. 벌금 방식은 낼 돈, 보증금 방식은 돌려받을 돈으로 본다. */
	private static long signed(String penaltyType, Entry entry) {
		boolean fine = penaltyType.equals("FINE");
		return switch (entry.type()) {
			case "CHARGE" -> fine ? entry.amount() : -entry.amount();
			case "REVERSAL" -> fine ? -entry.amount() : entry.amount();
			case "PAYMENT", "REFUND" -> -entry.amount();
			case "DEPOSIT" -> entry.amount();
			default -> throw new IllegalArgumentException(entry.type());
		};
	}

	/** 백필까지 마치면 되돌리지 않은 CHARGE는 지금 실패인 날과 하나씩 짝이 맞는다. */
	private void assertChargesMatchFailures(LedgerStudy study) {
		List<Long> failures = jdbc
			.sql("select id from studybot.member_days where study_id = :id and result = 'FAIL' order by id")
			.param("id", study.studyId())
			.query(Long.class)
			.list();
		List<Entry> entries = ledger.entries(study.studyId());
		List<Long> reversed = memberDays(entries, "REVERSAL").toList();
		assertThat(memberDays(entries, "CHARGE").filter(id -> !reversed.contains(id)).sorted().collect(Collectors.toList()))
			.isEqualTo(failures);
	}

	private static Stream<Long> memberDays(List<Entry> entries, String type) {
		return entries.stream().filter(entry -> entry.type().equals(type)).map(Entry::memberDayId);
	}

}
