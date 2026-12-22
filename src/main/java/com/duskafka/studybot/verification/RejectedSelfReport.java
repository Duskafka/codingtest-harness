package com.duskafka.studybot.verification;

/**
 * 반대가 인정된 수동 인증을 거부한 결과 ({@link SelfReportObjections#reject}, S22).
 *
 * @param replaced 같은 문제의 GitHub 풀이가 대신 세어져 센 수가 그대로인지
 * @param memberDayVersion 그날 멤버 일을 잠근 때의 {@code version}. 부르는 쪽이 앞서 읽은 값과 견준다 (5.12 '동시 결정')
 */
public record RejectedSelfReport(boolean replaced, int memberDayVersion) {

}
