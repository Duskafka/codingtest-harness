package com.duskafka.studybot.study;

/**
 * 스터디의 멤버였던 적이 있는 사람 ({@link StudyAccess#membersEver}, S20). 나간 뒤에도 원장은 보존한다 (R14).
 *
 * @param userId 사용자 ID
 * @param active 지금 멤버인지 (탈퇴하지 않은 멤버십이 있는지)
 */
public record StudyMemberHistory(long userId, boolean active) {

}
