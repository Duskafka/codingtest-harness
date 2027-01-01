package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.RateLimitedRequests;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 원장 API (S20 만들 것 4~6, api.md 4.4): 방장의 납부·보증금·환급 기록과 원장 조회.
 *
 * <p>기본 스터디: 서울, 1기 11-01~11-28, 방장과 멤버 한 명. 지금은 11-20 정오다.
 */
@IntegrationTest
class LedgerApiIntegrationTest {

	private static final LocalDate NOV_18 = LocalDate.of(2026, 11, 18);

	private static final LocalDate NOV_29 = LocalDate.of(2026, 11, 29);

	private static final Instant NOW = seoul(LocalDate.of(2026, 11, 20), 12, 0);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch batch;

	private StudyDayRows rows;

	private LedgerRows ledger;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		ledger = new LedgerRows(jdbc);
		api = new TestApi(mvc, jdbc);
		clock.setInstant(NOW);
	}

	// --- 기록 ---

	@Test
	@DisplayName("S20: 방장이 납부를 기록하면 201과 그 줄이고, 원장에 방장·시각·키와 함께 남는다")
	void ownerRecordsPayment() {
		LedgerStudy study = ledger.study("s20-pay", "FINE", 1000);
		String key = newKey();

		MvcTestResult result = record(study.ownerId(), study.studyId(), key,
				body(study.memberId(), study.seasonId(), "PAYMENT", "5000", "11월 회비"));

		assertThat(result).hasStatus(HttpStatus.CREATED);
		assertThat(ledger.entries(study.studyId())).singleElement().satisfies(entry -> {
			assertThat(entry.userId()).isEqualTo(study.memberId());
			assertThat(entry.seasonId()).isEqualTo(study.seasonId());
			assertThat(entry.type()).isEqualTo("PAYMENT");
			assertThat(entry.amount()).isEqualTo(5000);
			assertThat(entry.memo()).isEqualTo("11월 회비");
			assertThat(entry.createdBy()).isEqualTo(study.ownerId());
			assertThat(entry.createdAt()).isEqualTo(NOW);
			assertThat(entry.memberDayId()).isNull();
			assertThat(entry.key()).isEqualTo(key);
		});
		JsonNode body = TestApi.json(result);
		assertThat(body.get("id").asLong()).isEqualTo(ledger.entries(study.studyId()).getFirst().id());
		assertThat(body.get("userId").asLong()).isEqualTo(study.memberId());
		assertThat(body.get("seasonId").asLong()).isEqualTo(study.seasonId());
		assertThat(body.get("seasonSeq").asInt()).isEqualTo(1);
		assertThat(body.get("entryType").asString()).isEqualTo("PAYMENT");
		assertThat(body.get("amount").asInt()).isEqualTo(5000);
		assertThat(body.get("studyDay").isNull()).isTrue();
		assertThat(body.get("recordedBy").asString()).startsWith("s20-pay-owner");
		assertThat(Instant.parse(body.get("createdAt").asString())).isEqualTo(NOW);
	}

	@Test
	@DisplayName("S20: 같은 Idempotency-Key로 다시 보내면 200과 처음 줄이고, 줄은 하나다")
	void sameKeyRecordsOnce() {
		LedgerStudy study = ledger.study("s20-idem", "FINE", 1000);
		String key = newKey();
		String body = body(study.memberId(), study.seasonId(), "PAYMENT", "5000", null);
		MvcTestResult first = record(study.ownerId(), study.studyId(), key, body);
		assertThat(first).hasStatus(HttpStatus.CREATED);
		clock.setInstant(NOW.plusSeconds(60));

		MvcTestResult second = record(study.ownerId(), study.studyId(), key, body);
		MvcTestResult upperCase = record(study.ownerId(), study.studyId(), key.toUpperCase(java.util.Locale.ROOT), body);

		assertThat(second).hasStatus(HttpStatus.OK);
		assertThat(TestApi.json(second)).isEqualTo(TestApi.json(first));
		assertThat(upperCase).as("UUID는 대소문자를 가리지 않는다").hasStatus(HttpStatus.OK);
		assertThat(ledger.entries(study.studyId())).hasSize(1);
	}

	@Test
	@DisplayName("S20: 같은 키로 다른 내용을 보내면 409(IDEMPOTENCY_KEY_REUSED)이고 줄이 늘지 않는다")
	void sameKeyWithDifferentContentIsRejected() {
		LedgerStudy study = ledger.study("s20-idem-diff", "FINE", 1000);
		String key = newKey();
		assertThat(record(study.ownerId(), study.studyId(), key,
				body(study.memberId(), study.seasonId(), "PAYMENT", "5000", null))).hasStatus(HttpStatus.CREATED);

		assertConflict(record(study.ownerId(), study.studyId(), key,
				body(study.memberId(), study.seasonId(), "PAYMENT", "6000", null)), "IDEMPOTENCY_KEY_REUSED");
		assertConflict(record(study.ownerId(), study.studyId(), key,
				body(study.ownerId(), study.seasonId(), "PAYMENT", "5000", null)), "IDEMPOTENCY_KEY_REUSED");
		assertConflict(record(study.ownerId(), study.studyId(), key,
				body(study.memberId(), study.seasonId(), "PAYMENT", "5000", "메모")), "IDEMPOTENCY_KEY_REUSED");

		assertThat(ledger.entries(study.studyId())).hasSize(1);
	}

	@Test
	@DisplayName("T19: 다른 스터디에서 이미 쓴 키면 409이고 그 줄의 내용을 드러내지 않는다")
	void keyUsedInAnotherStudyIsRejectedWithoutLeaking() {
		LedgerStudy other = ledger.study("s20-idem-other", "FINE", 1000);
		LedgerStudy mine = ledger.study("s20-idem-mine", "FINE", 1000);
		String key = newKey();
		assertThat(record(other.ownerId(), other.studyId(), key,
				body(other.memberId(), other.seasonId(), "PAYMENT", "7777", "비밀 메모"))).hasStatus(HttpStatus.CREATED);

		MvcTestResult result = record(mine.ownerId(), mine.studyId(), key,
				body(mine.memberId(), mine.seasonId(), "PAYMENT", "7777", "비밀 메모"));

		assertConflict(result, "IDEMPOTENCY_KEY_REUSED");
		assertThat(result).bodyText().doesNotContain("7777", "비밀 메모", "s20-idem-other");
		assertThat(ledger.entries(mine.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S20: Idempotency-Key가 없거나 UUID가 아니면 400이다")
	void keyMustBeUuid() {
		LedgerStudy study = ledger.study("s20-key", "FINE", 1000);
		String body = body(study.memberId(), study.seasonId(), "PAYMENT", "5000", null);

		assertThat(api.postJson(study.ownerId(), "/api/studies/{id}/ledger/entries", body, study.studyId()))
			.hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(record(study.ownerId(), study.studyId(), "not-a-uuid", body)).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(record(study.ownerId(), study.studyId(), "JUDGE:1", body)).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(record(study.ownerId(), study.studyId(), "1-1-1-1-1", body)).as("줄여 쓴 UUID")
			.hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(ledger.entries(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S20: 방장이 아닌 멤버의 기록은 403, 멤버가 아니거나 나간 사람이면 404, 로그인하지 않으면 401이다")
	void onlyTheOwnerCanRecord() {
		LedgerStudy study = ledger.study("s20-auth", "FINE", 1000);
		long outsider = rows.newUser("s20-auth-outsider");
		String body = body(study.memberId(), study.seasonId(), "PAYMENT", "5000", null);

		assertThat(record(study.memberId(), study.studyId(), newKey(), body)).hasStatus(HttpStatus.FORBIDDEN);
		assertThat(record(outsider, study.studyId(), newKey(), body)).hasStatus(HttpStatus.NOT_FOUND);
		rows.leave(study.membershipId(), NOW.minusSeconds(60));
		assertThat(record(study.memberId(), study.studyId(), newKey(), body)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.postJsonAnonymous("/api/studies/{id}/ledger/entries", body, study.studyId()))
			.hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(ledger.entries(study.studyId())).isEmpty();
	}

	@ParameterizedTest(name = "금액 {0}")
	@ValueSource(strings = { "1000.5", "1000.0", "1e3", "\"1000\"", "\"\"", "true", "null", "0", "10000001", "-10000001",
			"99999999999" })
	@DisplayName("S20: 금액이 정수가 아니거나 0이거나 한도를 넘으면 400이고 아무것도 남지 않는다")
	void invalidAmountsAreRejected(String amount) {
		LedgerStudy study = ledger.study("s20-amount", "FINE", 1000);

		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", amount, "메모"))).hasStatus(HttpStatus.BAD_REQUEST);

		assertThat(ledger.entries(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S20: 음수는 정정으로 받고 메모가 있어야 한다. 잘못 적은 납부 10,000원은 -10,000원으로 바로잡는다")
	void negativeAmountIsACorrectionAndNeedsAMemo() {
		LedgerStudy study = ledger.study("s20-negative", "FINE", 1000);
		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "10000", null))).hasStatus(HttpStatus.CREATED);

		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "-10000", null))).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "-10000", "  "))).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "-10000", "잘못 적음"))).hasStatus(HttpStatus.CREATED);

		assertThat(ledger.entries(study.studyId())).extracting(Entry::type, Entry::amount)
			.containsExactly(tuple("PAYMENT", 10000), tuple("PAYMENT", -10000));
		assertThat(balance(ledgerOf(study.ownerId(), study.studyId()), study.memberId()).get("amountOwed").asLong())
			.isZero();
	}

	@Test
	@DisplayName("S20: 메모는 200자까지이고, 저장할 수 없는 글자(NUL)는 400이다")
	void memoIsLimited() {
		LedgerStudy study = ledger.study("s20-memo", "FINE", 1000);

		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "1", "가".repeat(200)))).hasStatus(HttpStatus.CREATED);
		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "1", "가".repeat(201))))
			.hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "1", "a\\u0000b"))).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(ledger.entries(study.studyId())).hasSize(1);
	}

	@Test
	@DisplayName("S20: 기수의 벌금 방식에 맞는 종류만 받는다. 나머지는 409(PENALTY_TYPE_MISMATCH)다")
	void onlyKindsOfTheSeasonsPenaltyTypeAreAccepted() {
		LedgerStudy fine = ledger.study("s20-kind-fine", "FINE", 1000);
		LedgerStudy deposit = ledger.study("s20-kind-deposit", "DEPOSIT_REFUND", 1000);
		LedgerStudy none = ledger.study("s20-kind-none", "NONE", 1000);

		assertThat(recordKind(fine, "PAYMENT")).hasStatus(HttpStatus.CREATED);
		assertConflict(recordKind(fine, "DEPOSIT"), "PENALTY_TYPE_MISMATCH");
		assertConflict(recordKind(fine, "REFUND"), "PENALTY_TYPE_MISMATCH");
		assertThat(recordKind(deposit, "DEPOSIT")).hasStatus(HttpStatus.CREATED);
		assertThat(recordKind(deposit, "REFUND")).hasStatus(HttpStatus.CREATED);
		assertConflict(recordKind(deposit, "PAYMENT"), "PENALTY_TYPE_MISMATCH");
		for (String kind : List.of("PAYMENT", "DEPOSIT", "REFUND")) {
			assertConflict(recordKind(none, kind), "PENALTY_TYPE_MISMATCH");
		}

		assertThat(ledger.entries(fine.studyId())).hasSize(1);
		assertThat(ledger.entries(deposit.studyId())).hasSize(2);
		assertThat(ledger.entries(none.studyId())).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "CHARGE", "REVERSAL", "payment", "" })
	@DisplayName("S20: 방장은 벌금(CHARGE)·정정(REVERSAL)을 직접 기록할 수 없다 (400)")
	void ownerCannotRecordServiceEntries(String kind) {
		LedgerStudy study = ledger.study("s20-kind-service", "FINE", 1000);

		assertThat(recordKind(study, kind)).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(ledger.entries(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S20: 아직 시작하지 않은 기수에는 기록할 수 없고(409 SEASON_NOT_STARTED), 끝난 기수에는 기록할 수 있다")
	void onlyStartedSeasonsAreAccepted() {
		LedgerStudy study = ledger.study("s20-season", "FINE", 1000);
		long next = rows.addSeason(study.studyId(), 2, NOV_29, NOV_29.plusDays(27));

		assertConflict(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), next, "PAYMENT", "1000", null)), "SEASON_NOT_STARTED");
		clock.setInstant(seoul(NOV_29, 0, 0));
		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), next, "PAYMENT", "1000", null))).hasStatus(HttpStatus.CREATED);
		jdbc.sql("update studybot.seasons set status = 'CLOSED', settling_started_at = :at where id = :id")
			.param("at", java.sql.Timestamp.from(NOW))
			.param("id", study.seasonId())
			.update();
		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "2000", null))).as("늦은 납부")
			.hasStatus(HttpStatus.CREATED);
	}

	@Test
	@DisplayName("S20: 나간 멤버의 기록은 받고, 이 스터디의 멤버였던 적이 없는 사람이면 404다")
	void formerMembersCanStillBeSettled() {
		LedgerStudy study = ledger.study("s20-former", "FINE", 1000);
		long outsider = rows.newUser("s20-former-outsider");
		rows.leave(study.membershipId(), NOW.minusSeconds(60));

		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "1000", null))).hasStatus(HttpStatus.CREATED);
		assertThat(record(study.ownerId(), study.studyId(), newKey(),
				body(outsider, study.seasonId(), "PAYMENT", "1000", null))).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(ledger.entries(study.studyId())).hasSize(1);
	}

	// --- 다른 스터디 ---

	@Test
	@DisplayName("T19: 다른 스터디의 원장 조회·기록은 404이고, 남의 기수·멤버를 내 스터디에 붙여도 404다")
	void t19OtherStudiesAreHidden() {
		LedgerStudy mine = ledger.study("s20-t19-mine", "FINE", 1000);
		LedgerStudy other = ledger.study("s20-t19-other", "FINE", 1000);
		String otherBody = body(other.memberId(), other.seasonId(), "PAYMENT", "1000", null);

		assertThat(api.get(mine.ownerId(), "/api/studies/{id}/ledger", other.studyId())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.get(mine.ownerId(), "/api/studies/{id}/ledger", 999_999_999L)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(record(mine.ownerId(), other.studyId(), newKey(), otherBody)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(record(mine.ownerId(), mine.studyId(), newKey(),
				body(mine.memberId(), other.seasonId(), "PAYMENT", "1000", null))).as("남의 기수")
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(record(mine.ownerId(), mine.studyId(), newKey(),
				body(other.memberId(), mine.seasonId(), "PAYMENT", "1000", null))).as("남의 멤버")
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(api.getWithParams(mine.ownerId(), "/api/studies/" + mine.studyId() + "/ledger", "userId",
				Long.toString(other.memberId())))
			.as("남의 멤버로 거르기")
			.hasStatus(HttpStatus.NOT_FOUND);
		assertThat(ledger.entries(mine.studyId())).isEmpty();
		assertThat(ledger.entries(other.studyId())).isEmpty();
	}

	@Test
	@DisplayName("T19: 두 스터디에 있는 사람의 원장을 보면 그 스터디의 줄과 잔액만 나온다")
	void t19SharedMemberSeesOnlyThisStudy() {
		LedgerStudy first = ledger.study("s20-shared-a", "FINE", 1000);
		LedgerStudy second = ledger.study("s20-shared-b", "FINE", 1000);
		rows.join(second.studyId(), first.memberId(), NOV_1);
		record(first.ownerId(), first.studyId(), newKey(),
				body(first.memberId(), first.seasonId(), "PAYMENT", "111", null));
		record(second.ownerId(), second.studyId(), newKey(),
				body(first.memberId(), second.seasonId(), "PAYMENT", "222", null));

		JsonNode body = ledgerOf(first.memberId(), first.studyId());

		assertThat(amounts(body)).containsExactly(111);
		assertThat(balance(body, first.memberId()).get("amountOwed").asLong()).isEqualTo(-111);
	}

	// --- 조회 ---

	@Test
	@DisplayName("S20·R12: 벌금 방식의 낼 돈 = CHARGE − REVERSAL − PAYMENT. 초과 납부(음수)도 그대로 보인다")
	void fineBalance() {
		LedgerStudy study = ledger.study("s20-balance-fine", "FINE", 1000);
		judgeOneDay(study);

		JsonNode charged = balance(ledgerOf(study.memberId(), study.studyId()), study.memberId());
		assertThat(charged.get("amountOwed").asLong()).isEqualTo(1000);
		assertThat(charged.get("amountRefundable").isNull()).as("보증금 기수가 없다").isTrue();

		record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "3000", null));

		JsonNode overpaid = balance(ledgerOf(study.memberId(), study.studyId()), study.memberId());
		assertThat(overpaid.get("amountOwed").asLong()).isEqualTo(-2000);
		JsonNode season = overpaid.get("seasons").get(0);
		assertThat(season.get("seasonId").asLong()).isEqualTo(study.seasonId());
		assertThat(season.get("charged").asLong()).isEqualTo(1000);
		assertThat(season.get("reversed").asLong()).isZero();
		assertThat(season.get("paid").asLong()).isEqualTo(3000);
		assertThat(season.get("balance").asLong()).isEqualTo(-2000);
	}

	@Test
	@DisplayName("S20·R12: 보증금 방식의 돌려받을 돈 = DEPOSIT − (CHARGE − REVERSAL) − REFUND")
	void depositBalance() {
		LedgerStudy study = ledger.study("s20-balance-deposit", "DEPOSIT_REFUND", 1000);
		judgeOneDay(study);
		record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "DEPOSIT", "20000", null));
		record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "REFUND", "4000", null));

		JsonNode balance = balance(ledgerOf(study.memberId(), study.studyId()), study.memberId());

		assertThat(balance.get("amountRefundable").asLong()).isEqualTo(15000);
		assertThat(balance.get("amountOwed").isNull()).as("벌금 기수가 없다").isTrue();
		JsonNode season = balance.get("seasons").get(0);
		assertThat(season.get("deposited").asLong()).isEqualTo(20000);
		assertThat(season.get("refunded").asLong()).isEqualTo(4000);
		assertThat(season.get("balance").asLong()).isEqualTo(15000);
	}

	@Test
	@DisplayName("S20: 기수마다 그 기수의 벌금 방식으로 계산하고 낼 돈과 돌려받을 돈을 따로 합한다 (사람이 정함 2026-12-21)")
	void balancesArePerSeason() {
		LedgerStudy study = ledger.study("s20-balance-seasons", "FINE", 1000);
		long depositRule = rows.addRule(study.studyId(), NOV_29, 1, LocalTime.MIDNIGHT, 30, "");
		ledger.setRulePenalty(depositRule, "DEPOSIT_REFUND", 500);
		long second = rows.addSeason(study.studyId(), 2, NOV_29, NOV_29.plusDays(27));
		clock.setInstant(seoul(NOV_29, 12, 0));
		record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), "PAYMENT", "700", null));
		record(study.ownerId(), study.studyId(), newKey(), body(study.memberId(), second, "DEPOSIT", "9000", null));

		JsonNode body = ledgerOf(study.memberId(), study.studyId());

		assertThat(body.get("currentSeasonId").asLong()).isEqualTo(second);
		assertThat(body.get("seasons").valueStream().map(season -> season.get("penaltyType").asString()))
			.containsExactly("FINE", "DEPOSIT_REFUND");
		JsonNode balance = balance(body, study.memberId());
		assertThat(balance.get("amountOwed").asLong()).isEqualTo(-700);
		assertThat(balance.get("amountRefundable").asLong()).isEqualTo(9000);
	}

	@Test
	@DisplayName("S20: 모든 멤버가 모두의 잔액·줄·메모를 보고, 벌금 줄에는 그 스터디 일이 보인다")
	void everyMemberSeesEverything() {
		LedgerStudy study = ledger.study("s20-view", "FINE", 1000);
		judgeOneDay(study);
		record(study.ownerId(), study.studyId(), newKey(),
				body(study.ownerId(), study.seasonId(), "PAYMENT", "1000", "방장 납부"));

		JsonNode body = ledgerOf(study.memberId(), study.studyId());

		assertThat(body.get("studyId").asLong()).isEqualTo(study.studyId());
		assertThat(body.get("balances").valueStream().map(row -> row.get("userId").asLong()))
			.containsExactly(study.ownerId(), study.memberId());
		assertThat(body.get("balances").valueStream().map(row -> row.get("active").asBoolean())).containsOnly(true);
		JsonNode latest = body.get("entries").get("content").get(0);
		assertThat(latest.get("entryType").asString()).as("최근 줄부터").isEqualTo("PAYMENT");
		assertThat(latest.get("memo").asString()).isEqualTo("방장 납부");
		JsonNode charge = body.get("entries").get("content").get(1);
		assertThat(charge.get("entryType").asString()).isEqualTo("CHARGE");
		assertThat(charge.get("studyDay").asString()).isEqualTo("2026-11-19");
		assertThat(charge.get("recordedBy").isNull()).as("서비스가 남긴 줄").isTrue();
	}

	@Test
	@DisplayName("S20: userId로 거르면 그 사람의 줄과 잔액만 나온다")
	void filtersByUser() {
		LedgerStudy study = ledger.study("s20-filter", "FINE", 1000);
		judgeOneDay(study);

		MvcTestResult result = api.getWithParams(study.memberId(), "/api/studies/" + study.studyId() + "/ledger", "userId",
				Long.toString(study.ownerId()));

		assertThat(result).hasStatus(HttpStatus.OK);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("entries").get("content").valueStream().map(row -> row.get("userId").asLong()))
			.containsExactly(study.ownerId());
		assertThat(body.get("balances").valueStream().map(row -> row.get("userId").asLong()))
			.containsExactly(study.ownerId());
	}

	@Test
	@DisplayName("S20 후속: 나갔고 원장 줄이 없는 사람도 userId로 거르면 멤버가 볼 수 있다. 목록(formerMembers)은 방장에게만 준다")
	void membersCanFilterByAFormerMemberWithoutEntries() {
		LedgerStudy study = ledger.study("s20-filter-left", "FINE", 1000);
		long silent = rows.newUser("s20-filter-left-silent");
		rows.leave(rows.join(study.studyId(), silent, NOV_29), NOW.minusSeconds(60));

		JsonNode body = TestApi.json(api.getWithParams(study.memberId(), "/api/studies/" + study.studyId() + "/ledger",
				"userId", Long.toString(silent)));

		assertThat(body.get("balances").valueStream().map(row -> row.get("userId").asLong())).containsExactly(silent);
		assertThat(balance(body, silent).get("active").asBoolean()).isFalse();
		assertThat(body.get("entries").get("content").isEmpty()).isTrue();
		assertThat(body.get("formerMembers").isEmpty()).isTrue();
	}

	@Test
	@DisplayName("S20: 원장 줄은 최근 것부터 페이지로 나눈다 (기본 20개, 최대 50개). 잔액은 어느 페이지에서나 전체 줄의 합이다")
	void entriesArePaged() {
		LedgerStudy study = ledger.study("s20-page", "FINE", 1000);
		List<Integer> recorded = new ArrayList<>();
		for (int amount = 1; amount <= 21; amount++) {
			assertThat(record(study.ownerId(), study.studyId(), newKey(),
					body(study.memberId(), study.seasonId(), "PAYMENT", Integer.toString(amount), null)))
				.hasStatus(HttpStatus.CREATED);
			recorded.addFirst(amount);
			// 기록은 1분에 20번까지라(S25 후속) 한 번이 돌아올 만큼 시간을 보낸다
			clock.advance(Duration.ofSeconds(RateLimitedRequests.SECONDS_PER_REQUEST));
		}
		String uri = "/api/studies/" + study.studyId() + "/ledger";

		JsonNode first = ledgerOf(study.memberId(), study.studyId());
		JsonNode second = TestApi.json(api.getWithParams(study.memberId(), uri, "page", "1"));

		assertThat(amounts(first)).isEqualTo(recorded.subList(0, 20));
		assertThat(amounts(second)).isEqualTo(recorded.subList(20, 21));
		assertThat(first.get("entries").get("page").get("totalElements").asInt()).isEqualTo(21);
		assertThat(balance(first, study.memberId()).get("amountOwed").asLong()).isEqualTo(-231);
		assertThat(balance(second, study.memberId()).get("amountOwed").asLong()).isEqualTo(-231);
		assertThat(api.getWithParams(study.memberId(), uri, "size", "51")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(api.getWithParams(study.memberId(), uri, "page", "-1")).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	@DisplayName("R14: 나간 멤버는 원장 줄이 있으면 잔액에 남고(active 거짓), 줄이 없으면 나오지 않는다")
	void formerMembersWithEntriesStay() {
		LedgerStudy study = ledger.study("s20-left", "FINE", 1000);
		long silent = rows.newUser("s20-left-silent");
		long silentMembership = rows.join(study.studyId(), silent, NOV_29);
		judgeOneDay(study);
		rows.leave(study.membershipId(), NOW.minusSeconds(60));
		rows.leave(silentMembership, NOW.minusSeconds(60));

		JsonNode body = ledgerOf(study.ownerId(), study.studyId());

		assertThat(body.get("balances").valueStream().map(row -> row.get("userId").asLong()))
			.containsExactly(study.ownerId(), study.memberId());
		// 줄이 없는 나간 멤버는 방장이 뒤늦게 기록할 때만 고른다 (CodeRabbit PR #115). 다른 멤버에게는 주지 않는다.
		assertThat(body.get("formerMembers").valueStream().map(row -> row.get("userId").asLong())).containsExactly(silent);
		long newcomer = rows.newUser("s20-left-newcomer");
		rows.join(study.studyId(), newcomer, NOV_29);
		assertThat(ledgerOf(newcomer, study.studyId()).get("formerMembers").isEmpty()).isTrue();
		JsonNode left = balance(body, study.memberId());
		assertThat(left.get("active").asBoolean()).isFalse();
		assertThat(left.get("amountOwed").asLong()).isEqualTo(1000);
		assertThat(api.get(study.memberId(), "/api/studies/{id}/ledger", study.studyId())).as("나간 사람은 볼 수 없다")
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S20: 벌금 방식이 없는 스터디의 원장은 비어 있고 낼 돈·돌려받을 돈이 없다")
	void penaltyFreeStudyHasNoAmounts() {
		LedgerStudy study = ledger.study("s20-view-none", "NONE", 1000);

		JsonNode body = ledgerOf(study.memberId(), study.studyId());

		assertThat(body.get("entries").get("content").isEmpty()).isTrue();
		JsonNode balance = balance(body, study.memberId());
		assertThat(balance.get("amountOwed").isNull()).isTrue();
		assertThat(balance.get("amountRefundable").isNull()).isTrue();
	}

	// --- 1분에 20번 ---

	@Test
	@DisplayName("S25 후속: 납부·보증금·환급 기록은 1분에 20번까지다. 넘으면 429와 Retry-After이고 원장은 그대로다. 원장 조회는 막지 않는다")
	void recordingIsRateLimited() {
		LedgerStudy study = ledger.study("s25-rate", "FINE", 1000);
		String body = body(study.memberId(), study.seasonId(), "PAYMENT", "1000", null);
		RateLimitedRequests.useUp(() -> record(study.ownerId(), 999999999L, newKey(), body));

		RateLimitedRequests.assertRejected(record(study.ownerId(), study.studyId(), newKey(), body));
		assertThat(ledger.entries(study.studyId())).isEmpty();
		ledgerOf(study.ownerId(), study.studyId());
		clock.advance(Duration.ofSeconds(RateLimitedRequests.SECONDS_PER_REQUEST));
		assertThat(record(study.ownerId(), study.studyId(), newKey(), body)).as("시간이 지난 뒤").hasStatus(HttpStatus.CREATED);
	}

	// --- 도우미 ---

	/** 11-19를 실제 배치로 판정한다. 아무도 풀지 않아 방장과 멤버 모두 실패다. */
	private void judgeOneDay(LedgerStudy study) {
		jdbc.sql("update studybot.studies set last_judged_day = :day where id = :id")
			.param("day", NOV_18)
			.param("id", study.studyId())
			.update();
		batch.judgeStudy(study.studyId());
		assertThat(ledger.entries(study.studyId())).as("11-19의 CHARGE").hasSize(2);
	}

	private MvcTestResult recordKind(LedgerStudy study, String kind) {
		return record(study.ownerId(), study.studyId(), newKey(),
				body(study.memberId(), study.seasonId(), kind, "1000", null));
	}

	private MvcTestResult record(long userId, long studyId, String key, String body) {
		return api.postJsonWithHeader(userId, "Idempotency-Key", key, "/api/studies/{id}/ledger/entries", body, studyId);
	}

	private JsonNode ledgerOf(long viewerId, long studyId) {
		MvcTestResult result = api.get(viewerId, "/api/studies/{id}/ledger", studyId);
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result);
	}

	private static JsonNode balance(JsonNode body, long userId) {
		return body.get("balances")
			.valueStream()
			.filter(row -> row.get("userId").asLong() == userId)
			.findFirst()
			.orElseThrow();
	}

	private static List<Integer> amounts(JsonNode body) {
		return body.get("entries").get("content").valueStream().map(row -> row.get("amount").asInt()).toList();
	}

	private static void assertConflict(MvcTestResult result, String code) {
		assertThat(result).hasStatus(HttpStatus.CONFLICT);
		assertThat(TestApi.json(result).get("code").asString()).isEqualTo(code);
	}

	/** @param amount JSON 값 그대로 (정수가 아닌 값도 보낼 수 있게) */
	private static String body(long userId, long seasonId, String kind, String amount, @Nullable String memo) {
		return "{\"userId\": " + userId + ", \"seasonId\": " + seasonId + ", \"entryType\": \"" + kind + "\", \"amount\": "
				+ amount + (memo == null ? "" : ", \"memo\": \"" + memo + "\"") + "}";
	}

	private static String newKey() {
		return UUID.randomUUID().toString();
	}

}
