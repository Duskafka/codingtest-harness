package com.duskafka.studybot.ledger;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.IntegrationTest;
import com.duskafka.studybot.MutableClock;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.judgment.DailyJudgmentBatch;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import com.duskafka.studybot.progress.StudyDayRows;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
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

	@Test
	@DisplayName("T30: 계정을 삭제하면 그 사람의 줄에 방장이 쓴 메모만 지운다. 금액·잔액·다른 멤버의 메모는 그대로고, 음수 정정은 고정 문구로 바꾼다")
	void t30MemosAboutTheDeletedUserAreErased() {
		clock.setInstant(NOW);
		LedgerRows ledger = new LedgerRows(jdbc);
		TestApi api = new TestApi(mvc, jdbc);
		LedgerStudy study = ledger.study("s20-t30-memo", "FINE", 1000);
		LedgerStudy other = ledger.study("s20-t30-memo-2", "FINE", 1000);
		pay(api, study, study.memberId(), 5000, "김멤버 계좌 이체");
		pay(api, study, study.memberId(), -5000, "김멤버 아님, 잘못 적음");
		pay(api, study, study.memberId(), 700, null);
		pay(api, study, study.ownerId(), 300, "방장 납부");
		pay(api, other, other.memberId(), 900, "다른 스터디 메모");
		List<Entry> before = ledger.entries(study.studyId());
		List<Entry> otherBefore = ledger.entries(other.studyId());
		JsonNode balancesBefore = balance(api, study, study.memberId()).get("amountOwed");

		assertThat(api.delete(study.memberId(), "/api/me")).hasStatus(HttpStatus.OK);

		List<Entry> after = ledger.entries(study.studyId());
		assertThat(after).extracting(Entry::memo).containsExactly(null, "계정 삭제로 지운 메모", null, "방장 납부");
		assertThat(after).usingRecursiveComparison().ignoringFields("memo").isEqualTo(before);
		assertThat(ledger.entries(other.studyId())).isEqualTo(otherBefore);
		assertThat(balance(api, study, study.memberId()).get("amountOwed")).isEqualTo(balancesBefore);
	}

	@Test
	@DisplayName("S20: 계정을 삭제한 사람은 잔액과 나간 멤버 목록에서 deleted가 참이고, 나가기만 한 멤버와 지금 멤버는 거짓이다")
	void deletedAccountsAreMarked() {
		clock.setInstant(NOW);
		LedgerRows ledger = new LedgerRows(jdbc);
		StudyDayRows rows = new StudyDayRows(jdbc);
		TestApi api = new TestApi(mvc, jdbc);
		LedgerStudy study = ledger.study("s20-deleted", "FINE", 1000);
		long left = rows.newUser("s20-deleted-left");
		long silentLeft = rows.newUser("s20-deleted-silent-left");
		long silentDeleted = rows.newUser("s20-deleted-silent");
		for (long userId : List.of(left, silentLeft, silentDeleted)) {
			rows.join(study.studyId(), userId, LocalDate.of(2026, 11, 1));
		}
		pay(api, study, study.memberId(), 500, null);
		pay(api, study, left, 500, null);
		for (long userId : List.of(left, silentLeft)) {
			assertThat(api.delete(userId, "/api/studies/{id}/members/me", study.studyId())).hasStatus2xxSuccessful();
		}
		for (long userId : List.of(study.memberId(), silentDeleted)) {
			assertThat(api.delete(userId, "/api/me")).hasStatus(HttpStatus.OK);
		}

		JsonNode body = TestApi.json(api.get(study.ownerId(), "/api/studies/{id}/ledger", study.studyId()));

		assertThat(deletedById(body.get("balances")))
			.containsExactlyInAnyOrderEntriesOf(Map.of(study.ownerId(), false, study.memberId(), true, left, false));
		assertThat(deletedById(body.get("formerMembers")))
			.containsExactlyInAnyOrderEntriesOf(Map.of(silentLeft, false, silentDeleted, true));
	}

	private static Map<Long, Boolean> deletedById(JsonNode members) {
		return members.valueStream()
			.collect(Collectors.toMap(row -> row.get("userId").asLong(), row -> row.get("deleted").asBoolean()));
	}

	@Test
	@DisplayName("T30: S20 이전 버전으로 되돌린 동안 계정을 삭제해 남은 메모는 배포 문서의 SQL이 앱과 같게 지운다. 삭제한 뒤 적은 메모와 다른 멤버의 메모는 그대로다")
	void t30MemosLeftByTheOldVersionAreErasedByTheRollbackSql() throws IOException {
		clock.setInstant(NOW);
		LedgerRows ledger = new LedgerRows(jdbc);
		TestApi api = new TestApi(mvc, jdbc);
		LedgerStudy study = ledger.study("s20-t30-rollback", "FINE", 1000);
		pay(api, study, study.memberId(), 5000, "김멤버 계좌 이체");
		pay(api, study, study.memberId(), -5000, "김멤버 아님, 잘못 적음");
		pay(api, study, study.ownerId(), 300, "방장 납부");
		// 옛 버전의 계정 삭제는 원장을 모른다.
		jdbc.sql("""
				update studybot.users set github_id = null, github_login = '탈퇴한 사용자', avatar_url = null, deleted_at = :at
				where id = :id
				""").param("at", Timestamp.from(NOW.plusSeconds(60))).param("id", study.memberId()).update();
		clock.setInstant(NOW.plusSeconds(120));
		pay(api, study, study.memberId(), 700, "삭제한 뒤 적음");
		List<Entry> before = ledger.entries(study.studyId());

		String sql = Files.readString(Path.of("deploy", "db", "ledger-erase-memos.sql"));
		jdbc.sql(sql).update();
		List<Entry> after = ledger.entries(study.studyId());
		jdbc.sql(sql).update();

		assertThat(after).extracting(Entry::memo).containsExactly(null, "계정 삭제로 지운 메모", "방장 납부", "삭제한 뒤 적음");
		assertThat(after).usingRecursiveComparison().ignoringFields("memo").isEqualTo(before);
		assertThat(ledger.entries(study.studyId())).as("다시 돌려도 그대로").isEqualTo(after);
	}

	private static void pay(TestApi api, LedgerStudy study, long userId, int amount, @Nullable String memo) {
		MvcTestResult paid = api.postJsonWithHeader(study.ownerId(), "Idempotency-Key", UUID.randomUUID().toString(),
				"/api/studies/{id}/ledger/entries", "{\"userId\": " + userId + ", \"seasonId\": " + study.seasonId()
						+ ", \"entryType\": \"PAYMENT\", \"amount\": " + amount
						+ (memo == null ? "" : ", \"memo\": \"" + memo + "\"") + "}",
				study.studyId());
		assertThat(paid).hasStatus(HttpStatus.CREATED);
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
