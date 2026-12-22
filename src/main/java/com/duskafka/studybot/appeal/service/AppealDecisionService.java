package com.duskafka.studybot.appeal.service;

import com.duskafka.studybot.appeal.AppealClosed;
import com.duskafka.studybot.appeal.ObjectionAccepted;
import com.duskafka.studybot.appeal.persistence.AppealRepository;
import com.duskafka.studybot.appeal.persistence.AppealRow;
import com.duskafka.studybot.appeal.persistence.AppealStatus;
import com.duskafka.studybot.appeal.persistence.AppealType;
import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.error.UnauthorizedException;
import com.duskafka.studybot.judgment.AppealCorrection;
import com.duskafka.studybot.judgment.AppealJudgments;
import com.duskafka.studybot.judgment.JudgedOutcome;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyProfiles;
import com.duskafka.studybot.study.StudyProfiles.StudyProfile;
import com.duskafka.studybot.verification.RejectedSelfReport;
import com.duskafka.studybot.verification.SelfReportObjections;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이의 결정 (S22 만들 것 3, R10, R11, 5.12, pseudocode '이의 결정'). 한 트랜잭션에서 판정과 원장을 고치고, 이의를 닫고, 신청자와 (인정된
 * 반대면) 대상 멤버에게 보낼 알림을 남긴다. 방장 본인 건도 방장이 결정한다 (OD-12).
 *
 * <p>잠금 순서는 결정 제안서 017이다: 결정자·신청자·대상 멤버의 사용자 행 → 이의 → 수동 인증 → 풀이 기록 → 멤버 일 → 원장. 같은 이의를 동시에
 * 결정하면 이의 행에서 한 줄로 서고, 진 쪽은 이미 닫힌 것을 보고 409로 끝난다 (T22).
 */
@Service
@RequiredArgsConstructor
public class AppealDecisionService {

	/** 이미 닫힌 이의이거나 결정 기한(신청 + 7일)이 지났다. */
	public static final String CLOSED_CODE = "APPEAL_CLOSED";

	static final String CLOSED_DETAIL = "이미 끝난 이의예요.";

	static final String OVERDUE_DETAIL = "신청하고 7일이 지나서 결정할 수 없어요. 자동으로 기각돼요.";

	private final StudyAccess studyAccess;

	private final StudyProfiles studyProfiles;

	private final UserDirectory userDirectory;

	private final AppealJudgments judgments;

	private final SelfReportObjections selfReports;

	private final AppealRepository appeals;

	private final AppealViews views;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	/**
	 * 이의를 인정하거나 기각한다. 방장이 아니면 403, 이 스터디의 이의가 아니면 404다.
	 *
	 * @throws ConflictException {@value #CLOSED_CODE}, 또는 결정하는 사이 그날이 바뀌었으면
	 * {@value AppealJudgments#DAY_CHANGED_CODE}
	 */
	@Transactional
	public AppealView decide(long studyId, long ownerId, long appealId, boolean accept) {
		this.studyAccess.requireOwner(studyId, ownerId);
		AppealRow appeal = this.appeals.findRow(appealId, studyId)
			.orElseThrow(() -> new NotFoundException(AppealQueryService.NOT_FOUND_DETAIL));
		int version = this.judgments.versionOf(appeal.memberDayId());
		Set<Long> active = this.userDirectory
			.holdAllActive(List.of(ownerId, appeal.requestedBy(), appeal.targetUserId()));
		if (!active.contains(ownerId)) {
			throw new UnauthorizedException("로그인이 필요해요.");
		}
		Instant now = this.clock.instant();
		requireOpen(appealId, appeal.createdAt(), now);
		Effect effect = accept ? apply(appeal, version, ownerId) : Effect.NONE;
		StudyProfile study = this.studyProfiles.of(studyId);
		AppealStatus status = accept ? AppealStatus.ACCEPTED : AppealStatus.REJECTED;
		if (this.appeals.decide(appealId, status.name(), appeal.isAbout(study.ownerUserId()), nameOf(effect.before()),
				nameOf(effect.after()), effect.replaced(), ownerId, now) != 1) {
			throw new IllegalStateException("잠근 이의를 닫지 못했어요: " + appealId);
		}
		this.events.publishEvent(new AppealClosed(appealId, studyId, study.name(), appeal.requestedBy(),
				accept ? AppealClosed.Outcome.ACCEPTED : AppealClosed.Outcome.REJECTED, now));
		if (accept && appeal.type() == AppealType.SELF_REPORT_OBJECTION) {
			this.events.publishEvent(new ObjectionAccepted(appealId, studyId, study.name(), appeal.targetUserId(),
					effect.turnedIntoFailure(), now));
		}
		return this.views.of(List.of(this.appeals.findRow(appealId, studyId).orElseThrow()), study.ownerUserId())
			.getFirst();
	}

	private void requireOpen(long appealId, Instant createdAt, Instant now) {
		boolean open = this.appeals.lockStatus(appealId).filter(AppealStatus.OPEN.name()::equals).isPresent();
		if (!open) {
			throw new ConflictException(CLOSED_CODE, CLOSED_DETAIL);
		}
		if (!now.isBefore(AppealPeriods.decideBy(createdAt))) {
			throw new ConflictException(CLOSED_CODE, OVERDUE_DETAIL);
		}
	}

	private Effect apply(AppealRow appeal, int version, long ownerId) {
		if (appeal.type() == AppealType.JUDGMENT) {
			AppealCorrection correction = this.judgments.acceptCorrection(appeal.memberDayId(), version, appeal.id());
			return new Effect(correction.before(), correction.after(), false);
		}
		Long selfReportId = appeal.selfReportId();
		if (selfReportId == null) {
			throw new IllegalStateException("열린 반대에 수동 인증이 없어요: " + appeal.id());
		}
		Optional<RejectedSelfReport> rejected = this.selfReports.reject(appeal.studyId(), selfReportId, ownerId);
		rejected.ifPresent(report -> AppealJudgments.requireVersion(version, report.memberDayVersion()));
		// 결정하기 전에 본인이 철회했으면 뺄 것이 없다. 다시 판정하지 않는다: 그 뒤의 판정은 이미 줄어든 수로 했다.
		boolean replaced = rejected.map(RejectedSelfReport::replaced).orElse(false);
		AppealCorrection correction = rejected.isPresent()
				? this.judgments.rejudgeWithoutSelfReport(appeal.memberDayId(), replaced, appeal.id())
				: new AppealCorrection(null, null);
		return new Effect(correction.before(), correction.after(), replaced);
	}

	private static @Nullable String nameOf(@Nullable JudgedOutcome outcome) {
		return outcome == null ? null : outcome.name();
	}

	/** 인정한 이의가 한 일. 기각이거나 판정 전이면 결과가 비어 있다. */
	private record Effect(@Nullable JudgedOutcome before, @Nullable JudgedOutcome after, boolean replaced) {

		static final Effect NONE = new Effect(null, null, false);

		/** {@link AppealRepository#findTurnedIntoFailureAt}가 닫힌 이의에서 찾는 조건과 같다. */
		boolean turnedIntoFailure() {
			return this.after == JudgedOutcome.FAIL && this.before != JudgedOutcome.FAIL;
		}

	}

}
