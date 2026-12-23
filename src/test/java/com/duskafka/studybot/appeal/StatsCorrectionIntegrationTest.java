package com.duskafka.studybot.appeal;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * S26 수용 기준: 판정이 바뀌면 다음 조회의 스트릭과 달력에 반영된다 (architecture.md 4.2 '진실의 원천은 DB 상태'). 늦게 처리된 풀이의 자동 정정(R4)과
 * 이의(R11)를 실제 배치·배정·결정으로 만든다.
 */
class StatsCorrectionIntegrationTest extends AppealTestSupport {

	@Test
	@DisplayName("S26: 실패로 판정된 날의 풀이를 늦게 처리해 성공으로 정정되면(R4) 다음 조회의 스트릭과 달력, 목록의 스트릭이 바뀐다")
	void lateSolveChangesTheNextStats() {
		LedgerStudy study = study("s26-late", "NONE");
		judge(study);
		assertStats(study.memberId(), study.studyId(), "FAIL", 0);

		push(study.memberId(), "1000", seoul(DAY, 23, 50));

		assertStats(study.memberId(), study.studyId(), "SUCCESS", 1);
	}

	@Test
	@DisplayName("S26: 이의로 실패가 성공이 되면(R11) 다음 조회의 스트릭과 달력, 목록의 스트릭이 바뀐다")
	void acceptedAppealChangesTheNextStats() {
		LedgerStudy study = study("s26-appeal", "NONE");
		judge(study);
		long appealId = filedId(fileJudgment(study.memberId(), study.studyId(), DAY));
		assertStats(study.memberId(), study.studyId(), "FAIL", 0);

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertStats(study.memberId(), study.studyId(), "SUCCESS", 1);
	}

	@Test
	@DisplayName("S26: 수동 인증 반대가 인정돼 성공이 실패가 되면(R7) 스트릭이 끊기고 플랫폼 분포에서도 빠진다")
	void acceptedObjectionBreaksTheStreak() {
		LedgerStudy study = study("s26-objection", "NONE");
		long selfReportId = selfReport(study.studyId(), study.memberId(), "1000");
		judge(study);
		assertThat(assertStats(study.memberId(), study.studyId(), "SUCCESS", 1).get("platforms").size()).isEqualTo(1);
		long appealId = filedId(object(study.ownerId(), study.studyId(), selfReportId));

		ok(decide(study.ownerId(), study.studyId(), appealId, "ACCEPTED"));

		assertThat(assertStats(study.memberId(), study.studyId(), "FAIL", 0).get("platforms").size()).isZero();
	}

	private JsonNode assertStats(long userId, long studyId, String result, int currentStreak) {
		JsonNode stats = ok(api.get(userId, "/api/studies/{id}/stats", studyId));
		assertThat(stats.get("currentStreak").asInt()).as("지금 스트릭").isEqualTo(currentStreak);
		JsonNode day = stats.get("calendar").get("days").get(0);
		assertThat(day.get("studyDay").asString()).isEqualTo(DAY.toString());
		assertThat(day.get("result").asString()).isEqualTo(result);
		JsonNode row = ok(api.get(userId, "/api/studies")).get("content").get(0);
		assertThat(row.get("currentStreak").asInt()).as("목록의 지금 스트릭").isEqualTo(currentStreak);
		return stats;
	}

}
