package com.duskafka.studybot.appeal.service;

import com.duskafka.studybot.appeal.persistence.AppealRepository;
import com.duskafka.studybot.appeal.persistence.AppealRow;
import com.duskafka.studybot.appeal.persistence.AppealStatus;
import com.duskafka.studybot.auth.UserDirectory;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 7일 동안 결정하지 않은 이의를 닫는다 (S22 만들 것 5, R11, OD-12). 이의 하나가 트랜잭션 하나다. */
@Service
@RequiredArgsConstructor
public class AppealExpiryService {

	private final AppealRepository appeals;

	private final UserDirectory userDirectory;

	private final AppealCloser closer;

	private final Clock clock;

	/** 결정 기한이 지난 열린 이의를 ID 순서로 {@code limit}개까지. 잠그지 않는다. */
	@Transactional(readOnly = true)
	public List<AppealRow> overdueAfter(long afterId, int limit) {
		return this.appeals.findOverdue(AppealPeriods.overdueCreatedAt(this.clock.instant()), afterId,
				Limit.of(limit));
	}

	/**
	 * 이의 하나를 {@code EXPIRED}로 닫고 신청자에게 알린다. 그사이 방장이 결정했거나 계정 삭제로 닫혔으면 아무것도 하지 않는다. 잠금 순서는 결정과
	 * 같다: 사용자 행 → 이의 (결정 제안서 017).
	 *
	 * @return 닫았는지
	 */
	@Transactional
	public boolean expire(AppealRow appeal) {
		this.userDirectory.holdAllActive(List.of(appeal.requestedBy(), appeal.targetUserId()));
		if (!this.appeals.lockStatus(appeal.id()).filter(AppealStatus.OPEN.name()::equals).isPresent()) {
			return false;
		}
		this.closer.expireOverdue(appeal, this.clock.instant());
		return true;
	}

}
