package com.duskafka.studybot.verification.web;

import com.duskafka.studybot.verification.Platform;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * 수동 인증 요청 (R7, S11 만들 것 1).
 *
 * @param studyDay 인증할 스터디 일 (ISO 8601 날짜). 오늘, 또는 유예 중인 전날
 * @param platform 플랫폼 ({@code BOJ}, {@code PROGRAMMERS}, {@code LEETCODE})
 * @param problemNo 문제 번호. 0으로 시작하지 않는 숫자 문자열 ({@code ProblemRef} 정규형), 10자리까지
 * @param evidenceUrl 증거 링크 (선택). {@code http}·{@code https}만, 공백 없이 2000자까지. 서버는 접속하지 않는다 (9.7).
 * 데이터베이스의 제약이 공백으로 보는 문자는 로캘에 따라 달라서, 어느 로캘에서든 공백인 문자(유니코드 공백, U+001C~U+001F)를 모두 거절한다
 * @param memo 메모 (선택). 500자까지. PostgreSQL의 TEXT에 넣을 수 없는 NUL 문자는 거절한다 (증거 링크도 같다)
 */
record SelfReportRequest(@NotNull LocalDate studyDay, @NotNull Platform platform,
		@NotNull @Pattern(regexp = "[1-9][0-9]*") @Size(max = 10) String problemNo,
		@Nullable @Size(max = 2000) @Pattern(regexp = "[Hh][Tt][Tt][Pp][Ss]?://[^\\s\\u0085\\p{Z}\\x00\\x1C-\\x1F]+") String evidenceUrl,
		@Nullable @Size(max = 500) @Pattern(regexp = "[^\\x00]*") String memo) {

}
