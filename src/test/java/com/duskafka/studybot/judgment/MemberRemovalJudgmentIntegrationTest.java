package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.ledger.LedgerRows.Entry;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** 내보낸 멤버의 판정·배정·원장 (S23 만들 것 1, R4 마지막 문단, R14). */
class MemberRemovalJudgmentIntegrationTest extends StudyClosingTestSupport {

	@Test
	@DisplayName("S23 (R14): 내보낸 날은 내보내기 전까지 센 풀이로 판정하고, 다음 날부터는 판정하지 않는다")
	void removedMemberIsJudgedUntilThatDay() {
		LedgerStudy study = study("s23-solved", "FINE");
		push(study.memberId(), "1000", seoul(NOV_20, 11, 0));
		clock.setInstant(seoul(NOV_20, 12, 0));
		remove(study);

		judgeAt(study, JUDGE_AT);
		judgeAt(study, seoul(NOV_22, 0, 40));

		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(judgments.judged(study.studyId(), study.memberId(), NOV_21)).isEmpty();
		assertThat(judgments.result(study.studyId(), study.ownerId(), NOV_21)).as("남은 멤버는 계속 판정").isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId(), study.memberId())).isEmpty();
	}

	@Test
	@DisplayName("S23 (R14): 내보낸 뒤 받은 풀이는 그날에도 배정하지 않는다. 풀지 않은 채 내보내면 그날은 실패이고 원장 줄은 남는다")
	void solvesAfterRemovalAreNotCounted() {
		LedgerStudy study = study("s23-after", "FINE");
		clock.setInstant(seoul(NOV_20, 12, 0));
		remove(study);
		push(study.memberId(), "1000", seoul(NOV_20, 12, 1));

		judgeAt(study, JUDGE_AT);

		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).isEmpty();
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("FAIL");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type).containsExactly("CHARGE");
		push(study.memberId(), "1001", seoul(NOV_21, 0, 10));
		assertThat(rows.studyDaySolves(study.studyId(), study.memberId())).as("유예 안 풀이도 세지 않음").isEmpty();
	}

	@Test
	@DisplayName("S23 (R4·R14 예외): 내보내기 전에 받고 내보낸 뒤 처리한 풀이는 받은 시각의 멤버십으로 센다. 그사이 판정했으면 고친다")
	void solveReceivedBeforeRemovalCounts() {
		LedgerStudy study = study("s23-before", "FINE");
		clock.setInstant(seoul(NOV_20, 12, 0));
		remove(study);
		judgeAt(study, JUDGE_AT);

		push(study.memberId(), "1000", seoul(NOV_20, 11, 59));

		assertThat(daysOf(study.studyId(), study.memberId(), "1000")).containsExactly(NOV_20);
		assertThat(judgments.result(study.studyId(), study.memberId(), NOV_20)).isEqualTo("SUCCESS");
		assertThat(ledger.entries(study.studyId(), study.memberId())).extracting(Entry::type)
			.containsExactly("CHARGE", "REVERSAL");
	}

	private void remove(LedgerStudy study) {
		assertThat(api.delete(study.ownerId(), "/api/studies/{id}/members/{userId}", study.studyId(), study.memberId()))
			.hasStatus(HttpStatus.NO_CONTENT);
	}

}
