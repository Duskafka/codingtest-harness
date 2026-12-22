package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.SEOUL;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.ledger.SettlementRows.Row;
import com.duskafka.studybot.ledger.settlement.WeeklySettlementBatch;
import com.duskafka.studybot.notification.NotificationRows;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;

/**
 * 주간 정산 스냅샷 (S21 만들 것 1, 5.11, R12). 스터디 시간대의 월요일 09:00에 앞 주 월~일 스터디 일을 다룬다. 일요일 판정이 끝나지 않았으면
 * 끝난 뒤에 만든다 (사람이 정함 2026-12-22 S21 세션 "스터디 일 월~일, 판정 끝나면").
 *
 * <p>2026-11-01은 일요일이다. 기본 스터디는 서울, 기준 시각 00:00, 유예 30분, 1기 11-01~11-28, 벌금 1,000원이다. 11-02(월)~11-08(일)의
 * 주간 정산은 11-09(월) 09:00부터 만든다.
 */
@IntegrationTest
class WeeklySettlementIntegrationTest {

	private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);

	private static final LocalDate NOV_8 = LocalDate.of(2026, 11, 8);

	private static final LocalDate NOV_9 = LocalDate.of(2026, 11, 9);

	private static final LocalDate NOV_10 = LocalDate.of(2026, 11, 10);

	private static final LocalDate NOV_11 = LocalDate.of(2026, 11, 11);

	private static final LocalDate NOV_15 = LocalDate.of(2026, 11, 15);

	private static final LocalDate NOV_16 = LocalDate.of(2026, 11, 16);

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private DailyJudgmentBatch judgment;

	@Autowired
	private WeeklySettlementBatch batch;

	private StudyDayRows rows;

	private LedgerRows ledger;

	private SettlementRows settlements;

	private TestApi api;

	@BeforeEach
	void setUp() {
		rows = new StudyDayRows(jdbc);
		ledger = new LedgerRows(jdbc);
		settlements = new SettlementRows(jdbc);
		api = new TestApi(mvc, jdbc);
	}

	@Test
	@DisplayName("S21: 월요일 09:00이 되면 앞 주 월~일의 스냅샷을 만든다. 그 전에는 만들지 않는다")
	void madeFromMondayNine() {
		LedgerStudy study = judgedStudy("FINE", NOV_8);
		startSeasonOn(study, NOV_2);

		clock.setInstant(seoul(NOV_9, 9, 0).minusMillis(1));
		assertThat(batch.settleStudy(study.studyId())).isFalse();
		assertThat(settlements.ofStudy(study.studyId())).isEmpty();

		clock.setInstant(seoul(NOV_9, 9, 0));
		assertThat(batch.settleStudy(study.studyId())).isTrue();
		assertThat(settlements.ofStudy(study.studyId())).singleElement().satisfies(row -> {
			assertThat(row.periodType()).isEqualTo("WEEK");
			assertThat(row.periodStart()).isEqualTo(NOV_2);
			assertThat(row.periodEnd()).isEqualTo(NOV_8);
			assertThat(row.createdAt()).isEqualTo(seoul(NOV_9, 9, 0));
		});
	}

	@Test
	@DisplayName("S21: 1기가 일요일에 시작하면 하루뿐인 첫 주도 정산한다")
	void firstWeekWithOneDay() {
		LedgerStudy study = judgedStudy("FINE", NOV_1);
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_1, 1000);
		clock.setInstant(seoul(NOV_2, 9, 0));

		assertThat(batch.settleStudy(study.studyId())).isTrue();

		Row row = onlyRow(study);
		assertThat(row.periodStart()).isEqualTo(LocalDate.of(2026, 10, 26));
		assertThat(row.periodEnd()).isEqualTo(NOV_1);
		assertAmounts(row.member(study.memberId()), 1000L, null);
	}

	@Test
	@DisplayName("S21: 일요일 판정이 끝나지 않았으면 만들지 않고, 끝난 뒤에 일요일 벌금까지 담아 만든다")
	void waitsForSundayJudgment() {
		LedgerStudy study = judgedStudy("FINE", NOV_8.minusDays(1));
		clock.setInstant(seoul(NOV_9, 9, 0));

		assertThat(batch.settleStudy(study.studyId())).isFalse();
		assertThat(settlements.ofStudy(study.studyId())).isEmpty();

		judgment.judgeStudy(study.studyId());
		clock.setInstant(seoul(NOV_9, 11, 0));
		assertThat(batch.settleStudy(study.studyId())).isTrue();
		// 11/8 하루만 실제로 판정했고 둘 다 실패했다
		assertThat(onlyRow(study).member(study.memberId()).path("amountOwed").asLong()).isEqualTo(1000);
	}

	@Test
	@DisplayName("S21: 두 번 돌려도, 그 주에 다시 돌려도 스냅샷은 하나다")
	void runningTwiceMakesOne() {
		LedgerStudy study = judgedStudy("FINE", NOV_8);
		clock.setInstant(seoul(NOV_9, 9, 0));

		assertThat(batch.settleStudy(study.studyId())).isTrue();
		assertThat(batch.settleStudy(study.studyId())).isFalse();
		clock.setInstant(seoul(NOV_11, 12, 0));
		assertThat(batch.settleStudy(study.studyId())).isFalse();

		assertThat(settlements.ofStudy(study.studyId())).hasSize(1);
	}

	@Test
	@DisplayName("S21: 여러 실행이 겹쳐도 스냅샷과 알림은 하나이고 실패하는 실행이 없다")
	void overlappingRunsMakeOne() throws Exception {
		LedgerStudy study = judgedStudy("FINE", NOV_8);
		clock.setInstant(seoul(NOV_9, 9, 0));
		int runs = 6;
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Boolean>> results = new ArrayList<>();
		try (ExecutorService executor = Executors.newFixedThreadPool(runs)) {
			for (int i = 0; i < runs; i++) {
				results.add(executor.submit(() -> {
					start.await();
					return batch.settleStudy(study.studyId());
				}));
			}
			start.countDown();
			int made = 0;
			for (Future<Boolean> result : results) {
				made += result.get(30, TimeUnit.SECONDS) ? 1 : 0;
			}
			assertThat(made).isEqualTo(1);
		}
		assertThat(settlements.ofStudy(study.studyId())).hasSize(1);
		assertThat(new NotificationRows(jdbc).ofStudy(study.studyId(), "WEEKLY_SETTLEMENT")).hasSize(1);
	}

	/**
	 * 손으로 계산한 두 주 (S21 수용 기준, 백로그 '손 계산과 2주 연속 일치'). 1기(11-01~11-10)는 벌금 1,000원, 2기(11-11~)는 보증금
	 * 방식이고 실패 한 번에 2,000원이다.
	 *
	 * <pre>
	 * 첫 정산 (11-02~11-08, 11-09 09:00에 만듦, 11-01의 벌금도 처음이라 들어감)
	 *   멤버: 실패 11/2·4·6·8 = 4 × 1,000 = 4,000. 11/6 납부 1,500        → 낼 돈 2,500
	 *   방장: 실패 11/8 = 1,000                                            → 낼 돈 1,000
	 * 둘째 정산 (11-09~11-15, 11-16 09:00에 만듦)
	 *   멤버: 1기 실패 11/10 +1,000, 11/9 납부 2,500                        → 낼 돈 5,000 − 4,000 = 1,000
	 *         2기 보증금 10,000, 실패 11/12·14 = 4,000                      → 돌려받을 돈 6,000
	 *   방장: 11/10 납부 1,500                                              → 낼 돈 1,000 − 1,500 = −500 (더 냄)
	 *         2기 보증금 10,000, 실패 11/15 = 2,000, 11/13 환급 1,000       → 돌려받을 돈 7,000
	 * </pre>
	 */
	@Test
	@DisplayName("S21: 손으로 계산한 두 주의 값과 이어진 두 스냅샷이 같다 (판정 벌금·납부·보증금·환급 섞임, R12)")
	void matchesTwoWeeksCalculatedByHand() {
		long studyId = rows.newStudy(SEOUL);
		long fineRule = rows.addRule(studyId, NOV_1, 1, LocalTime.MIDNIGHT, 30, "");
		ledger.setRulePenalty(fineRule, "FINE", 1000);
		long depositRule = rows.addRule(studyId, NOV_11, 1, LocalTime.MIDNIGHT, 30, "");
		ledger.setRulePenalty(depositRule, "DEPOSIT_REFUND", 2000);
		long season1 = rows.addSeason(studyId, 1, NOV_1, NOV_10);
		long season2 = rows.addSeason(studyId, 2, NOV_11, NOV_11.plusDays(27));
		long owner = rows.newUser("s21-hand-owner");
		rows.joinAsOwner(studyId, owner, NOV_1);
		long member = rows.newUser("s21-hand-member");
		rows.join(studyId, member, NOV_1);
		solvedOn(studyId, member, 1, 3, 5, 7, 9, 11, 13, 15);
		solvedOn(studyId, owner, 1, 2, 3, 4, 5, 6, 7, 9, 10, 11, 12, 13, 14);

		record(studyId, owner, member, season1, "PAYMENT", 1500, seoul(LocalDate.of(2026, 11, 6), 20, 0));
		judgeUntil(studyId, NOV_8);
		clock.setInstant(seoul(NOV_9, 9, 0));
		assertThat(batch.settleStudy(studyId)).isTrue();
		record(studyId, owner, member, season1, "PAYMENT", 2500, seoul(NOV_9, 10, 0));
		record(studyId, owner, owner, season1, "PAYMENT", 1500, seoul(NOV_10, 10, 0));
		record(studyId, owner, member, season2, "DEPOSIT", 10_000, seoul(NOV_11, 12, 0));
		record(studyId, owner, owner, season2, "DEPOSIT", 10_000, seoul(NOV_11, 12, 0));
		record(studyId, owner, owner, season2, "REFUND", 1000, seoul(LocalDate.of(2026, 11, 13), 12, 0));
		judgeUntil(studyId, NOV_15);
		clock.setInstant(seoul(NOV_16, 9, 0));
		assertThat(batch.settleStudy(studyId)).isTrue();

		List<Row> made = settlements.ofStudy(studyId, "WEEK");
		assertThat(made).extracting(Row::periodStart).containsExactly(NOV_2, NOV_9);
		Row first = made.get(0);
		Row second = made.get(1);
		assertThat(first.json().path("previousPeriodStart").isNull()).isTrue();
		assertThat(second.json().path("previousPeriodStart").asString()).isEqualTo("2026-11-02");
		assertThat(first.userIds()).containsExactly(owner, member);

		assertAmounts(first.member(member), 2500L, null);
		assertChange(first.member(member), 2500L, null, 4000, 0, 1500, 0, 0);
		assertAmounts(first.member(owner), 1000L, null);
		assertChange(first.member(owner), 1000L, null, 1000, 0, 0, 0, 0);

		assertAmounts(second.member(member), 1000L, 6000L);
		assertChange(second.member(member), -1500L, 6000L, 5000, 0, 2500, 10_000, 0);
		assertAmounts(second.member(owner), -500L, 7000L);
		assertChange(second.member(owner), -1500L, 7000L, 2000, 0, 1500, 10_000, 1000);

		// 기수마다의 합도 원장 화면과 같은 모양으로 남는다
		JsonNode seasons = second.member(member).path("seasons");
		assertThat(seasons).hasSize(2);
		assertThat(seasons.path(0).path("seq").asInt()).isEqualTo(1);
		assertThat(seasons.path(0).path("penaltyType").asString()).isEqualTo("FINE");
		assertThat(seasons.path(0).path("charged").asLong()).isEqualTo(5000);
		assertThat(seasons.path(0).path("paid").asLong()).isEqualTo(4000);
		assertThat(seasons.path(0).path("balance").asLong()).isEqualTo(1000);
		assertThat(seasons.path(1).path("seasonId").asLong()).isEqualTo(season2);
		assertThat(seasons.path(1).path("balance").asLong()).isEqualTo(6000);

		// 만든 시점의 원장으로 계산한 값과 같다 (원장 화면의 잔액, R12)
		JsonNode balances = TestApi.json(api.get(owner, "/api/studies/{id}/ledger", studyId)).path("balances");
		assertThat(balances).hasSize(2).allSatisfy(balance -> {
			JsonNode snapshot = second.member(balance.path("userId").asLong());
			assertThat(snapshot.path("amountOwed")).isEqualTo(balance.path("amountOwed"));
			assertThat(snapshot.path("amountRefundable")).isEqualTo(balance.path("amountRefundable"));
		});
	}

	@Test
	@DisplayName("S21: 만든 뒤의 정정과 납부는 그 스냅샷을 바꾸지 않고 다음 스냅샷의 잔액과 변동에 나온다 (5.11)")
	void laterEntriesOnlyShowInTheNextSnapshot() {
		LedgerStudy study = judgedStudy("FINE", NOV_8);
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_2, 1000);
		clock.setInstant(seoul(NOV_9, 9, 0));
		batch.settleStudy(study.studyId());
		Row before = onlyRow(study);

		record(study.studyId(), study.ownerId(), study.memberId(), study.seasonId(), "PAYMENT", 700,
				seoul(NOV_9, 9, 1));
		record(study.studyId(), study.ownerId(), study.memberId(), study.seasonId(), "PAYMENT", -200,
				seoul(NOV_9, 9, 2));
		assertThat(batch.settleStudy(study.studyId())).isFalse();
		assertThat(onlyRow(study)).isEqualTo(before);

		settlements.setLastJudgedDay(study.studyId(), NOV_15);
		clock.setInstant(seoul(NOV_16, 9, 0));
		assertThat(batch.settleStudy(study.studyId())).isTrue();
		List<Row> made = settlements.ofStudy(study.studyId());
		assertThat(made.getFirst()).isEqualTo(before);
		assertAmounts(made.get(1).member(study.memberId()), 500L, null);
		assertChange(made.get(1).member(study.memberId()), -500L, null, 0, 0, 500, 0, 0);
	}

	@Test
	@DisplayName("S21: 만든 뒤에 되돌린 벌금(REVERSAL)도 그 스냅샷을 바꾸지 않고 다음 스냅샷에 나온다 (R10, 5.11)")
	void laterReversalOnlyShowsInTheNextSnapshot() {
		LedgerStudy study = judgedStudy("FINE", NOV_8);
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_2, 1000);
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_8, 1000);
		clock.setInstant(seoul(NOV_9, 9, 0));
		batch.settleStudy(study.studyId());
		Row before = onlyRow(study);
		assertAmounts(before.member(study.memberId()), 2000L, null);

		settlements.reverse(study.studyId(), study.seasonId(), study.memberId(), NOV_8, 1000);
		assertThat(batch.settleStudy(study.studyId())).isFalse();
		assertThat(onlyRow(study)).isEqualTo(before);

		settlements.setLastJudgedDay(study.studyId(), NOV_15);
		clock.setInstant(seoul(NOV_16, 9, 0));
		assertThat(batch.settleStudy(study.studyId())).isTrue();
		List<Row> made = settlements.ofStudy(study.studyId());
		assertThat(made.getFirst()).isEqualTo(before);
		assertAmounts(made.get(1).member(study.memberId()), 1000L, null);
		assertChange(made.get(1).member(study.memberId()), -1000L, null, 0, 1000, 0, 0, 0);
	}

	@Test
	@DisplayName("S21: 오래 밀렸으면 가장 최근 주 하나만 만들고, 빠진 주의 변동은 그 정산에 합쳐진다")
	void onlyTheLatestWeekAfterDowntime() {
		LedgerStudy study = judgedStudy("FINE", NOV_8);
		clock.setInstant(seoul(NOV_9, 9, 0));
		batch.settleStudy(study.studyId());
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_10, 1000);
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), LocalDate.of(2026, 11, 17), 1000);
		settlements.setLastJudgedDay(study.studyId(), LocalDate.of(2026, 11, 24));

		clock.setInstant(seoul(LocalDate.of(2026, 11, 25), 12, 0));
		assertThat(batch.settleStudy(study.studyId())).isTrue();

		List<Row> made = settlements.ofStudy(study.studyId());
		assertThat(made).extracting(Row::periodStart).containsExactly(NOV_2, NOV_16);
		assertThat(made.get(1).json().path("previousPeriodStart").asString()).isEqualTo("2026-11-02");
		assertChange(made.get(1).member(study.memberId()), 2000L, null, 2000, 0, 0, 0, 0);
	}

	@Test
	@DisplayName("S21: 시작한 기수가 모두 벌금 '없음'이면 만들지 않는다. 그 주 뒤에 벌금 기수가 시작돼도 지난주 정산을 뒤늦게 만들지 않는다")
	void noPenaltyNoSettlement() {
		LedgerStudy study = judgedStudy("NONE", NOV_8);
		clock.setInstant(seoul(NOV_9, 9, 0));
		assertThat(batch.settleStudy(study.studyId())).isFalse();

		jdbc.sql("update studybot.seasons set end_day = :end where id = :id")
			.param("end", NOV_9)
			.param("id", study.seasonId())
			.update();
		long fine = rows.addRule(study.studyId(), NOV_10, 1, LocalTime.MIDNIGHT, 30, "");
		ledger.setRulePenalty(fine, "FINE", 1000);
		rows.addSeason(study.studyId(), 2, NOV_10, NOV_28);
		clock.setInstant(seoul(NOV_11, 12, 0));

		assertThat(batch.settleStudy(study.studyId())).isFalse();
		assertThat(settlements.ofStudy(study.studyId())).isEmpty();
	}

	@Test
	@DisplayName("S21: 지금 기수가 '없음'이어도 지난 기수에 벌금이 있었으면 만들어 남은 돈을 보여 준다 (사람이 정함 2026-12-22)")
	void pastPenaltySeasonKeepsSettling() {
		LedgerStudy study = judgedStudy("FINE", NOV_8);
		jdbc.sql("update studybot.seasons set end_day = :end where id = :id")
			.param("end", NOV_1)
			.param("id", study.seasonId())
			.update();
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_1, 1000);
		rows.addRule(study.studyId(), NOV_2, 1, LocalTime.MIDNIGHT, 30, "");
		rows.addSeason(study.studyId(), 2, NOV_2, NOV_28);
		clock.setInstant(seoul(NOV_9, 9, 0));

		assertThat(batch.settleStudy(study.studyId())).isTrue();

		assertAmounts(onlyRow(study).member(study.memberId()), 1000L, null);
	}

	@Test
	@DisplayName("S21: 1기가 그 주 뒤에 시작하는 스터디, 닫힌 스터디는 만들지 않는다. 혼자 쓰기 스터디는 스냅샷을 만든다")
	void whichStudiesAreSettled() {
		LedgerStudy notStarted = judgedStudy("FINE", NOV_8);
		startSeasonOn(notStarted, NOV_9);
		LedgerStudy closed = judgedStudy("FINE", NOV_8);
		jdbc.sql("update studybot.studies set status = 'CLOSED' where id = :id").param("id", closed.studyId()).update();
		LedgerStudy solo = judgedStudy("FINE", NOV_8);
		new NotificationRows(jdbc).setStudyMode(solo.studyId(), "SOLO");
		clock.setInstant(seoul(NOV_9, 9, 0));

		assertThat(batch.settleStudy(notStarted.studyId())).isFalse();
		assertThat(batch.settleStudy(closed.studyId())).isFalse();
		assertThat(batch.settleStudy(solo.studyId())).isTrue();
	}

	@Test
	@DisplayName("S21: 월요일 09:00은 스터디 시간대다 (뉴욕, 기준 시각 06:00)")
	void mondayNineIsInTheStudyTimeZone() {
		ZoneId newYork = ZoneId.of("America/New_York");
		long studyId = rows.newStudy(newYork);
		rows.addRule(studyId, NOV_1, 1, LocalTime.of(6, 0), 120, "");
		ledger.setPenalty(studyId, "FINE", 1000);
		rows.addSeason(studyId, 1, NOV_2, NOV_28);
		long owner = rows.newUser("s21-ny-owner");
		rows.joinAsOwner(studyId, owner, NOV_1);
		Instant mondayNine = NOV_9.atTime(9, 0).atZone(newYork).toInstant();
		// 일요일(11/8)의 판정 시각은 월요일 06:00 + 유예 120분 + 10분 = 08:10이다
		clock.setInstant(NOV_9.atTime(8, 10).atZone(newYork).toInstant());
		judgment.judgeStudy(studyId);

		clock.setInstant(mondayNine.minusSeconds(1));
		assertThat(batch.settleStudy(studyId)).isFalse();
		clock.setInstant(mondayNine);
		assertThat(batch.settleStudy(studyId)).isTrue();

		Row row = settlements.ofStudy(studyId).getFirst();
		assertThat(row.periodStart()).isEqualTo(NOV_2);
		assertAmounts(row.member(owner), 7000L, null);
	}

	@Test
	@DisplayName("S21: 나갔지만 원장 줄이 있는 사람은 들어가고 줄이 없는 나간 사람은 빠진다. 스냅샷에 이름은 넣지 않는다 (5.16, 9.8)")
	void formerMembersWithEntriesStay() {
		LedgerStudy study = judgedStudy("FINE", NOV_8);
		long left = rows.newUser("s21-left-without-entries");
		rows.leave(rows.join(study.studyId(), left, NOV_1), seoul(NOV_2, 12, 0));
		settlements.charge(study.studyId(), study.seasonId(), study.memberId(), NOV_2, 1000);
		rows.leave(study.membershipId(), seoul(LocalDate.of(2026, 11, 3), 12, 0));
		clock.setInstant(seoul(NOV_9, 9, 0));

		batch.settleStudy(study.studyId());

		Row row = onlyRow(study);
		assertThat(row.userIds()).containsExactly(study.ownerId(), study.memberId());
		NotificationRows users = new NotificationRows(jdbc);
		assertThat(row.snapshot()).doesNotContain(users.loginOf(study.memberId()), users.loginOf(study.ownerId()));
	}

	@Test
	@DisplayName("S21: run은 활성 스터디를 모두 보고, 한 스터디의 오류가 다른 스터디를 막지 않는다")
	void runCoversEveryStudyAndIsolatesErrors() {
		LedgerStudy broken = judgedStudy("FINE", NOV_8);
		// 읽을 수 없는 앞 스냅샷을 넣어 이 스터디만 실패하게 한다
		jdbc.sql("""
				insert into studybot.settlements (study_id, period_type, period_start, period_end, snapshot, created_at)
				values (:studyId, 'WEEK', date '2026-10-26', date '2026-11-01', '{"version": 1, "members": 3}', now())
				""").param("studyId", broken.studyId()).update();
		LedgerStudy healthy = judgedStudy("FINE", NOV_8);
		clock.setInstant(seoul(NOV_9, 9, 0));

		batch.run();

		assertThat(settlements.ofStudy(broken.studyId())).hasSize(1);
		assertThat(settlements.ofStudy(healthy.studyId())).hasSize(1);
	}

	/** 판정 배치를 돌리지 않고 진행 지점만 그날로 둔 스터디. 원장은 비어 있다. */
	private LedgerStudy judgedStudy(String penaltyType, LocalDate lastJudgedDay) {
		LedgerStudy study = ledger.study("s21-week", penaltyType, 1000);
		settlements.setLastJudgedDay(study.studyId(), lastJudgedDay);
		return study;
	}

	private void startSeasonOn(LedgerStudy study, LocalDate day) {
		jdbc.sql("update studybot.seasons set start_day = :start where id = :id")
			.param("start", day)
			.param("id", study.seasonId())
			.update();
	}

	private Row onlyRow(LedgerStudy study) {
		List<Row> made = settlements.ofStudy(study.studyId());
		assertThat(made).hasSize(1);
		return made.getFirst();
	}

	private void solvedOn(long studyId, long userId, int... daysOfNovember) {
		for (int day : daysOfNovember) {
			rows.putMemberDay(studyId, userId, LocalDate.of(2026, 11, day), 1, null, null);
		}
	}

	/** 진행 지점부터 {@code day}까지 실제 배치로 판정한다. */
	private void judgeUntil(long studyId, LocalDate day) {
		clock.setInstant(seoul(day.plusDays(1), 0, 40));
		judgment.judgeStudy(studyId);
	}

	/** 방장이 그 시각에 원장 API로 기록한다. */
	private void record(long studyId, long owner, long userId, long seasonId, String type, int amount, Instant at) {
		clock.setInstant(at);
		String body = "{\"userId\": " + userId + ", \"seasonId\": " + seasonId + ", \"entryType\": \"" + type
				+ "\", \"amount\": " + amount + ", \"memo\": \"손 계산\"}";
		assertThat(api.postJsonWithHeader(owner, "Idempotency-Key", UUID.randomUUID().toString(),
				"/api/studies/{id}/ledger/entries", body, studyId)).hasStatus(HttpStatus.CREATED);
	}

	private static void assertAmounts(JsonNode member, Long owed, Long refundable) {
		assertThat(longOrNull(member.path("amountOwed"))).as("낼 돈").isEqualTo(owed);
		assertThat(longOrNull(member.path("amountRefundable"))).as("돌려받을 돈").isEqualTo(refundable);
	}

	private static void assertChange(JsonNode member, Long owed, Long refundable, long charged, long reversed, long paid,
			long deposited, long refunded) {
		JsonNode change = member.path("change");
		assertThat(longOrNull(change.path("owed"))).as("낼 돈 변동").isEqualTo(owed);
		assertThat(longOrNull(change.path("refundable"))).as("돌려받을 돈 변동").isEqualTo(refundable);
		assertThat(List.of(change.path("charged").asLong(), change.path("reversed").asLong(),
				change.path("paid").asLong(), change.path("deposited").asLong(), change.path("refunded").asLong()))
			.as("벌금·되돌림·납부·보증금·환급 변동")
			.containsExactly(charged, reversed, paid, deposited, refunded);
	}

	private static Long longOrNull(JsonNode node) {
		assertThat(node.isMissingNode()).as("항목이 있다").isFalse();
		return node.isNull() ? null : node.asLong();
	}

}
