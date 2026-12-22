package com.duskafka.studybot.appeal.service;

import com.duskafka.studybot.appeal.AppealFiled;
import com.duskafka.studybot.appeal.persistence.AppealRepository;
import com.duskafka.studybot.appeal.persistence.AppealType;
import com.duskafka.studybot.auth.UserDirectory;
import com.duskafka.studybot.common.error.ConflictException;
import com.duskafka.studybot.common.error.ForbiddenException;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.common.error.UnauthorizedException;
import com.duskafka.studybot.judgment.AppealJudgments;
import com.duskafka.studybot.judgment.AppealableDay;
import com.duskafka.studybot.judgment.JudgedOutcome;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyMode;
import com.duskafka.studybot.study.StudyProfiles;
import com.duskafka.studybot.study.StudyProfiles.StudyProfile;
import com.duskafka.studybot.verification.ObjectedSelfReport;
import com.duskafka.studybot.verification.SelfReportObjections;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이의 신청 (S22 만들 것 2, R7, R11, R15). 한 트랜잭션에서 이의 행과 방장에게 보낼 알림을 남긴다.
 *
 * <p>잠금 순서는 결정 제안서 017이다: 신청자·대상 멤버의 사용자 행 → 수동 인증. 이의 행은 새로 넣기만 한다.
 */
@Service
@RequiredArgsConstructor
public class AppealFilingService {

	/** 혼자 쓰기 스터디는 이의가 없다 (R15). */
	public static final String SOLO_CODE = "SOLO_STUDY_NO_APPEALS";

	static final String SOLO_DETAIL = "혼자 쓰는 스터디에는 이의가 없어요.";

	/** 판정하고 3일이 지났다 (R7, R11). 반대가 인정돼 실패로 바뀐 날의 정정은 바뀐 때부터 센다 (사람이 정함 2026-12-22 "바뀐 때부터 3일"). */
	public static final String PERIOD_ENDED_CODE = "APPEAL_PERIOD_ENDED";

	static final String PERIOD_ENDED_DETAIL = "신청 기한(3일)이 지나서 이의를 낼 수 없어요.";

	/** 같은 대상에 결정을 기다리는 이의가 있다. */
	public static final String ALREADY_OPEN_CODE = "APPEAL_ALREADY_OPEN";

	static final String ALREADY_OPEN_DETAIL = "같은 대상에 결정을 기다리는 이의가 이미 있어요.";

	/** 판정 정정: 아직 판정하지 않은 날이다. */
	public static final String NOT_JUDGED_CODE = "APPEAL_DAY_NOT_JUDGED";

	static final String NOT_JUDGED_DETAIL = "아직 판정하지 않았거나 판정하지 않는 날이에요.";

	/** 판정 정정: 실패로 판정된 날이 아니다. */
	public static final String NOT_FAILED_CODE = "APPEAL_DAY_NOT_FAILED";

	static final String NOT_FAILED_DETAIL = "실패로 판정된 날만 정정을 신청할 수 있어요.";

	static final String OWN_REPORT_DETAIL = "내 수동 인증에는 반대할 수 없어요.";

	static final String REPORT_NOT_FOUND_DETAIL = "수동 인증을 찾을 수 없어요.";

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
	 * 이의를 신청한다. 멤버가 아니면 404다. 거절하는 까닭은 409의 {@code code}로 구분한다.
	 *
	 * @return 새 이의
	 */
	@Transactional
	public AppealView file(long studyId, long userId, NewAppeal appeal) {
		this.studyAccess.requireMember(studyId, userId);
		StudyProfile study = this.studyProfiles.of(studyId);
		if (study.mode() == StudyMode.SOLO) {
			throw new ConflictException(SOLO_CODE, SOLO_DETAIL);
		}
		Instant now = this.clock.instant();
		long appealId = switch (appeal) {
			case NewAppeal.Judgment judgment -> fileJudgment(studyId, userId, judgment, now);
			case NewAppeal.Objection objection -> fileObjection(studyId, userId, objection, now);
		};
		this.events.publishEvent(new AppealFiled(appealId, studyId, study.name(), study.ownerUserId(), now));
		return this.views.of(List.of(this.appeals.findRow(appealId, studyId).orElseThrow()), study.ownerUserId())
			.getFirst();
	}

	/**
	 * 그날 내 판정의 정정을 신청할 수 있는 기한. 지난 기한도 그대로 준다. 멤버가 아니면 404다.
	 *
	 * @return 혼자 쓰기 스터디이거나 실패로 판정된 날이 아니면 빈 값
	 */
	@Transactional(readOnly = true)
	public Optional<Instant> judgmentFileBy(long studyId, long userId, LocalDate studyDay) {
		this.studyAccess.requireMember(studyId, userId);
		if (this.studyProfiles.of(studyId).mode() == StudyMode.SOLO) {
			return Optional.empty();
		}
		AppealableDay day = this.judgments.find(studyId, userId, studyDay).orElse(null);
		if (day == null || day.judgedAt() == null || day.outcome() != JudgedOutcome.FAIL) {
			return Optional.empty();
		}
		return Optional.of(judgmentFileBy(userId, day.memberDayId(), day.judgedAt()));
	}

	/** 처음 판정한 때부터 3일이고, 반대가 인정돼 실패로 바뀐 날이면 그 결정부터 3일이다. */
	private Instant judgmentFileBy(long userId, long memberDayId, Instant judgedAt) {
		return AppealPeriods.fileBy(this.appeals.findTurnedIntoFailureAt(userId, memberDayId).orElse(judgedAt));
	}

	private long fileJudgment(long studyId, long userId, NewAppeal.Judgment judgment, Instant now) {
		this.userDirectory.requireActive(userId);
		AppealableDay day = this.judgments.find(studyId, userId, judgment.studyDay()).orElse(null);
		if (day == null || day.judgedAt() == null) {
			throw new ConflictException(NOT_JUDGED_CODE, NOT_JUDGED_DETAIL);
		}
		requireBefore(judgmentFileBy(userId, day.memberDayId(), day.judgedAt()), now);
		if (day.outcome() != JudgedOutcome.FAIL) {
			throw new ConflictException(NOT_FAILED_CODE, NOT_FAILED_DETAIL);
		}
		return insert(studyId, AppealType.JUDGMENT, null, day.memberDayId(), userId, userId, judgment, now);
	}

	private long fileObjection(long studyId, long userId, NewAppeal.Objection objection, Instant now) {
		long selfReportId = objection.selfReportId();
		ObjectedSelfReport report = requireReport(studyId, selfReportId);
		long targetUserId = report.userId();
		if (targetUserId == userId) {
			throw new ForbiddenException(OWN_REPORT_DETAIL);
		}
		// 다른 행을 잠그기 전에 두 사람의 계정 삭제를 막는다. 대상 멤버가 그사이 계정을 삭제했으면 수동 인증도 지워졌다.
		Set<Long> active = this.userDirectory.holdAllActive(List.of(userId, targetUserId));
		if (!active.contains(userId)) {
			throw new UnauthorizedException("로그인이 필요해요.");
		}
		if (!active.contains(targetUserId)) {
			throw new NotFoundException(REPORT_NOT_FOUND_DETAIL);
		}
		this.selfReports.lockAccepted(selfReportId);
		AppealableDay day = this.judgments.find(studyId, targetUserId, report.studyDay())
			.orElseThrow(() -> new IllegalStateException("인정된 수동 인증의 멤버 일이 없어요: " + selfReportId));
		if (day.judgedAt() != null) {
			requireBefore(AppealPeriods.fileBy(day.judgedAt()), now);
		}
		if (this.appeals.existsOpenObjection(selfReportId)) {
			throw new ConflictException(ALREADY_OPEN_CODE, ALREADY_OPEN_DETAIL);
		}
		return insert(studyId, AppealType.SELF_REPORT_OBJECTION, selfReportId, day.memberDayId(), userId, targetUserId,
				objection, now);
	}

	private ObjectedSelfReport requireReport(long studyId, long selfReportId) {
		return this.selfReports.find(studyId, selfReportId)
			.orElseThrow(() -> new NotFoundException(REPORT_NOT_FOUND_DETAIL));
	}

	private static void requireBefore(Instant fileBy, Instant now) {
		if (!now.isBefore(fileBy)) {
			throw new ConflictException(PERIOD_ENDED_CODE, PERIOD_ENDED_DETAIL);
		}
	}

	private long insert(long studyId, AppealType type, @Nullable Long selfReportId, long memberDayId, long userId,
			long targetUserId, NewAppeal appeal, Instant now) {
		return this.appeals
			.insertOpen(studyId, type.name(), selfReportId, memberDayId, userId, targetUserId, appeal.reason(),
					appeal.evidenceUrl(), now)
			.orElseThrow(() -> new ConflictException(ALREADY_OPEN_CODE, ALREADY_OPEN_DETAIL));
	}

}
