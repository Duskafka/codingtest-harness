package com.duskafka.studybot.appeal;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;

/**
 * 이의함 조회와 공개 범위 (S22 만들 것 4·9·10, OD-12). {@code GET /api/studies/{id}/appeals}, {@code GET .../appeals/{aid}}.
 *
 * <p>사람이 정한 것 (2026-12-22 S22 세션): 보통 이의는 신청자·대상 멤버·방장만 보고 방장 본인 건은 모든 멤버가 본다("당사자와 방장만").
 * 방장 본인 건은 열려 있는 동안 지금 방장으로, 닫힐 때 그때의 방장으로 정한다("결정한 때의 방장"). 메모는 그 이의를 볼 수 있는 사람만,
 * 증거 링크는 모든 멤버가 그날 상세에서 본다("증거 링크만 멤버에게").
 */
class AppealInboxIntegrationTest extends AppealTestSupport {

	private static List<Long> ids(JsonNode page) {
		return page.get("content").valueStream().map(row -> row.get("id").asLong()).toList();
	}

	@Test
	@DisplayName("S22: 보통 이의는 신청자·대상 멤버·방장만 본다. 다른 멤버에게는 목록에 없고 상세는 404다")
	void ordinaryAppealsAreForThePartiesAndTheOwner() {
		LedgerStudy study = study("s22-see", "FINE");
		long solver = addMember(study, "s22-see-solver");
		long bystander = addMember(study, "s22-see-bystander");
		long reportId = selfReport(study.studyId(), solver, "1000");
		judge(study);
		long appealId = filedId(object(study.memberId(), study.studyId(), reportId));

		for (long viewer : List.of(study.memberId(), solver, study.ownerId())) {
			JsonNode page = ok(list(viewer, study.studyId()));
			assertThat(ids(page)).containsExactly(appealId);
			assertThat(page.get("content").get(0).get("ownerRelated").asBoolean()).isFalse();
			ok(detail(viewer, study.studyId(), appealId));
		}
		assertThat(ids(ok(list(bystander, study.studyId())))).isEmpty();
		assertThat(detail(bystander, study.studyId(), appealId)).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S22: 방장 본인 건(방장 판정의 정정, 방장 수동 인증에 대한 반대, 방장이 낸 반대)은 방장이 결정하고, 다른 멤버가 표시와 결정을 본다 (R11, OD-12)")
	void ownerRelatedAppealsAreVisibleToEveryone() {
		LedgerStudy ownFailure = study("s22-owner-1", "FINE");
		long bystander1 = addMember(ownFailure, "s22-owner-1-b");
		judge(ownFailure);
		assertOwnerRelated(ownFailure, bystander1, filedId(fileJudgment(ownFailure.ownerId(), ownFailure.studyId(), DAY)));

		clock.setInstant(seoul(DAY, 10, 0));
		LedgerStudy ownReport = study("s22-owner-2", "FINE");
		long bystander2 = addMember(ownReport, "s22-owner-2-b");
		long report = selfReport(ownReport.studyId(), ownReport.ownerId(), "1000");
		assertOwnerRelated(ownReport, bystander2, filedId(object(ownReport.memberId(), ownReport.studyId(), report)));

		LedgerStudy ownObjection = study("s22-owner-3", "FINE");
		long bystander3 = addMember(ownObjection, "s22-owner-3-b");
		long memberReport = selfReport(ownObjection.studyId(), ownObjection.memberId(), "1000");
		assertOwnerRelated(ownObjection, bystander3,
				filedId(object(ownObjection.ownerId(), ownObjection.studyId(), memberReport)));
	}

	private void assertOwnerRelated(LedgerStudy study, long bystander, long appealId) {
		JsonNode open = ok(list(bystander, study.studyId())).get("content").get(0);
		assertThat(open.get("id").asLong()).isEqualTo(appealId);
		assertThat(open.get("ownerRelated").asBoolean()).isTrue();
		assertThat(open.get("status").asString()).isEqualTo("OPEN");

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		JsonNode decided = ok(detail(bystander, study.studyId(), appealId)).get("appeal");
		assertThat(decided.get("ownerRelated").asBoolean()).isTrue();
		assertThat(decided.get("status").asString()).isEqualTo("ACCEPTED");
		assertThat(decided.get("decidedBy").get("userId").asLong()).isEqualTo(study.ownerId());
		assertThat(decided.get("decidedAt").isNull()).isFalse();
	}

	@Test
	@DisplayName("S22: 방장이 바뀌면 열린 이의는 새 방장으로 다시 가르고, 닫힌 이의는 닫힐 때의 방장으로 남는다")
	void ownerRelatedFollowsTheOwnerUntilClosed() {
		LedgerStudy study = study("s22-delegate", "FINE");
		long bystander = addMember(study, "s22-delegate-b");
		judge(study);
		long ownersAppeal = filedId(fileJudgment(study.ownerId(), study.studyId(), DAY));
		long membersAppeal = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		ok(decide(study.ownerId(), study.studyId(), ownersAppeal, "REJECTED"));
		assertThat(ids(ok(list(bystander, study.studyId())))).containsExactly(ownersAppeal);

		assertThat(api.patchJson(study.ownerId(), "/api/studies/{id}", "{\"ownerUserId\": " + study.memberId() + "}",
				study.studyId()))
			.hasStatus2xxSuccessful();

		assertThat(ids(ok(list(bystander, study.studyId())))).containsExactly(membersAppeal, ownersAppeal);
		assertThat(appeal(ownersAppeal).ownerRelated()).isTrue();
		assertThat(appeal(membersAppeal).ownerRelated()).as("열린 이의는 아직 고정하지 않는다").isNull();
		ok(decide(study.memberId(), study.studyId(), membersAppeal, "REJECTED"));
		assertThat(appeal(membersAppeal).ownerRelated()).isTrue();
	}

	@Test
	@DisplayName("S22: 열린 이의가 먼저, 그 안에서 최근 신청부터 나온다. 상태로 거르고 페이지로 나눈다")
	void listIsSortedFilteredAndPaged() {
		LedgerStudy study = study("s22-page", "FINE");
		long a = selfReport(study.studyId(), study.memberId(), "1000");
		long b = selfReport(study.studyId(), study.memberId(), "1001");
		long c = selfReport(study.studyId(), study.memberId(), "1002");
		long first = filedId(object(study.ownerId(), study.studyId(), a));
		long second = filedId(object(study.ownerId(), study.studyId(), b));
		long third = filedId(object(study.ownerId(), study.studyId(), c));
		ok(decide(study.ownerId(), study.studyId(), third, "REJECTED"));

		assertThat(ids(ok(list(study.ownerId(), study.studyId())))).containsExactly(second, first, third);
		JsonNode open = ok(api.getWithParams(study.ownerId(), "/api/studies/" + study.studyId() + "/appeals", "status",
				"OPEN", "size", "1"));
		assertThat(ids(open)).containsExactly(second);
		assertThat(open.get("page").get("totalElements").asLong()).isEqualTo(2);
		assertThat(api.getWithParams(study.ownerId(), "/api/studies/" + study.studyId() + "/appeals", "size", "51"))
			.hasStatus(HttpStatus.BAD_REQUEST);
	}

	@Test
	@DisplayName("T19: 멤버가 아니면 이의함과 이의 상세가 404고, 다른 스터디의 이의는 내 스터디 경로로 볼 수 없다")
	void t19InboxIsForMembers() {
		LedgerStudy study = study("s22-t19-list", "FINE");
		LedgerStudy other = study("s22-t19-list2", "FINE");
		judge(study);
		judge(other);
		long appealId = filedId(fileJudgment(other.memberId(), other.studyId(), DAY));

		assertThat(list(study.memberId(), other.studyId())).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(detail(study.memberId(), other.studyId(), appealId)).hasStatus(HttpStatus.NOT_FOUND);
		assertThat(detail(study.ownerId(), study.studyId(), appealId)).hasStatus(HttpStatus.NOT_FOUND);
	}

	@Test
	@DisplayName("S22: 수동 인증 반대의 상세에는 그 인증의 문제·증거 링크·메모가 있다. 판정 정정에는 없다")
	void objectionDetailShowsTheReport() {
		LedgerStudy study = study("s22-memo", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		long appealId = filedId(object(study.ownerId(), study.studyId(), reportId));

		JsonNode body = ok(detail(study.memberId(), study.studyId(), appealId));

		JsonNode report = body.get("appeal").get("selfReport");
		assertThat(report.get("id").asLong()).isEqualTo(reportId);
		assertThat(report.get("platform").asString()).isEqualTo("BOJ");
		assertThat(report.get("problemNo").asString()).isEqualTo("1000");
		assertThat(report.get("evidenceUrl").asString()).isEqualTo("https://example.com/proof/1000");
		assertThat(body.get("selfReportMemo").asString()).isEqualTo("메모 1000");
		assertThat(body.get("receivedSolves")).as("반대에는 복구 근거를 싣지 않는다").isEmpty();
		assertThat(ok(list(study.memberId(), study.studyId())).toString()).as("메모는 상세에만 있다")
			.doesNotContain("메모 1000");
	}

	@Test
	@DisplayName("S22: 판정 정정의 상세에는 신청자가 그날과 다음 날에 받은 풀이가 있고 누락 복구가 구분된다. 다른 스터디의 수동 인증은 없다")
	void judgmentDetailShowsWhatWasReceived() {
		LedgerStudy study = study("s22-evidence", "FINE");
		setGoal(study, 3);
		LedgerStudy other = study("s22-evidence-other", "FINE");
		rows.join(other.studyId(), study.memberId(), NOV_1);
		selfReport(other.studyId(), study.memberId(), "9999");
		push(study.memberId(), "1000", seoul(DAY.minusDays(1), 23, 59));
		long recovered = push(study.memberId(), "1001", seoul(DAY, 23, 59));
		jdbc.sql("update studybot.solve_records set source = 'RECOVERY' where id = :id").param("id", recovered).update();
		rows.pendingSolve(study.memberId(), seoul(DAY, 22, 0), "secret-path/Main.java");
		judge(study);
		push(study.memberId(), "1002", seoul(DAY.plusDays(1), 0, 45));
		push(study.memberId(), "1003", seoul(DAY.plusDays(2), 0, 0));
		clock.setInstant(JUDGED_AT.plus(Duration.ofHours(1)));
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));

		JsonNode body = ok(detail(study.ownerId(), study.studyId(), appealId));

		JsonNode solves = body.get("receivedSolves");
		assertThat(solves.valueStream().map(solve -> solve.get("problemNo").asString("?")).toList())
			.containsExactly("?", "1001", "1002");
		assertThat(solves.get(0).get("identified").asBoolean()).isFalse();
		assertThat(solves.get(1).get("source").asString()).isEqualTo("RECOVERY");
		assertThat(solves.get(1).get("receivedAt").asString()).isEqualTo(seoul(DAY, 23, 59).toString());
		assertThat(solves.get(2).get("source").asString()).isEqualTo("GITHUB");
		assertThat(body.toString()).as("원본 경로는 싣지 않는다").doesNotContain("secret-path");
		assertThat(body.get("selfReportMemo").isNull()).isTrue();
	}

	@Test
	@DisplayName("S22: 받은 풀이가 50개를 넘으면 늦게 받은 50개를 받은 순서로 보여 준다. 마감 무렵에 온 풀이가 판단할 근거다")
	void latestReceivedSolvesAreKept() {
		LedgerStudy study = study("s22-evidence-many", "FINE");
		judge(study);
		for (int i = 0; i < 50; i++) {
			rows.pendingSolve(study.memberId(), seoul(DAY, 9, 0).plusSeconds(i), "path/Main" + i + ".java");
		}
		push(study.memberId(), "1002", seoul(DAY.plusDays(1), 0, 45));
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));

		JsonNode solves = ok(detail(study.ownerId(), study.studyId(), appealId)).get("receivedSolves");

		assertThat(solves.size()).isEqualTo(50);
		assertThat(solves.get(0).get("receivedAt").asString()).isEqualTo(seoul(DAY, 9, 0).plusSeconds(1).toString());
		assertThat(solves.get(49).get("problemNo").asString()).isEqualTo("1002");
	}

	@Test
	@DisplayName("S22: 그날 상세의 수동 인증 풀이에는 ID와 증거 링크가 있어 다른 멤버가 반대할 수 있다. 메모는 없다. GitHub 풀이에는 없다")
	void dayDetailShowsTheSelfReportToMembers() {
		LedgerStudy study = study("s22-day", "FINE");
		long reportId = selfReport(study.studyId(), study.memberId(), "1000");
		push(study.memberId(), "2000", seoul(DAY, 11, 0));

		JsonNode body = ok(api.get(study.ownerId(), "/api/studies/{id}/today", study.studyId()));

		JsonNode self = body.get("recentSolves")
			.valueStream()
			.filter(row -> row.get("source").asString().equals("SELF_REPORT"))
			.findFirst()
			.orElseThrow();
		JsonNode github = body.get("recentSolves")
			.valueStream()
			.filter(row -> row.get("source").asString().equals("GITHUB"))
			.findFirst()
			.orElseThrow();
		assertThat(self.get("selfReport").get("id").asLong()).isEqualTo(reportId);
		assertThat(self.get("selfReport").get("evidenceUrl").asString()).isEqualTo("https://example.com/proof/1000");
		assertThat(github.get("selfReport").isNull()).isTrue();
		assertThat(body.toString()).doesNotContain("메모 1000");
	}

	@Test
	@DisplayName("S22: 그날 상세의 멤버에 판정 시각이 있다. 판정 전이면 비어 있다")
	void dayDetailShowsWhenItWasJudged() {
		LedgerStudy study = study("s22-judgedat", "FINE");
		for (JsonNode member : ok(api.get(study.ownerId(), "/api/studies/{id}/today", study.studyId())).get("members")) {
			assertThat(member.get("judgedAt").isNull()).isTrue();
		}
		judge(study);

		JsonNode body = TestApi.json(api.get(study.ownerId(), "/api/studies/{id}/days/{date}", study.studyId(), DAY));

		for (JsonNode member : body.get("members")) {
			assertThat(member.get("judgedAt").asString()).isEqualTo(JUDGED_AT.toString());
		}
	}

}
