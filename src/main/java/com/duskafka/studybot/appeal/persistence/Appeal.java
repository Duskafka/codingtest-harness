package com.duskafka.studybot.appeal.persistence;

import com.duskafka.studybot.judgment.JudgedOutcome;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 이의 (data-model.md 4.3 {@code appeals}, R11, S22). 열의 뜻은 V18 머리말에 있다.
 *
 * <p>쓰기와 잠금은 {@link AppealRepository}의 네이티브 쿼리로 한다. 이 엔티티는 스키마 확인({@code ddl-auto=validate})과 조회 쿼리용이다.
 */
@Entity
@Table(name = "appeals")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Appeal {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "study_id", nullable = false, updatable = false)
	private Long studyId;

	@Enumerated(EnumType.STRING)
	@Column(name = "type", nullable = false, updatable = false)
	private AppealType type;

	/** 반대할 수동 인증. 판정 정정이거나, 대상 멤버가 계정을 삭제했으면 비어 있다. */
	@Column(name = "self_report_id")
	private @Nullable Long selfReportId;

	@Column(name = "member_day_id", nullable = false, updatable = false)
	private Long memberDayId;

	@Column(name = "requested_by", nullable = false, updatable = false)
	private Long requestedBy;

	/** 판정이 바뀔 수 있는 멤버. 판정 정정이면 신청자 자신이다. */
	@Column(name = "target_user_id", nullable = false, updatable = false)
	private Long targetUserId;

	/** 신청 사유. 신청자가 계정을 삭제하면 비운다. */
	@Column(name = "reason")
	private @Nullable String reason;

	@Column(name = "evidence_url")
	private @Nullable String evidenceUrl;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private AppealStatus status;

	/** 닫힐 때 방장이 신청자나 대상이었는지. 열려 있으면 비어 있다. */
	@Column(name = "owner_related")
	private @Nullable Boolean ownerRelated;

	@Enumerated(EnumType.STRING)
	@Column(name = "result_before")
	private @Nullable JudgedOutcome resultBefore;

	@Enumerated(EnumType.STRING)
	@Column(name = "result_after")
	private @Nullable JudgedOutcome resultAfter;

	@Column(name = "replaced", nullable = false)
	private boolean replaced;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "decided_by")
	private @Nullable Long decidedBy;

	@Column(name = "decided_at")
	private @Nullable Instant decidedAt;

}
