package com.duskafka.studybot.appeal;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 이의를 섞어도 '잔액 = 원장 합'이고, 되돌리지 않은 CHARGE가 지금 실패인 날과 하나씩 짝이 맞는다 (R10, R12, architecture 6장 ③).
 *
 * <p>날마다 수동 인증이나 빈 날로 판정한 뒤, 판정 정정·반대·늦게 처리한 풀이를 씨앗 값으로 정한 임의의 순서로 섞는다.
 */
class AppealLedgerInvariantIntegrationTest extends AppealTestSupport {

	private static final int DAYS = 8;

	@ParameterizedTest(name = "씨앗 {0}")
	@ValueSource(longs = { 22, 23, 24, 25 })
	@DisplayName("S22: 임의의 순서로 이의와 자동 정정을 섞어도 R12 잔액이 원장 줄의 합과 같고 CHARGE는 실패한 날과 짝이 맞는다")
	void chargesMatchFailuresAfterRandomAppeals(long seed) {
		Random random = new Random(seed);
		LedgerStudy study = study("s22-invariant", "FINE");
		Map<LocalDate, Long> reports = new TreeMap<>();
		List<LocalDate> judged = new ArrayList<>();
		int accepted = 0;
		for (int i = 0; i < DAYS; i++) {
			LocalDate day = NOV_1.plusDays(i);
			clock.setInstant(seoul(day, 10, 0));
			if (random.nextBoolean()) {
				MvcTestResult result = api.postJson(study.memberId(), "/api/studies/{id}/self-reports",
						"{\"studyDay\": \"" + day + "\", \"platform\": \"BOJ\", \"problemNo\": \"" + (1000 + i) + "\"}",
						study.studyId());
				assertThat(result).hasStatus(HttpStatus.CREATED);
				reports.put(day, TestApi.json(result).get("id").asLong());
			}
			clock.setInstant(seoul(day.plusDays(1), 0, 40));
			batch.judgeStudy(study.studyId());
			judged.add(day);
			for (int step = 0; step < 8; step++) {
				LocalDate target = judged.get(random.nextInt(judged.size()));
				MvcTestResult filed = switch (random.nextInt(3)) {
					case 0 -> fileJudgment(study.memberId(), study.studyId(), target);
					case 1 -> reports.containsKey(target)
							? object(study.ownerId(), study.studyId(), reports.get(target)) : null;
					default -> {
						push(study.memberId(), Integer.toString(2000 + random.nextInt(7000)), seoul(target, 12, 0));
						yield null;
					}
				};
				if (filed != null) {
					// 거절은 상태(실패가 아님, 이미 뺀 인증) 때문인 409뿐이다
					assertThat(filed.getResponse().getStatus()).isIn(HttpStatus.CREATED.value(), HttpStatus.CONFLICT.value());
				}
				if (filed != null && filed.getResponse().getStatus() == HttpStatus.CREATED.value()) {
					String decision = random.nextInt(4) == 0 ? "REJECTED" : "ACCEPTED";
					ok(decide(study.ownerId(), study.studyId(), TestApi.json(filed).get("id").asLong(), decision));
					accepted += decision.equals("ACCEPTED") ? 1 : 0;
				}
				assertBalanceEqualsEntries(study, study.memberId());
				assertOpenChargesMatchFailures(study);
			}
		}
		assertThat(accepted).as("이 씨앗에서 인정한 이의 수").isGreaterThan(2);
	}

	private void assertOpenChargesMatchFailures(LedgerStudy study) {
		Map<Long, Integer> open = new TreeMap<>();
		for (Entry entry : ledger.entries(study.studyId(), study.memberId())) {
			open.merge(java.util.Objects.requireNonNull(entry.memberDayId()), entry.type().equals("CHARGE") ? 1 : -1,
					Integer::sum);
		}
		List<Long> failures = jdbc.sql("""
				select id from studybot.member_days where study_id = :id and user_id = :userId and result = 'FAIL'
				order by id
				""").param("id", study.studyId()).param("userId", study.memberId()).query(Long.class).list();
		assertThat(open.values()).allMatch(count -> count == 0 || count == 1);
		assertThat(open.entrySet().stream().filter(row -> row.getValue() == 1).map(Map.Entry::getKey).toList())
			.isEqualTo(failures);
	}

}
