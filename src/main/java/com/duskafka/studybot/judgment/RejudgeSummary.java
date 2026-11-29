package com.duskafka.studybot.judgment;

import java.time.LocalDate;
import java.util.Objects;

/**
 * 특정 스터디·날짜 다시 판정의 결과 (관리자 도구, S15).
 *
 * @param judged 이번에 결과를 남긴 멤버 일 수
 * @param alreadyJudged 결과가 이미 있어 건너뛴 멤버 일 수
 * @param failed 판정하다 실패한 멤버 수 (다시 부르면 다시 해 본다)
 */
public record RejudgeSummary(long studyId, LocalDate studyDay, int judged, int alreadyJudged, int failed) {

	public RejudgeSummary {
		Objects.requireNonNull(studyDay, "studyDay");
	}

}
