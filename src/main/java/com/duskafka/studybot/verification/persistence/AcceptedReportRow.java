package com.duskafka.studybot.verification.persistence;

import com.duskafka.studybot.verification.Platform;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * 인정된 수동 인증 한 줄의 화면용 값 (조회 전용 DTO 쿼리, S22).
 *
 * @param id 수동 인증 ID
 * @param userId 낸 사용자
 * @param platform 플랫폼
 * @param problemNo 문제 번호
 * @param title 풀이 기록의 문제 제목. 모르면 {@code null}
 * @param receivedAt 풀이 기록의 인정 시각 (R3)
 * @param evidenceUrl 증거 링크. 없으면 {@code null}
 */
public record AcceptedReportRow(long id, long userId, Platform platform, String problemNo, @Nullable String title,
		Instant receivedAt, @Nullable String evidenceUrl) {

}
