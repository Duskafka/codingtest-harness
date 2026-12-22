package com.duskafka.studybot.progress;

/**
 * 반대가 인정된 수동 인증을 그날 집계에서 뺀 결과 ({@link SelfReportCounting#uncountRejected}, S22).
 *
 * @param replaced 같은 문제의 GitHub 풀이가 대신 세어져 센 수가 그대로인지
 * @param lockedVersion 멤버 일을 잠근 때, 고치기 전의 {@code version}. 부르는 쪽이 앞서 읽은 값과 견준다 (5.12)
 */
public record UncountedSelfReport(boolean replaced, int lockedVersion) {

}
