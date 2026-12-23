package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.time.Duration;
import java.time.LocalTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 예약으로 닫힌 스터디에서 되는 일과 안 되는 일 (S23, 사람이 정함 2026-12-23 S23 세션 "조회·이의·원장 기록 유지"). 11-20이 닫히는 날이고 시계는
 * 닫힌 뒤인 11-21 10:00이다.
 */
class ClosedStudyIntegrationTest extends StudyClosingTestSupport {

	@Test
	@DisplayName("S23: 닫힌 스터디의 상세·현황·원장·정산·이의는 멤버가 계속 보고, 내 스터디 목록에도 closingDay와 함께 남는다")
	void membersKeepReading() {
		LedgerStudy study = closedAtTenAm("s23-read");
		long id = study.studyId();

		JsonNode detail = ok(api.get(study.memberId(), "/api/studies/{id}", id));
		assertThat(detail.get("status").asString()).isEqualTo("CLOSED");
		assertThat(detail.get("closingDay").asString()).isEqualTo("2026-11-20");
		assertThat(detail.get("season").get("seq").asInt()).isEqualTo(1);
		assertThat(detail.get("season").get("endDay").asString()).isEqualTo("2026-11-20");
		for (String path : new String[] { "/today", "/days/2026-11-20", "/ledger", "/settlements?period=WEEK", "/appeals" }) {
			assertThat(api.get(study.memberId(), "/api/studies/" + id + path)).as(path).hasStatus(HttpStatus.OK);
		}
		JsonNode mine = ok(api.get(study.memberId(), "/api/studies")).get("content").get(0);
		assertThat(mine.get("id").asLong()).isEqualTo(id);
		assertThat(mine.get("closingDay").asString()).isEqualTo("2026-11-20");
		assertThat(mine.get("today").get("studyDay").asString()).isEqualTo("2026-11-21");
	}

	@Test
	@DisplayName("S23: 닫힌 뒤에는 상세가 마지막 날의 규칙과 기수를 보여 준다. 적용되지 않은 예정 변경과 시작하지 않은 기수는 보여 주지 않는다")
	void detailStaysOnTheLastDay() {
		LedgerStudy study = study("s23-detail", "FINE");
		rows.addRule(study.studyId(), NOV_21, 3, LocalTime.MIDNIGHT, 30, "");
		close(study);
		judgeAt(study, JUDGE_AT);
		clock.setInstant(seoul(DEC_26, 10, 0));

		JsonNode detail = ok(api.get(study.ownerId(), "/api/studies/{id}", study.studyId()));

		assertThat(detail.get("rule").get("dailyGoal").asInt()).isEqualTo(1);
		assertThat(detail.get("upcomingRules")).isEmpty();
		assertThat(detail.get("season").get("seq").asInt()).isEqualTo(1);
	}

	@Test
	@DisplayName("S23: 닫힌 뒤 원장의 기수는 1기가 지금 기수이고, 취소한 기수는 시작일이 지나도 시작하지 않은 기수라 기록할 수 없다")
	void cancelledSeasonNeverStartsInTheLedger() {
		LedgerStudy study = closedAtTenAm("s23-ledger-season");
		clock.setInstant(seoul(DEC_26, 10, 0));

		JsonNode view = ok(api.get(study.ownerId(), "/api/studies/{id}/ledger", study.studyId()));
		JsonNode seasons = view.get("seasons");

		assertThat(view.get("currentSeasonId").asLong()).isEqualTo(study.seasonId());
		assertThat(seasons).hasSize(2);
		assertThat(seasons.get(0).get("started").asBoolean()).isTrue();
		assertThat(seasons.get(1).get("status").asString()).isEqualTo("CANCELLED");
		assertThat(seasons.get(1).get("started").asBoolean()).isFalse();
		assertConflict(pay(study, season(study.studyId(), 2).id()), "SEASON_NOT_STARTED");
	}

	@Test
	@DisplayName("S23 (R11): 닫힌 뒤에도 닫히는 날의 판정을 기한 안에 이의 신청할 수 있고, 인정하면 성공이 되고 벌금을 되돌린다")
	void appealsStillWork() {
		LedgerStudy study = closedAtTenAm("s23-appeal");

		MvcTestResult filed = api.postJson(study.memberId(), "/api/studies/{id}/appeals",
				"{\"type\": \"JUDGMENT\", \"studyDay\": \"2026-11-20\", \"reason\": \"23:59에 push했어요\"}", study.studyId());
		assertThat(filed).hasStatus(HttpStatus.CREATED);
		assertThat(api.postJson(study.ownerId(), "/api/studies/{id}/appeals/{aid}/decision",
				"{\"decision\": \"ACCEPTED\"}", study.studyId(), TestApi.json(filed).get("id").asLong()))
			.hasStatus(HttpStatus.OK);

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
	}

	@Test
	@DisplayName("S23: 닫히고 정산이 확정된 뒤에도 방장은 납부를 기록할 수 있다")
	void ownerKeepsRecordingPayments() {
		LedgerStudy study = closedStudy("s23-pay", "FINE");
		judgeAt(study, JUDGE_AT.plus(Duration.ofHours(72)));

		assertThat(pay(study, study.seasonId())).hasStatus(HttpStatus.CREATED);

		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "PAYMENT");
	}

	@Test
	@DisplayName("S23: 닫힌 뒤에도 방장을 넘기고 나갈 수 있다")
	void ownerCanDelegateAndLeave() {
		LedgerStudy study = closedAtTenAm("s23-leave");

		assertThat(api.patchJson(study.ownerId(), "/api/studies/{id}", "{\"ownerUserId\": " + study.memberId() + "}",
				study.studyId()))
			.hasStatus(HttpStatus.OK);
		assertThat(api.delete(study.ownerId(), "/api/studies/{id}/members/me", study.studyId()))
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	@Test
	@DisplayName("S23: 닫힌 뒤 수동 인증·면제권 사용과 취소·초대·내보내기·닫기와 취소는 409 STUDY_CLOSED다")
	void writesAreRefused() {
		LedgerStudy study = closedAtTenAm("s23-write");
		long id = study.studyId();

		assertConflict(api.postJson(study.memberId(), "/api/studies/{id}/self-reports",
				"{\"studyDay\": \"2026-11-21\", \"platform\": \"BOJ\", \"problemNo\": \"1000\"}", id), "STUDY_CLOSED");
		assertConflict(api.postJson(study.memberId(), "/api/studies/{id}/exemptions", "{\"studyDay\": \"2026-11-21\"}", id),
				"STUDY_CLOSED");
		assertConflict(api.delete(study.memberId(), "/api/studies/{id}/exemptions/2026-11-21", id), "STUDY_CLOSED");
		assertConflict(api.postJson(study.ownerId(), "/api/studies/{id}/invitations", "{}", id), "STUDY_CLOSED");
		assertConflict(api.delete(study.ownerId(), "/api/studies/{id}/members/{userId}", id, study.memberId()),
				"STUDY_CLOSED");
		assertConflict(api.postJson(study.ownerId(), "/api/studies/{id}/closing", "{}", id), "STUDY_CLOSED");
		assertConflict(api.delete(study.ownerId(), "/api/studies/{id}/closing", id), "STUDY_CLOSED");
		assertThat(rows.memberDay(id, study.memberId(), NOV_21)).isEmpty();
	}

	@Test
	@DisplayName("S23: 닫힌 스터디의 초대 수락은 410이다")
	void invitationsAreGone() {
		LedgerStudy study = study("s23-invite", "NONE");
		MvcTestResult invitation = api.postJson(study.ownerId(), "/api/studies/{id}/invitations", "{}", study.studyId());
		String token = TestApi.json(invitation).get("token").asString();
		close(study);
		judgeAt(study, JUDGE_AT);

		assertThat(api.postJson(rows.newUser("s23-invite-joiner"), "/api/invitations/{token}/accept", "{}", token))
			.hasStatus(HttpStatus.GONE);
	}

	@Test
	@DisplayName("S23: 닫히는 날에는 면제권을 평소대로 쓰고 취소한다. 남은 면제권은 이번 기수에 쓴 것만 뺀다")
	void exemptionsWorkOnTheClosingDay() {
		LedgerStudy study = study("s23-exempt", "FINE");
		assertThat(season(study.studyId(), 1).endDay()).isEqualTo(NOV_28);
		close(study);

		MvcTestResult used = api.postJson(study.memberId(), "/api/studies/{id}/exemptions", "{\"studyDay\": \"2026-11-20\"}",
				study.studyId());

		assertThat(ok(used).get("exemptionsRemaining").asInt()).isEqualTo(3);
		judgeAt(study, JUDGE_AT);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("EXEMPT_TICKET");
	}

	private LedgerStudy closedAtTenAm(String prefix) {
		LedgerStudy study = closedStudy(prefix, "FINE");
		clock.setInstant(seoul(NOV_21, 10, 0));
		return study;
	}

	private MvcTestResult pay(LedgerStudy study, long seasonId) {
		return api.postJsonWithHeader(study.ownerId(), "Idempotency-Key", UUID.randomUUID().toString(),
				"/api/studies/{id}/ledger/entries", "{\"userId\": %d, \"seasonId\": %d, \"entryType\": \"PAYMENT\", \"amount\": 1000}"
					.formatted(study.memberId(), seasonId),
				study.studyId());
	}

	private static JsonNode ok(MvcTestResult result) {
		assertThat(result).hasStatus(HttpStatus.OK);
		return TestApi.json(result);
	}

}
