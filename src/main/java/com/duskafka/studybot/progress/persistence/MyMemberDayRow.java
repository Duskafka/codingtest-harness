package com.duskafka.studybot.progress.persistence;

import com.duskafka.studybot.progress.JudgmentResult;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * 내 스터디 목록의 오늘 상태에 쓰는 내 멤버 일 한 행 (조회 전용 DTO 쿼리, S16).
 *
 * @param studyId 스터디 ID
 * @param studyDay 스터디 일
 * @param solvedCount 센 문제 수
 * @param exemptionUsedAt 면제권을 쓴 시각. 쓰지 않았으면 {@code null}
 * @param result 판정 결과. 미판정이면 {@code null}
 */
public record MyMemberDayRow(long studyId, LocalDate studyDay, int solvedCount, @Nullable Instant exemptionUsedAt,
		@Nullable JudgmentResult result) {

}
