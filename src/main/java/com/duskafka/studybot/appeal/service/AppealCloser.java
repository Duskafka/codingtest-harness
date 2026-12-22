package com.duskafka.studybot.appeal.service;

import com.duskafka.studybot.appeal.AppealClosed;
import com.duskafka.studybot.appeal.persistence.AppealRepository;
import com.duskafka.studybot.appeal.persistence.AppealRow;
import com.duskafka.studybot.study.StudyProfiles;
import com.duskafka.studybot.study.StudyProfiles.StudyProfile;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 열린 이의를 결정 없이 닫는다 ({@code EXPIRED}). 자동 기각과 계정 삭제가 함께 쓴다. 판정과 원장은 건드리지 않는다 (R11). */
@Component
@RequiredArgsConstructor
class AppealCloser {

	private final AppealRepository appeals;

	private final StudyProfiles studyProfiles;

	private final ApplicationEventPublisher events;

	/** 결정 기한이 지난 이의를 닫고 신청자에게 알린다. 이의 행을 잠근 트랜잭션에서 부른다. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void expireOverdue(AppealRow appeal, Instant now) {
		StudyProfile study = this.studyProfiles.of(appeal.studyId());
		requireClosed(appeal, this.appeals.expire(appeal.id(), appeal.isAbout(study.ownerUserId()), now));
		publish(appeal, study, now);
	}

	/**
	 * 계정을 삭제하는 사람의 이의를 닫고 그 사람의 글과 수동 인증 연결을 비운다. 이의 행을 잠근 트랜잭션에서 부른다.
	 *
	 * @param notifyApplicant 신청자에게 알릴지. 신청자도 계정을 삭제하는 중이면 알리지 않는다
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void expireForDeletedUser(AppealRow appeal, long deletedUserId, Instant now, boolean notifyApplicant) {
		StudyProfile study = this.studyProfiles.of(appeal.studyId());
		requireClosed(appeal, this.appeals.expireForDeletedUser(appeal.id(), appeal.isAbout(study.ownerUserId()), now,
				deletedUserId));
		if (notifyApplicant) {
			publish(appeal, study, now);
		}
	}

	private void publish(AppealRow appeal, StudyProfile study, Instant now) {
		this.events.publishEvent(new AppealClosed(appeal.id(), appeal.studyId(), study.name(), appeal.requestedBy(),
				AppealClosed.Outcome.EXPIRED, now));
	}

	private static void requireClosed(AppealRow appeal, int updated) {
		if (updated != 1) {
			throw new IllegalStateException("잠근 이의를 닫지 못했어요: " + appeal.id());
		}
	}

}
