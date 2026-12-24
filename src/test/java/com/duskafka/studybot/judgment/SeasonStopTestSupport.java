package com.duskafka.studybot.judgment;

import static com.duskafka.studybot.progress.StudyDayRows.NOV_1;
import static com.duskafka.studybot.progress.StudyDayRows.NOV_28;
import static com.duskafka.studybot.progress.StudyDayRows.seoul;
import static org.assertj.core.api.Assertions.assertThat;

import com.duskafka.studybot.TestApi;
import com.duskafka.studybot.ledger.LedgerRows.LedgerStudy;
import java.time.Instant;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 이어가기에서 그만한 멤버의 테스트 공통 도우미 (S27). 기본 스터디는 {@link StudyClosingTestSupport}와 같다: 서울, 기준 시각 00:00, 유예 30분, 목표
 * 1문제, 1기 11-01~11-28, 방장과 멤버 한 명. 11-27까지 판정했고 시계는 마지막 날 11-28 10:00이다. 다음 기수 첫날은 11-29이고, 11-28의 판정 시각은
 * 11-29 00:40이다.
 */
abstract class SeasonStopTestSupport extends StudyClosingTestSupport {

	static final LocalDate NOV_27 = LocalDate.of(2026, 11, 27);

	static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);

	static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);

	/** 그만한 멤버가 탈퇴하는 순간: 다음 기수 첫날이 시작하는 시각. */
	static final Instant LEAVES_AT = seoul(NOV_29, 0, 0);

	/** 마지막 날 11-28의 판정 시각. */
	static final Instant JUDGE_LAST_DAY = seoul(NOV_29, 0, 40);

	/** 다음 기수 첫날 11-29의 판정 시각. */
	static final Instant JUDGE_NEXT_FIRST_DAY = seoul(NOV_30, 0, 40);

	/** 마지막 날 11-28이고 아직 아무도 답하지 않은 스터디. */
	protected LedgerStudy lastDayStudy(String prefix) {
		LedgerStudy study = study(prefix, "FINE");
		judgments.setLastJudgedDay(study.studyId(), NOV_27);
		clock.setInstant(seoul(NOV_28, 10, 0));
		return study;
	}

	/** 마지막 날 11-28에 멤버가 그만하기로 한 스터디. */
	protected LedgerStudy stoppedStudy(String prefix) {
		LedgerStudy study = lastDayStudy(prefix);
		stop(study, study.memberId());
		return study;
	}

	protected void stop(LedgerStudy study, long userId) {
		assertThat(answer(study, userId, "STOP")).as("그만하기").hasStatus(HttpStatus.OK);
	}

	protected MvcTestResult answer(LedgerStudy study, long userId, String answer) {
		return api.postJson(userId, "/api/studies/{id}/seasons/next/confirm",
				"{\"seasonSeq\": 1, \"answer\": \"" + answer + "\"}", study.studyId());
	}

	/** 그만한 멤버가 지금 이 스터디에 다시 가입한다. 판정은 다음 스터디 일부터다 (R14). */
	protected void joinAgain(LedgerStudy study, long userId) {
		MvcTestResult invitation = api.postJson(study.ownerId(), "/api/studies/{id}/invitations", "{}", study.studyId());
		assertThat(invitation).as("초대 만들기").hasStatus(HttpStatus.CREATED);
		String token = TestApi.json(invitation).get("token").asString();
		assertThat(api.postJson(userId, "/api/invitations/{token}/accept", "{}", token)).as("다시 가입")
			.hasStatus(HttpStatus.OK);
	}

	/** 멤버가 계속하는 다른 스터디. 11-27까지 판정했다. */
	protected LedgerStudy otherStudyOf(LedgerStudy study, String prefix) {
		LedgerStudy other = study(prefix, "FINE");
		rows.join(other.studyId(), study.memberId(), NOV_1);
		judgments.setLastJudgedDay(other.studyId(), NOV_27);
		return other;
	}

	protected MvcTestResult selfReport(LedgerStudy study, long userId, LocalDate day, String problemNo) {
		return api.postJson(userId, "/api/studies/{id}/self-reports",
				"{\"studyDay\": \"%s\", \"platform\": \"BOJ\", \"problemNo\": \"%s\"}".formatted(day, problemNo),
				study.studyId());
	}

}
