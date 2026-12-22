package com.duskafka.studybot.progress;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 풀이 기록 하나의 화면용 값 ({@link SolveRecordDetails}).
 *
 * @param solveRecordId 풀이 기록 ID
 * @param source 출처 이름 ({@code solve_records.source}: {@code GITHUB}, {@code SELF_REPORT}, {@code RECOVERY}). 현황의 '수동' 표시에
 * 쓴다 (5.6)
 * @param title 문제 제목. 표시용이고, 모르면 {@code null}
 * @param receivedAt 인정 시각 (R3)
 * @param selfReport 이 풀이를 만든 수동 인증. 수동 인증이 아니면 {@code null} (S22)
 */
public record SolveDetail(long solveRecordId, String source, @Nullable String title, Instant receivedAt,
		@Nullable SelfReportEvidence selfReport) {

	public SolveDetail {
		Objects.requireNonNull(source, "source");
		Objects.requireNonNull(receivedAt, "receivedAt");
	}

	/**
	 * 다른 멤버가 반대할 때 보는 수동 인증의 값 (R7, 사람이 정함 2026-12-22 S22 세션 "증거 링크만 멤버에게"). 메모는 싣지 않는다.
	 *
	 * @param id 수동 인증 ID ({@code self_reports.id})
	 * @param evidenceUrl 증거 링크. 없으면 {@code null}
	 */
	public record SelfReportEvidence(long id, @Nullable String evidenceUrl) {

	}

}
