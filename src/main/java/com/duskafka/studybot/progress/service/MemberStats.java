package com.duskafka.studybot.progress.service;

import com.duskafka.studybot.auth.UserProfile;
import com.duskafka.studybot.progress.JudgmentResult;
import com.duskafka.studybot.study.NotJudgedReason;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 한 멤버의 한 스터디 기록 ({@link MemberStatsService}, S26).
 *
 * @param studyId 스터디 ID
 * @param profile 이 기록의 주인
 * @param streak 지금 스트릭과 가장 긴 스트릭
 * @param platforms 플랫폼마다 센 풀이 수. 많은 것부터
 * @param month 달력의 달
 * @param firstMonth 고를 수 있는 첫 달
 * @param today 지금 시각이 속한 스터디 일
 * @param days 그 달의 날들
 */
public record MemberStats(long studyId, UserProfile profile, Streak streak, List<PlatformSolves> platforms,
		YearMonth month, YearMonth firstMonth, LocalDate today, List<DayResult> days) {

	/** 플랫폼 하나에서 센 풀이 수. */
	public record PlatformSolves(String platform, long count) {
	}

	/**
	 * 달력의 하루.
	 *
	 * @param result 판정 결과. 판정하지 않았으면 {@code null}
	 * @param notJudgedReason 판정하지 않는 까닭. 판정했거나 판정할 날이면 {@code null}
	 */
	public record DayResult(LocalDate studyDay, @Nullable JudgmentResult result,
			@Nullable NotJudgedReason notJudgedReason) {
	}

}
