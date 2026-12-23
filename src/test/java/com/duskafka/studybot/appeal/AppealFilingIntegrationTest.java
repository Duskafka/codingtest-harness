package com.duskafka.studybot.appeal;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.RateLimitedRequests;
import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** 이의 신청 (S22 만들 것 2, R7·R11·R15, api.md 4.5 권한 표). {@code POST /api/studies/{id}/appeals}. */
class AppealFilingIntegrationTest extends AppealTestSupport {

	private static final Duration THREE_DAYS = Duration.ofHours(72);

	private static final long MISSING_STUDY = Long.MAX_VALUE;

	// --- 받는 것 ---

	@Test
	@DisplayName("S22: 실패로 판정된 내 날의 정정을 신청하면 201이고, 사유·증거 링크와 결정 기한(신청 + 7일)이 남는다")
	void filesAnAppealAgainstMyFailure() {
		LedgerStudy study = study("s22-file", "FINE");
		judge(study);

		MvcTestResult result = fileJudgment(study.memberId(), study.studyId(), DAY);

		long id = filedId(result);
		JsonNode body = TestApi.json(result);
		assertThat(body.get("type").asString()).isEqualTo("JUDGMENT");
		assertThat(body.get("status").asString()).isEqualTo("OPEN");
		assertThat(body.get("studyDay").asString()).isEqualTo(DAY.toString());
		assertThat(body.get("decideBy").asString()).isEqualTo(JUDGED_AT.plus(Duration.ofDays(7)).toString());
		AppealRow row = appeal(id);
		assertThat(row.requestedBy()).isEqualTo(study.memberId());
		assertThat(row.targetUserId()).isEqualTo(study.memberId());
		assertThat(row.reason()).isEqualTo("23:59에 push했어요");
		assertThat(row.evidenceUrl()).isEqualTo("https://example.com/commit");
		assertThat(day(study.studyId(), study.memberId()).result()).as("신청만으로는 판정이 그대로다").isEqualTo("FAIL");
	}

	@Test
	@DisplayName("S22: 다른 멤버의 수동 인증에는 판정 전에도, 판정 뒤에도 반대할 수 있다 (R7)")
	void objectsBeforeAndAfterJudgment() {
		LedgerStudy study = study("s22-object", "FINE");
		long early = selfReport(study.studyId(), study.memberId(), "1000");
		long late = selfReport(study.studyId(), study.memberId(), "1001");

		long before = filedId(object(study.ownerId(), study.studyId(), early));
		judge(study);
		long after = filedId(object(study.ownerId(), study.studyId(), late));

		assertThat(appeal(before).targetUserId()).isEqualTo(study.memberId());
		assertThat(appeal(before).selfReportId()).isEqualTo(early);
		assertThat(appeal(after).selfReportId()).isEqualTo(late);
	}

	// --- 기한 ---

	@Test
	@DisplayName("S22: 두 종류 모두 판정 시각 + 72시간 직전까지 받고, 72시간이 되면 409 APPEAL_PERIOD_ENDED다 (R11)")
	void periodEndsThreeDaysAfterJudgment() {
		LedgerStudy study = study("s22-period", "FINE");
		long solver = addMember(study, "s22-period-solver");
		long reportId = selfReport(study.studyId(), solver, "1000");
		long otherReportId = selfReport(study.studyId(), solver, "1001");
		judge(study);

		clock.setInstant(JUDGED_AT.plus(THREE_DAYS).minusSeconds(1));
		filedId(object(study.ownerId(), study.studyId(), reportId));
		filedId(fileJudgment(study.ownerId(), study.studyId(), DAY));
		clock.setInstant(JUDGED_AT.plus(THREE_DAYS));

		assertConflict(fileJudgment(study.memberId(), study.studyId(), DAY), "APPEAL_PERIOD_ENDED");
		assertConflict(object(study.ownerId(), study.studyId(), otherReportId), "APPEAL_PERIOD_ENDED");
	}

	@Test
	@DisplayName("S22: 판정 정정은 판정 전에 거절된다. 정정할 판정이 없다 (R11)")
	void judgmentAppealNeedsAJudgment() {
		LedgerStudy study = study("s22-early", "FINE");

		assertConflict(fileJudgment(study.memberId(), study.studyId(), DAY), "APPEAL_DAY_NOT_JUDGED");
	}

	// --- 대상 ---

	@Test
	@DisplayName("S22: 실패가 아닌 날(성공, 면제)의 판정 정정은 409 APPEAL_DAY_NOT_FAILED다")
	void judgmentAppealNeedsAFailure() {
		LedgerStudy study = study("s22-notfail", "FINE");
		long exempt = addMember(study, "s22-notfail-exempt");
		selfReport(study.studyId(), study.memberId(), "1000");
		rows.putMemberDay(study.studyId(), exempt, DAY, 0, null, clock.instant());
		judge(study);
		assertThat(day(study.studyId(), exempt).result()).isEqualTo("EXEMPT_TICKET");

		assertConflict(fileJudgment(study.memberId(), study.studyId(), DAY), "APPEAL_DAY_NOT_FAILED");
		assertConflict(fileJudgment(exempt, study.studyId(), DAY), "APPEAL_DAY_NOT_FAILED");
	}

	@Test
	@DisplayName("S22: 판정 정정은 늘 신청한 사람의 판정이다. 남이 실패한 날로 신청해도 남의 판정은 대상이 되지 않는다 (4.5 권한 표)")
	void judgmentAppealIsAlwaysAboutMyOwnDay() {
		LedgerStudy study = study("s22-own", "FINE");
		selfReport(study.studyId(), study.ownerId(), "1000");
		judge(study);
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("FAIL");

		MvcTestResult result = file(study.ownerId(), study.studyId(), """
				{"type": "JUDGMENT", "studyDay": "%s", "reason": "대신 신청", "userId": %d}
				""".formatted(DAY, study.memberId()));

		assertConflict(result, "APPEAL_DAY_NOT_FAILED");
	}

	@Test
	@DisplayName("S22: 본인 수동 인증에는 반대할 수 없다 (403)")
	void cannotObjectToMyOwnReport() {
		LedgerStudy study = study("s22-self", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");

		assertThat(object(study.memberId(), study.studyId(), reportId)).hasStatus(HttpStatus.FORBIDDEN);
	}

	@Test
	@DisplayName("S22: 이미 철회했거나 반대가 인정된 수동 인증에는 반대할 수 없다 (409 SELF_REPORT_NOT_ACCEPTED)")
	void cannotObjectToAReportThatNoLongerCounts() {
		LedgerStudy study = study("s22-gone", "FINE");
		long withdrawn = selfReport(study.studyId(), study.memberId(), "1000");
		assertThat(api.delete(study.memberId(), "/api/studies/{id}/self-reports/{rid}", study.studyId(), withdrawn))
			.hasStatus2xxSuccessful();
		long rejected = selfReport(study.studyId(), study.memberId(), "1001");
		long appealId = filedId(object(study.ownerId(), study.studyId(), rejected));
		assertThat(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED")).hasStatus(HttpStatus.OK);

		assertConflict(object(study.ownerId(), study.studyId(), withdrawn), "SELF_REPORT_NOT_ACCEPTED");
		assertConflict(object(study.ownerId(), study.studyId(), rejected), "SELF_REPORT_NOT_ACCEPTED");
	}

	// --- 대상마다 열린 이의 하나 ---

	@Test
	@DisplayName("S22: 같은 대상에 열린 이의가 있으면 409 APPEAL_ALREADY_OPEN이다. 다른 멤버의 반대도 같다. 기각된 뒤에는 다시 낼 수 있다")
	void oneOpenAppealPerTarget() {
		LedgerStudy study = study("s22-dup", "FINE");
		long solver = addMember(study, "s22-dup-solver");
		long reportId = selfReport(study.studyId(), solver, "1000");
		judge(study);
		long mine = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		filedId(object(study.memberId(), study.studyId(), reportId));

		assertConflict(fileJudgment(study.memberId(), study.studyId(), DAY), "APPEAL_ALREADY_OPEN");
		assertConflict(object(study.ownerId(), study.studyId(), reportId), "APPEAL_ALREADY_OPEN");

		assertThat(decide(study.ownerId(), study.studyId(), mine, "REJECTED")).hasStatus(HttpStatus.OK);
		filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
	}

	@Test
	@DisplayName("S22: 같은 신청을 동시에 보내도 이의는 하나다. 나머지는 409다")
	void concurrentFilingCreatesOneAppeal() throws Exception {
		LedgerStudy study = study("s22-dup-race", "FINE");
		judge(study);
		int requests = 4;
		CyclicBarrier start = new CyclicBarrier(requests);
		ExecutorService executor = Executors.newFixedThreadPool(requests);
		List<Integer> statuses = new ArrayList<>();
		try {
			List<Future<Integer>> futures = new ArrayList<>();
			for (int i = 0; i < requests; i++) {
				futures.add(executor.submit(() -> {
					start.await(10, TimeUnit.SECONDS);
					return fileJudgment(study.memberId(), study.studyId(), DAY).getResponse().getStatus();
				}));
			}
			for (Future<Integer> future : futures) {
				statuses.add(future.get(20, TimeUnit.SECONDS));
			}
		}
		finally {
			executor.shutdownNow();
		}

		assertThat(statuses).containsExactlyInAnyOrder(201, 409, 409, 409);
	}

	// --- 스터디 ---

	@Test
	@DisplayName("S22: 혼자 쓰기 스터디는 이의가 없다 (R15, 409 SOLO_STUDY_NO_APPEALS)")
	void soloStudyHasNoAppeals() {
		LedgerStudy study = study("s22-solo", "NONE");
		judge(study);
		notifications.setStudyMode(study.studyId(), "SOLO");

		assertConflict(fileJudgment(study.ownerId(), study.studyId(), DAY), "SOLO_STUDY_NO_APPEALS");
	}

	@Test
	@DisplayName("T19: 멤버가 아닌 스터디와, 다른 스터디의 수동 인증에는 이의를 낼 수 없다 (404)")
	void t19OtherStudiesAreNotFound() {
		LedgerStudy study = study("s22-t19", "FINE");
		LedgerStudy other = study("s22-t19-other", "FINE");
		long otherReport = selfReport(other.studyId(), other.memberId(), "1000");
		judge(study);
		judge(other);

		assertThat(fileJudgment(study.memberId(), other.studyId(), DAY)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(object(study.memberId(), other.studyId(), otherReport)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(object(study.memberId(), study.studyId(), otherReport)).hasStatus(HttpStatus.NOT_FOUND);
		filedId(object(other.ownerId(), other.studyId(), otherReport));
	}

	// --- 반대가 인정돼 실패로 바뀐 날 (사람이 정함 2026-12-22 "바뀐 때부터 3일") ---

	@Test
	@DisplayName("S22: 반대가 인정돼 실패로 바뀐 멤버는 처음 판정하고 3일이 지났어도 바뀐 때부터 72시간 동안 정정을 신청할 수 있다")
	void targetCanAppealWithin72HoursOfTheAcceptedObjection() {
		LedgerStudy study = study("s22-again", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		clock.setInstant(JUDGED_AT.plus(Duration.ofHours(71)));
		long objection = filedId(object(study.ownerId(), study.studyId(), reportId));
		Instant decidedAt = JUDGED_AT.plus(Duration.ofHours(200));
		clock.setInstant(decidedAt);
		ok(decide(study.ownerId(), study.studyId(), objection, "ACCEPTED"));

		assertThat(fileBy(study.memberId(), study.studyId(), DAY)).isEqualTo(decidedAt.plus(Duration.ofHours(72)).toString());
		clock.setInstant(decidedAt.plus(Duration.ofHours(72)));
		assertConflict(fileJudgment(study.memberId(), study.studyId(), DAY), "APPEAL_PERIOD_ENDED");
		clock.setInstant(decidedAt.plus(Duration.ofHours(72)).minusMillis(1));
		long correction = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));

		ok(decide(study.ownerId(), study.studyId(), correction, "ACCEPTED"));
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(LedgerRows.Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
		assertBalanceEqualsEntries(study, study.memberId());
	}

	@Test
	@DisplayName("S22: 반대가 인정돼도 이미 실패이던 날이면 신청 기한은 처음 판정한 때부터 그대로다")
	void objectionThatKeepsTheFailureDoesNotExtendThePeriod() {
		LedgerStudy study = study("s22-again-same", "FINE");
		setGoal(study, 2);
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		long objection = filedId(object(study.ownerId(), study.studyId(), reportId));
		clock.setInstant(JUDGED_AT.plus(Duration.ofHours(71)));
		ok(decide(study.ownerId(), study.studyId(), objection, "ACCEPTED"));

		assertThat(fileBy(study.memberId(), study.studyId(), DAY)).isEqualTo(JUDGED_AT.plus(Duration.ofHours(72)).toString());
		clock.setInstant(JUDGED_AT.plus(Duration.ofHours(72)));
		assertConflict(fileJudgment(study.memberId(), study.studyId(), DAY), "APPEAL_PERIOD_ENDED");
	}

	@Test
	@DisplayName("S22: 늘어난 기한은 판정이 바뀐 본인의 정정에만 쓴다. 그날의 다른 수동 인증에 반대하는 기한은 처음 판정한 때부터다")
	void longerPeriodIsOnlyForTheMembersOwnCorrection() {
		LedgerStudy study = study("s22-again-other", "FINE");
		setGoal(study, 2);
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		long another = selfReport(study.studyId(), study.memberId(), "1001");
		judge(study);
		long objection = filedId(object(study.ownerId(), study.studyId(), reportId));
		clock.setInstant(JUDGED_AT.plus(Duration.ofHours(72)));
		ok(decide(study.ownerId(), study.studyId(), objection, "ACCEPTED"));
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("FAIL");

		assertConflict(object(study.ownerId(), study.studyId(), another), "APPEAL_PERIOD_ENDED");
	}

	@Test
	@DisplayName("S22: 신청 기한 조회는 내가 실패한 날에만 기한을 준다. 성공이거나, 판정 전이거나, 혼자 쓰기면 null이다")
	void filingPeriodIsOnlyForMyFailedDays() {
		LedgerStudy study = study("s22-period", "FINE");
		push(study.ownerId(), "1000", seoul(DAY, 10, 0));
		assertThat(fileBy(study.memberId(), study.studyId(), DAY)).as("판정 전").isNull();
		judge(study);

		assertThat(fileBy(study.memberId(), study.studyId(), DAY)).isEqualTo(JUDGED_AT.plus(Duration.ofHours(72)).toString());
		assertThat(fileBy(study.ownerId(), study.studyId(), DAY)).as("성공").isNull();
		assertThat(fileBy(study.memberId(), study.studyId(), DAY.plusDays(1))).as("판정하지 않은 날").isNull();
		assertThat(api.get(study.memberId(), "/api/studies/{id}/appeals/filing-period", study.studyId()))
			.hasStatus(HttpStatus.BAD_REQUEST);
		jdbc.sql("update studybot.studies set mode = 'SOLO' where id = :id").param("id", study.studyId()).update();
		assertThat(fileBy(study.memberId(), study.studyId(), DAY)).as("혼자 쓰기").isNull();
	}

	@Test
	@DisplayName("T19: 다른 스터디의 신청 기한은 멤버가 아니면 404다")
	void t19FilingPeriodIsForMembers() {
		LedgerStudy study = study("s22-period-t19", "FINE");
		judge(study);

		assertThat(api.get(rows.newUser("s22-period-t19-out"), "/api/studies/{id}/appeals/filing-period?studyDay={day}",
				study.studyId(), DAY))
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S22: 정정으로 성공이 된 날이 다른 반대로 또 실패가 되면 신청 기한은 마지막으로 바뀐 때부터 72시간이다")
	void periodStartsAtTheLatestFailure() {
		LedgerStudy study = study("s22-again-twice", "FINE");
		setGoal(study, 2);
		long first = selfReport(study.studyId(), study.memberId(), "1000");
		long second = selfReport(study.studyId(), study.memberId(), "1001");
		judge(study);
		long firstObjection = filedId(object(study.ownerId(), study.studyId(), first));
		long secondObjection = filedId(object(study.ownerId(), study.studyId(), second));
		ok(decide(study.ownerId(), study.studyId(), firstObjection, "ACCEPTED"));
		clock.setInstant(JUDGED_AT.plus(Duration.ofHours(1)));
		ok(decide(study.ownerId(), study.studyId(), filedId(fileJudgment(study.memberId(), study.studyId(), DAY)), "ACCEPTED"));
		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("SUCCESS");
		assertThat(fileBy(study.memberId(), study.studyId(), DAY)).as("성공인 동안").isNull();

		Instant failedAgain = JUDGED_AT.plus(Duration.ofHours(100));
		clock.setInstant(failedAgain);
		ok(decide(study.ownerId(), study.studyId(), secondObjection, "ACCEPTED"));

		assertThat(day(study.studyId(), study.memberId()).result()).isEqualTo("FAIL");
		assertThat(fileBy(study.memberId(), study.studyId(), DAY)).isEqualTo(failedAgain.plus(Duration.ofHours(72)).toString());
		filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(LedgerRows.Entry::type)
			.containsExactly("CHARGE", "REVERSAL", "CHARGE");
	}

	// --- 요청 수 제한 (S25) ---

	@Test
	@DisplayName("S25: 이의를 한꺼번에 20번 넘게 신청하면 429 TOO_MANY_REQUESTS이고 이의가 생기지 않는다. 그동안 다른 사용자는 받고, 시간이 지나면 다시 받는다 (9.7)")
	void tooManyFilingsAreRejectedUntilTimePasses() {
		LedgerStudy study = study("s25-appeal", "FINE");
		long other = addMember(study, "s25-appeal-other");
		judge(study);
		RateLimitedRequests.useUp(() -> fileJudgment(study.memberId(), MISSING_STUDY, DAY));

		MvcTestResult rejected = fileJudgment(study.memberId(), study.studyId(), DAY);

		RateLimitedRequests.assertRejected(rejected);
		assertThat(ok(list(study.ownerId(), study.studyId())).get("content")).isEmpty();
		filedId(fileJudgment(other, study.studyId(), DAY));
		clock.advance(Duration.ofSeconds(RateLimitedRequests.SECONDS_PER_REQUEST));
		filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
	}

	// --- 입력 ---

	@ParameterizedTest
	@ValueSource(strings = { "{\"type\": \"JUDGMENT\", \"studyDay\": \"2026-11-01\"}",
			"{\"type\": \"JUDGMENT\", \"studyDay\": \"2026-11-01\", \"reason\": \"  \"}",
			"{\"type\": \"JUDGMENT\", \"reason\": \"날이 없음\"}",
			"{\"type\": \"JUDGMENT\", \"studyDay\": \"2026-11-01\", \"selfReportId\": 1, \"reason\": \"대상이 둘\"}",
			"{\"type\": \"SELF_REPORT_OBJECTION\", \"reason\": \"대상이 없음\"}",
			"{\"type\": \"SELF_REPORT_OBJECTION\", \"selfReportId\": 1, \"studyDay\": \"2026-11-01\", \"reason\": \"대상이 둘\"}",
			"{\"type\": \"JUDGMENT\", \"studyDay\": \"2026-11-01\", \"reason\": \"x\", \"evidenceUrl\": \"javascript:alert(1)\"}",
			"{\"studyDay\": \"2026-11-01\", \"reason\": \"종류가 없음\"}",
			"{\"type\": \"JUDGMENT\", \"studyDay\": \"2026-11-01\", \"reason\": \"\\u3000\"}",
			"{\"type\": \"JUDGMENT\", \"studyDay\": \"2026-11-01\", \"reason\": \"x\\u0000y\"}",
			"{\"type\": \"JUDGMENT\", \"studyDay\": \"2026-11-01\", \"reason\": \"x\", \"evidenceUrl\": \"https://a\\u0000b\"}" })
	@DisplayName("S22: 사유가 없거나(전각 공백만도), 대상이 종류와 맞지 않거나, 증거 링크가 http(s)가 아니거나, 저장할 수 없는 문자(NUL)가 있으면 400이다")
	void invalidRequestsAreRejected(String body) {
		LedgerStudy study = study("s22-invalid", "FINE");
		judge(study);

		assertThat(file(study.memberId(), study.studyId(), body)).hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	@DisplayName("S22: 사유는 1,000자까지다")
	void reasonLength() {
		LedgerStudy study = study("s22-reason", "FINE");
		judge(study);

		assertThat(file(study.memberId(), study.studyId(), "{\"type\": \"JUDGMENT\", \"studyDay\": \"" + DAY
				+ "\", \"reason\": \"" + "가".repeat(1001) + "\"}"))
			.hasStatus(HttpStatus.BAD_REQUEST);
		filedId(file(study.memberId(), study.studyId(), "{\"type\": \"JUDGMENT\", \"studyDay\": \"" + DAY
				+ "\", \"reason\": \"" + "가".repeat(1000) + "\"}"));
	}

	@Test
	@DisplayName("S22: 기수 밖이라 판정하지 않는 날의 수동 인증에는 신청 기한이 없다")
	void unjudgedDaysHaveNoFilingDeadline() {
		LedgerStudy study = study("s22-nojudge", "FINE");
		long newcomer = rows.newUser("s22-nojudge-new");
		rows.join(study.studyId(), newcomer, DAY.plusDays(1));
		long reportId = selfReport(study.studyId(), newcomer, "1000");
		judge(study);
		assertThat(day(study.studyId(), newcomer).result()).as("가입한 날은 판정하지 않는다").isNull();
		clock.setInstant(seoul(DAY.plusDays(20), 12, 0));

		filedId(object(study.ownerId(), study.studyId(), reportId));
	}

}
