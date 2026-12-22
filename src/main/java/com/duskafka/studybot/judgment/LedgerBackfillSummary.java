package com.duskafka.studybot.judgment;

/**
 * 원장 백필의 결과 (관리자 도구, S20).
 *
 * @param charged 이번에 원장으로 옮긴 실패 수
 * @param skipped 옮기지 않은 실패 수. CHARGE가 이미 있거나, 그날 규칙에 벌금 방식이 없거나, 그사이 성공으로 정정됐다
 * @param failed 옮기다 오류가 난 실패 수 (다시 부르면 다시 해 본다)
 */
public record LedgerBackfillSummary(int charged, int skipped, int failed) {

}
