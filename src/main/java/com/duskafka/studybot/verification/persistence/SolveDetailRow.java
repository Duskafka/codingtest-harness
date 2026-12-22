package com.duskafka.studybot.verification.persistence;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * 센 풀이 한 줄의 화면용 값 (조회 전용 DTO 쿼리, S10, S22).
 *
 * @param id 풀이 기록 ID
 * @param source 출처
 * @param title 문제 제목. 모르면 {@code null}
 * @param receivedAt 인정 시각 (R3)
 * @param selfReportId 이 기록을 만든 수동 인증의 ID. 수동 인증이 아니면 {@code null}
 * @param evidenceUrl 그 수동 인증의 증거 링크. 없으면 {@code null}
 */
public record SolveDetailRow(long id, SolveSource source, @Nullable String title, Instant receivedAt,
		@Nullable Long selfReportId, @Nullable String evidenceUrl) {

}
