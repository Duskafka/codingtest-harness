package com.duskafka.studybot.judgment;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * 이의를 신청할 때 보는 하루의 판정 ({@link AppealJudgments#find}, S22).
 *
 * @param memberDayId 멤버 일 행 ID
 * @param outcome 판정 결과. 판정 전이면 {@code null}
 * @param judgedAt 처음 판정한 시각. 판정 전이면 {@code null}. 정정해도 그대로다
 */
public record AppealableDay(long memberDayId, @Nullable JudgedOutcome outcome, @Nullable Instant judgedAt) {

}
