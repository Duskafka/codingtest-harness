package com.duskafka.studybot.appeal.service;

import com.duskafka.studybot.appeal.persistence.AppealRepository;
import com.duskafka.studybot.appeal.persistence.AppealRow;
import com.duskafka.studybot.appeal.persistence.AppealStatus;
import com.duskafka.studybot.appeal.persistence.AppealType;
import com.duskafka.studybot.common.error.NotFoundException;
import com.duskafka.studybot.study.StudyAccess;
import com.duskafka.studybot.study.StudyDayTimes;
import com.duskafka.studybot.study.StudyDays;
import com.duskafka.studybot.study.StudyProfiles;
import com.duskafka.studybot.verification.ReceivedSolve;
import com.duskafka.studybot.verification.SelfReportObjections;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이의함 조회 (S22 만들 것 4·9·10).
 *
 * <p>누가 무엇을 보는지 (사람이 정함 2026-12-22 S22 세션 "당사자와 방장만"): 방장은 모두 본다. 다른 멤버는 자기가 신청했거나 대상인 이의와, 방장
 * 본인 건(R11, OD-12)을 본다. 볼 수 없는 이의는 없는 것과 같이 404다.
 */
@Service
@RequiredArgsConstructor
public class AppealQueryService {

	static final String NOT_FOUND_DETAIL = "이의를 찾을 수 없어요.";

	private final StudyAccess studyAccess;

	private final StudyProfiles studyProfiles;

	private final StudyDays studyDays;

	private final SelfReportObjections selfReports;

	private final AppealRepository appeals;

	private final AppealViews views;

	/**
	 * 이의 목록. 열린 것이 먼저, 그 안에서 최근 신청부터다.
	 *
	 * @param status 이 상태만. {@code null}이면 모두
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Page<AppealView> list(long studyId, long userId, @Nullable AppealStatus status, int page, int size) {
		boolean owner = this.studyAccess.requireMember(studyId, userId).isOwner();
		long ownerId = this.studyProfiles.of(studyId).ownerUserId();
		Page<AppealRow> rows = this.appeals.findVisible(studyId, status, userId, owner, ownerId,
				PageRequest.of(page, size));
		return new PageImpl<>(this.views.of(rows.getContent(), ownerId), rows.getPageable(), rows.getTotalElements());
	}

	/** 이의 하나의 상세. 볼 수 없으면 404. */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public AppealDetail detail(long studyId, long userId, long appealId) {
		boolean owner = this.studyAccess.requireMember(studyId, userId).isOwner();
		long ownerId = this.studyProfiles.of(studyId).ownerUserId();
		AppealRow appeal = this.appeals.findRow(appealId, studyId)
			.filter(row -> owner || row.isAbout(userId) || row.isOwnerRelated(ownerId))
			.orElseThrow(() -> new NotFoundException(NOT_FOUND_DETAIL));
		AppealView view = this.views.of(List.of(appeal), ownerId).getFirst();
		return new AppealDetail(view, receivedSolves(view));
	}

	/**
	 * 방장이 판단할 근거: 신청자가 그날과 다음 날에 GitHub으로 보낸 풀이와 인정 시각 (5.12 '복구 작업이 찾은 근거', 사람이 정함 2026-12-22 S22
	 * 세션 "그날과 다음 날에 받은 풀이").
	 */
	private List<ReceivedSolve> receivedSolves(AppealView view) {
		if (view.appeal().type() != AppealType.JUDGMENT) {
			return List.of();
		}
		StudyDayTimes times = this.studyDays.timesOf(view.appeal().studyId(), view.studyDay());
		return this.selfReports.receivedSolves(view.applicant().userId(), times.startsAt(), times.nextDayEndsAt());
	}

}
