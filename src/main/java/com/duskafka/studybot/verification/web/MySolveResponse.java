package com.duskafka.studybot.verification.web;

import com.duskafka.studybot.verification.persistence.MySolveRow;
import com.duskafka.studybot.verification.persistence.SelfReportStatus;
import com.duskafka.studybot.verification.persistence.SolveSource;
import com.duskafka.studybot.verification.persistence.SolveStatus;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * 내 풀이 한 줄 (S10). 프론트(S16)가 쓰는 계약이라 S10 PR 판단 기록에 '꼭 봐 주세요'로 남긴다.
 *
 * @param id 풀이 기록 ID ({@code PATCH /api/me/solves/{id}}에 쓴다)
 * @param source 출처: {@code GITHUB} / {@code SELF_REPORT} / {@code RECOVERY}
 * @param status {@code CONFIRMED} / {@code PENDING_IDENTIFICATION}(확인 대기) / {@code IGNORED}
 * @param platform 플랫폼. 확인 대기면 {@code null}
 * @param problemNo 문제 번호. 확인 대기면 {@code null}
 * @param title 문제 제목. 모르면 {@code null}
 * @param receivedAt 인정 시각 (R3)
 * @param rawPath push로 받은 파일의 원본 경로. 확인 대기에서 어떤 풀이인지 알아보는 데 쓴다. 수동 인증이면 {@code null}
 * @param selfReport 출처가 {@code SELF_REPORT}면 그 수동 인증, 아니면 {@code null}. 화면 7이 목록에서 철회할 때 쓴다 (api.md 4.4
 * 내 풀이, 사람이 정함 2026-12-12 S16 PR #80 스펙 변경 제안 2)
 */
record MySolveResponse(long id, SolveSource source, SolveStatus status, @Nullable String platform,
		@Nullable String problemNo, @Nullable String title, Instant receivedAt, @Nullable String rawPath,
		@Nullable MySolveSelfReport selfReport) {

	static MySolveResponse from(MySolveRow row) {
		return new MySolveResponse(row.id(), row.source(), row.status(), row.platform(), row.problemNo(), row.title(),
				row.receivedAt(), row.rawPath(), MySolveSelfReport.of(row));
	}

	/**
	 * 내 풀이 한 줄을 만든 수동 인증.
	 *
	 * @param id 수동 인증 ID ({@code DELETE /api/studies/{id}/self-reports/{rid}}의 {@code rid})
	 * @param studyId 수동 인증을 낸 스터디
	 * @param studyDay 수동 인증을 낸 스터디 일
	 * @param status 수동 인증 상태 ({@code ACCEPTED}·{@code WITHDRAWN} 등, 3.4)
	 */
	record MySolveSelfReport(long id, long studyId, LocalDate studyDay, SelfReportStatus status) {

		static @Nullable MySolveSelfReport of(MySolveRow row) {
			Long id = row.selfReportId();
			Long studyId = row.selfReportStudyId();
			LocalDate studyDay = row.selfReportStudyDay();
			SelfReportStatus status = row.selfReportStatus();
			if (row.source() != SolveSource.SELF_REPORT || id == null || studyId == null || studyDay == null
					|| status == null) {
				return null;
			}
			return new MySolveSelfReport(id, studyId, studyDay, status);
		}

	}

}
