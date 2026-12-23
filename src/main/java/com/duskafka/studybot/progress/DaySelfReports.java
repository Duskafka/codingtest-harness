package com.duskafka.studybot.progress;

import com.duskafka.studybot.progress.SolveDetail.SelfReportEvidence;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;

/**
 * 스터디 하루에 센 수동 인증을 읽는 조회 포트 (R7, S22). 최근 풀이는 개수를 자르므로, 다른 멤버가 반대할 수 있게 수동 인증은 따로 모두 준다.
 * 수동 인증은 verification에 있고 progress는 verification을 의존하지 않아서, 인터페이스를 progress에 두고 verification이 구현한다
 * ({@link SolveRecordDetails}와 같은 방식).
 */
public interface DaySelfReports {

	/**
	 * 그 스터디 일에 낸, 지금 인정된(센) 수동 인증. 늦게 낸 것부터다. 목록과 전체 수로 쿼리는 많아야 두 번이다.
	 *
	 * @param page 0부터
	 * @param size 한 페이지의 크기
	 */
	Page<DaySelfReport> acceptedOn(long studyId, LocalDate studyDay, int page, int size);

	/**
	 * 센 수동 인증 하나. 메모는 싣지 않는다 (사람이 정함 2026-12-22 S22 세션 "증거 링크만 멤버에게").
	 *
	 * @param userId 낸 사용자
	 * @param platform 플랫폼 이름
	 * @param problemNo 문제 번호
	 * @param title 문제 제목. 모르면 {@code null}
	 * @param source 풀이 기록의 출처 이름. 늘 {@code SELF_REPORT}다
	 * @param receivedAt 인정 시각 (R3)
	 * @param evidence 수동 인증 ID와 증거 링크
	 */
	record DaySelfReport(long userId, String platform, String problemNo, @Nullable String title, String source,
			Instant receivedAt, SelfReportEvidence evidence) {

	}

}
