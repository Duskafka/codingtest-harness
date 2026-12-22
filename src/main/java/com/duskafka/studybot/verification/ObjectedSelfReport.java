package com.duskafka.studybot.verification;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * 이의가 보는 수동 인증 ({@link SelfReportObjections}, S22).
 *
 * @param id 수동 인증 ID
 * @param userId 수동 인증을 낸 사람
 * @param studyDay 인증한 스터디 일
 * @param platform 플랫폼
 * @param problemNo 문제 번호
 * @param evidenceUrl 증거 링크. 없으면 {@code null}
 * @param memo 메모. 그 이의를 볼 수 있는 사람에게만 보여 준다 (사람이 정함 2026-12-22 S22 세션). 없으면 {@code null}
 */
public record ObjectedSelfReport(long id, long userId, LocalDate studyDay, Platform platform, String problemNo,
		@Nullable String evidenceUrl, @Nullable String memo) {

}
