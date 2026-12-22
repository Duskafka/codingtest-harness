package com.duskafka.studybot.verification;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * GitHub에서 받은 풀이 하나 ({@link SelfReportObjections#receivedSolves}, S22). 원본 경로와 커밋은 싣지 않는다.
 *
 * @param source 출처 이름: {@code GITHUB}, {@code RECOVERY}(누락 복구가 찾음, 5.14)
 * @param platform 플랫폼. 문제를 식별하지 못했으면(확인 대기) {@code null}
 * @param problemNo 문제 번호. 확인 대기면 {@code null}
 * @param title 문제 제목. 모르면 {@code null}
 * @param receivedAt 인정 시각 (R3)
 */
public record ReceivedSolve(String source, @Nullable String platform, @Nullable String problemNo, @Nullable String title,
		Instant receivedAt) {

}
