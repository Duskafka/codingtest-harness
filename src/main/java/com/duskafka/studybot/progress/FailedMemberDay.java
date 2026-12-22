package com.duskafka.studybot.progress;

/**
 * 판정이 실패로 남긴 멤버 일 하나 ({@link MemberDayJudgments#batchFailuresAfter}, S20 원장 백필).
 *
 * @param memberDayId 멤버 일 행 ID
 * @param studyId 스터디 ID
 * @param userId 사용자 ID
 * @param seasonId 그날을 담은 기수 행 ID
 * @param ruleId 판정에 쓴 규칙 버전 ID (T11)
 */
public record FailedMemberDay(long memberDayId, long studyId, long userId, long seasonId, long ruleId) {

}
