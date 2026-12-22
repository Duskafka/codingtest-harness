package com.duskafka.studybot.verification.persistence;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** GitHub에서 받은 풀이 한 줄 (조회 전용 DTO 쿼리, S22). 뜻은 {@code verification.ReceivedSolve}와 같다. */
public record ReceivedSolveRow(SolveSource source, @Nullable String platform, @Nullable String problemNo,
		@Nullable String title, Instant receivedAt) {

}
