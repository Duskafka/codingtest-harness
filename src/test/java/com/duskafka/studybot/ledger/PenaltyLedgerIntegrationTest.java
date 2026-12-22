package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.progress.StudyDayRows;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 판정이 부르는 원장 API {@link PenaltyLedger}: 같은 일을 다시 불러도 줄이 늘지 않는다 (R10, 5.11). */
@IntegrationTest
class PenaltyLedgerIntegrationTest {

	private static final Instant NOW = seoul(NOV_1.plusDays(1), 0, 40);

	@Autowired
	private PenaltyLedger penaltyLedger;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MutableClock clock;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private LedgerRows ledger;

	private LedgerStudy study;

	private long memberDayId;

	@BeforeEach
	void setUp() {
		clock.setInstant(NOW);
		ledger = new LedgerRows(jdbc);
		study = ledger.study("s20-module", "FINE", 1000);
		new StudyDayRows(jdbc).putMemberDay(study.studyId(), study.memberId(), NOV_1, 0, "FAIL", null);
		memberDayId = jdbc.sql("select id from studybot.member_days where study_id = :id")
			.param("id", study.studyId())
			.query(Long.class)
			.single();
	}

	@Test
	@DisplayName("S20: CHARGE도 REVERSAL도 두 번째 호출은 아무것도 하지 않는다. 이미 되돌린 날을 또 되돌리지 않는다")
	void repeatedCallsAddNothing() {
		JudgmentCharge charge = charge(1000);
		assertThat(inTransaction(() -> penaltyLedger.reverseForLateSolve(memberDayId))).as("CHARGE가 없는 날").isFalse();
		assertThat(inTransaction(() -> penaltyLedger.charge(charge))).isTrue();
		assertThat(inTransaction(() -> penaltyLedger.charge(charge))).isFalse();
		assertThat(inTransaction(() -> penaltyLedger.reverseForLateSolve(memberDayId))).isTrue();
		assertThat(inTransaction(() -> penaltyLedger.reverseForLateSolve(memberDayId))).as("이미 되돌린 날").isFalse();

		List<Entry> entries = ledger.entries(study.studyId());
		assertThat(entries).extracting(Entry::type, Entry::amount, Entry::createdAt)
			.containsExactly(tuple("CHARGE", 1000, NOW), tuple("REVERSAL", 1000, NOW));
		assertThat(penaltyLedger.chargedMemberDays(List.of(memberDayId, -1L))).containsExactly(memberDayId);
	}

	@Test
	@DisplayName("S20: 0원 벌금 규칙이면 0원 CHARGE가 남고 되돌림도 0원이다")
	void zeroFineIsRecorded() {
		inTransaction(() -> penaltyLedger.charge(charge(0)));
		inTransaction(() -> penaltyLedger.reverseForLateSolve(memberDayId));

		assertThat(ledger.entries(study.studyId())).extracting(Entry::type, Entry::amount)
			.containsExactly(tuple("CHARGE", 0), tuple("REVERSAL", 0));
	}

	@Test
	@DisplayName("S20: 판정과 원장이 어긋나지 않게, 부르는 쪽 트랜잭션이 없으면 거절한다")
	void requiresTheCallersTransaction() {
		assertThatExceptionOfType(IllegalTransactionStateException.class)
			.isThrownBy(() -> penaltyLedger.charge(charge(1000)));
		assertThatExceptionOfType(IllegalTransactionStateException.class)
			.isThrownBy(() -> penaltyLedger.reverseForLateSolve(memberDayId));
		assertThat(ledger.entries(study.studyId())).isEmpty();
	}

	private JudgmentCharge charge(int amount) {
		return new JudgmentCharge(study.studyId(), study.seasonId(), study.memberId(), memberDayId, amount);
	}

	private <T> T inTransaction(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

}
