package com.duskafka.studybot.verification;

/**
 * 확인 대기 다시 분석의 결과 (관리자 도구, S15).
 *
 * @param parserVersion 다시 분석한 파서 버전 (지금 버전)
 * @param examined 다룬 확인 대기 수
 * @param identified 문제를 식별해 {@code CONFIRMED}로 바꾼 수
 * @param unchanged 식별하지 못해 확인 대기로 남긴 수 (파서 버전만 올림)
 * @param skipped 식별했지만 배정할 날이 이미 판정됐거나 저장에 실패해 되돌린 수 (확인 대기로, 예전 버전 그대로 남음)
 */
public record ReanalysisSummary(int parserVersion, int examined, int identified, int unchanged, int skipped) {
}
