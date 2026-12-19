package com.duskafka.studybot.progress;

/**
 * 자동 정정하려고 잠근 판정된 멤버 일 하나의 지금 값 ({@link MemberDayJudgments#lockJudged}, S18).
 *
 * @param memberDayId 멤버 일 행 ID
 * @param result 지금 판정 결과
 * @param solvedCount 센 문제 수 (늦게 처리한 풀이를 넣고 다시 센 값)
 * @param exemptionUsed 면제권을 썼는지
 */
public record JudgedDayState(long memberDayId, JudgmentResult result, int solvedCount, boolean exemptionUsed) {

}
