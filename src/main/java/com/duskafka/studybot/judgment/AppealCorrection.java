package com.duskafka.studybot.judgment;

import org.jspecify.annotations.Nullable;

/**
 * 인정한 이의가 그날 판정에 한 일 ({@link AppealJudgments}, S22). 두 값이 같으면 판정은 그대로다. 판정 전이면 둘 다 {@code null}이다.
 *
 * @param before 고치기 전 결과
 * @param after 고친 뒤 결과
 */
public record AppealCorrection(@Nullable JudgedOutcome before, @Nullable JudgedOutcome after) {

}
