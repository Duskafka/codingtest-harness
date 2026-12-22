package com.duskafka.studybot.progress;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * 이의가 보는 멤버 일 ({@link MemberDayJudgments}, S22). 판정 전이면 {@code result}·{@code judgedAt}·{@code ruleId}가
 * {@code null}이다.
 *
 * @param memberDayId 멤버 일 행 ID
 * @param studyId 스터디 ID
 * @param userId 그날의 멤버
 * @param seasonId 그날을 담은 기수 행. 기수 밖이면 {@code null}
 * @param ruleId 판정에 쓴 규칙 버전
 * @param result 판정 결과
 * @param judgedAt 처음 판정한 시각. 정정해도 그대로다
 * @param solvedCount 센 문제 수
 * @param exemptionUsed 면제권을 썼는지
 * @param version 낙관적 잠금 값. 배정·판정·정정마다 오른다
 */
public record AppealedDay(long memberDayId, long studyId, long userId, @Nullable Long seasonId, @Nullable Long ruleId,
		@Nullable JudgmentResult result, @Nullable Instant judgedAt, int solvedCount, boolean exemptionUsed, int version) {

}
