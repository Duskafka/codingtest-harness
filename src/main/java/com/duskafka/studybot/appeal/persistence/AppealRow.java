package com.duskafka.studybot.appeal.persistence;

import com.duskafka.studybot.judgment.JudgedOutcome;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** 이의 한 행 (조회 전용 DTO 쿼리, OD-04 기본안). 뜻은 {@link Appeal}과 같다. */
public record AppealRow(long id, long studyId, AppealType type, @Nullable Long selfReportId, long memberDayId,
		long requestedBy, long targetUserId, @Nullable String reason, @Nullable String evidenceUrl, AppealStatus status,
		@Nullable Boolean ownerRelated, @Nullable JudgedOutcome resultBefore, @Nullable JudgedOutcome resultAfter,
		boolean replaced, Instant createdAt, @Nullable Long decidedBy, @Nullable Instant decidedAt) {

	/**
	 * 방장 본인 건인지 (R11, OD-12). 열려 있으면 지금 방장으로, 닫혔으면 닫힐 때 정해 둔 값으로 본다 (사람이 정함 2026-12-22 S22 세션 "결정한
	 * 때의 방장").
	 */
	public boolean isOwnerRelated(long currentOwnerId) {
		return this.ownerRelated != null ? this.ownerRelated : isAbout(currentOwnerId);
	}

	/** 이 사람이 신청자이거나 대상인지. */
	public boolean isAbout(long userId) {
		return this.requestedBy == userId || this.targetUserId == userId;
	}

}
